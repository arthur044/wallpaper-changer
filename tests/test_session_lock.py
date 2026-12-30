import os
import subprocess
import sys

import pytest

from src.os_integration import session_lock
from src.os_integration.session_lock import _desktop_name_indicates_locked


@pytest.mark.parametrize(
    "name, locked",
    [("Default", False), ("Winlogon", True), (None, True)],
    ids=["default", "winlogon", "unreadable"],
)
def test_only_the_default_desktop_counts_as_unlocked(name, locked):
    assert _desktop_name_indicates_locked(name) is locked


def _check(returncode=None, error=None):
    calls = []

    def run(args, **kwargs):
        calls.append(args)
        if error is not None:
            raise error
        return subprocess.CompletedProcess(args, returncode, b"", b"")

    run.calls = calls
    return run


@pytest.mark.parametrize("returncode, locked", [(0, True), (1, False), (2, False)], ids=["locked", "unlocked", "undetermined"])
def test_omarchys_check_decides_the_lock(returncode, locked):
    run = _check(returncode)

    assert session_lock.is_omarchy_session_locked(run) is locked
    assert run.calls == [["omarchy-hyprland-session-locked"]]


@pytest.mark.parametrize("error", [FileNotFoundError("no omarchy"), subprocess.TimeoutExpired("x", 2)], ids=["missing", "hung"])
def test_a_check_that_fails_counts_as_unlocked(error):
    assert session_lock.is_omarchy_session_locked(_check(error=error)) is False


def test_a_failing_or_undetermined_check_is_logged_once_until_it_works_again(monkeypatch, caplog):
    monkeypatch.setattr(session_lock, "_omarchy_check_failing", False)
    broken = _check(error=FileNotFoundError("no omarchy"))

    with caplog.at_level("WARNING"):
        session_lock.is_omarchy_session_locked(broken)
        session_lock.is_omarchy_session_locked(broken)
        session_lock.is_omarchy_session_locked(_check(1))
        session_lock.is_omarchy_session_locked(broken)

    assert len([r for r in caplog.records if "session lock" in r.message]) == 2

    # An undetermined answer (exit 2) is logged like a failure.
    caplog.clear()
    monkeypatch.setattr(session_lock, "_omarchy_check_failing", False)

    with caplog.at_level("WARNING"):
        assert session_lock.is_omarchy_session_locked(_check(2)) is False
        assert session_lock.is_omarchy_session_locked(_check(2)) is False

    assert [r.message for r in caplog.records if "exit 2" in r.message] and len(caplog.records) == 1


def test_off_windows_the_app_asks_omarchy(monkeypatch):
    monkeypatch.setattr(sys, "platform", "linux")
    monkeypatch.setattr(session_lock, "_has_omarchy_check", lambda: True)
    monkeypatch.setattr(session_lock, "is_omarchy_session_locked", lambda: True)

    assert session_lock.is_workstation_locked() is True


# --- Hyprland without Omarchy ----------------------------------------------------------

# /proc, os.getuid and jeepney exist only on Linux; production never reaches
# them on Windows (is_workstation_locked returns before).
linux_only = pytest.mark.skipif(sys.platform != "linux", reason="Linux only: /proc, getuid, jeepney")


def test_off_omarchy_the_app_asks_hyprlock_and_logind(monkeypatch):
    # CI has no Omarchy: the check must not depend on the machine running it.
    monkeypatch.setattr(sys, "platform", "linux")
    monkeypatch.setattr(session_lock, "_has_omarchy_check", lambda: False)
    monkeypatch.setattr(session_lock, "is_hyprlock_running", lambda: False)
    monkeypatch.setattr(session_lock, "logind_locked_hint", lambda: True)

    assert session_lock.is_workstation_locked() is True


def test_with_omarchy_its_own_check_decides_and_nothing_else_is_asked(monkeypatch):
    monkeypatch.setattr(session_lock, "is_omarchy_session_locked", lambda: True)

    def never():
        raise AssertionError("not asked on Omarchy")

    assert session_lock.is_linux_session_locked(omarchy=True, hyprlock_running=never, locked_hint=never) is True


def test_without_omarchy_a_running_hyprlock_means_locked():
    def never():
        raise AssertionError("hyprlock already answered")

    assert session_lock.is_linux_session_locked(omarchy=False, hyprlock_running=lambda: True, locked_hint=never) is True


@pytest.mark.parametrize("hint, locked", [(True, True), (False, False), (None, False)])
def test_without_hyprlock_loginds_locked_hint_decides_and_unreadable_is_unlocked(hint, locked):
    assert session_lock.is_linux_session_locked(omarchy=False, hyprlock_running=lambda: False, locked_hint=lambda: hint) is locked


def _proc(tmp_path, processes):
    proc = tmp_path / "proc"
    proc.mkdir(parents=True)
    (proc / "self").mkdir()  # not a pid: skipped
    for pid, comm in processes.items():
        (proc / str(pid)).mkdir()
        (proc / str(pid) / "comm").write_text(comm + "\n")
    (proc / "999").mkdir()  # a process gone between listing and reading
    return proc


@linux_only
def test_hyprlock_is_found_by_its_process_name(tmp_path):
    uid = os.getuid()

    assert session_lock.is_hyprlock_running(_proc(tmp_path, {1: "systemd", 42: "hyprlock"}), uid=uid)
    assert not session_lock.is_hyprlock_running(_proc(tmp_path / "b", {1: "systemd", 42: "hyprland"}), uid=uid)


@linux_only
def test_another_users_hyprlock_does_not_lock_us(tmp_path):
    assert not session_lock.is_hyprlock_running(_proc(tmp_path, {42: "hyprlock"}), uid=os.getuid() + 1)


@linux_only
def test_a_missing_proc_is_not_a_crash(tmp_path):
    assert session_lock.is_hyprlock_running(tmp_path / "nowhere") is False


def test_logind_failing_is_logged_once_and_counts_as_unknown(monkeypatch, caplog):
    monkeypatch.setattr(session_lock, "_logind_failing", False)

    def broken():
        raise OSError("no system bus")

    with caplog.at_level("WARNING"):
        assert session_lock.logind_locked_hint(broken) is None
        assert session_lock.logind_locked_hint(broken) is None
        assert session_lock.logind_locked_hint(lambda: False) is False
        assert session_lock.logind_locked_hint(broken) is None

    assert len([r for r in caplog.records if "LockedHint" in r.message]) == 2, "once per failing run"


class _FakeConn:
    """A system bus that answers Properties.Get from [values]: {(path, name): value}
    or an exception for paths logind refuses."""

    def __init__(self, values):
        self.values = values
        self.asked = []
        self.closed = False

    def send_and_get_reply(self, message, timeout):
        path = message.header.fields[1]
        _interface, name = message.body
        self.asked.append((path, name))
        value = self.values.get((path, name))
        if isinstance(value, Exception) or value is None:
            raise value or OSError(f"no {name} on {path}")
        return value

    def close(self):
        self.closed = True


@pytest.fixture
def unwrapped(monkeypatch):
    # The fake bus replies with the (signature, value) pair itself.
    monkeypatch.setattr("jeepney.wrappers.unwrap_msg", lambda reply: (reply,))


@linux_only
def test_logind_reads_the_hint_of_its_own_session(unwrapped):
    conn = _FakeConn({
        ("/org/freedesktop/login1/session/auto", "Id"): ("s", "1"),
        ("/org/freedesktop/login1/session/auto", "LockedHint"): ("b", True),
    })
    logind = session_lock._Logind()
    logind._conn = conn

    assert logind.locked_hint() is True


@linux_only
def test_outside_a_session_logind_uses_the_users_display_session(unwrapped):
    # The app as a user service (uwsm): /session/auto has no session to name.
    conn = _FakeConn({
        ("/org/freedesktop/login1/user/self", "Display"): ("(so)", ("1", "/org/freedesktop/login1/session/_31")),
        ("/org/freedesktop/login1/session/_31", "LockedHint"): ("b", False),
    })
    logind = session_lock._Logind()
    logind._conn = conn

    assert logind.locked_hint() is False
    logind.locked_hint()
    assert conn.asked.count(("/org/freedesktop/login1/user/self", "Display")) == 1, "the session is found once"


@linux_only
def test_a_broken_bus_is_dropped_to_be_opened_again_next_time(unwrapped):
    conn = _FakeConn({})
    logind = session_lock._Logind()
    logind._conn = conn

    with pytest.raises(OSError):
        logind.locked_hint()
    assert conn.closed and logind._conn is None
