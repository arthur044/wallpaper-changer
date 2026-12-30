import ctypes
import functools
import logging
import os
import shutil
import subprocess
import sys
from ctypes import wintypes
from pathlib import Path
from typing import Callable, Optional

logger = logging.getLogger(__name__)

_DESKTOP_SWITCHDESKTOP = 0x0100
_UOI_NAME = 2


@functools.cache
def _user32_api():
    # On first use, not at import: user32 only exists on Windows.
    user32 = ctypes.windll.user32
    user32.OpenInputDesktop.restype = wintypes.HANDLE
    user32.OpenInputDesktop.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
    user32.GetUserObjectInformationW.restype = wintypes.BOOL
    user32.GetUserObjectInformationW.argtypes = [
        wintypes.HANDLE,
        ctypes.c_int,
        wintypes.LPVOID,
        wintypes.DWORD,
        ctypes.POINTER(wintypes.DWORD),
    ]
    user32.CloseDesktop.restype = wintypes.BOOL
    user32.CloseDesktop.argtypes = [wintypes.HANDLE]
    return user32


def _get_input_desktop_name() -> Optional[str]:
    """None means the input desktop couldn't even be opened, which happens
    when the secure desktop (Winlogon / UAC prompt) owns the session."""
    _user32 = _user32_api()
    handle = _user32.OpenInputDesktop(0, False, _DESKTOP_SWITCHDESKTOP)
    if not handle:
        return None

    try:
        buf = ctypes.create_unicode_buffer(256)
        length = wintypes.DWORD()
        ok = _user32.GetUserObjectInformationW(
            handle, _UOI_NAME, buf, ctypes.sizeof(buf), ctypes.byref(length)
        )
        return buf.value if ok else None
    finally:
        _user32.CloseDesktop(handle)


def _desktop_name_indicates_locked(name: Optional[str]) -> bool:
    # The normal interactive desktop is named "Default"; anything else
    # (Winlogon's secure desktop, or None because we couldn't even open it)
    # means the workstation is locked or showing a UAC/secure-desktop prompt.
    return name != "Default"


def is_workstation_locked() -> bool:
    if sys.platform == "win32":
        return _desktop_name_indicates_locked(_get_input_desktop_name())
    return is_linux_session_locked()


def is_linux_session_locked(
    omarchy: Optional[bool] = None,
    hyprlock_running: Optional[Callable[[], bool]] = None,
    locked_hint: Optional[Callable[[], Optional[bool]]] = None,
) -> bool:
    """Omarchy: its own check, as always. Elsewhere (Hyprland on any distro):
    a hyprlock of ours running, else logind's LockedHint for our session,
    which other lockers and `loginctl lock-session` set. Neither readable
    counts as unlocked, like a failed Omarchy check."""
    if omarchy is None:
        omarchy = _has_omarchy_check()
    if omarchy:
        return is_omarchy_session_locked()
    if (hyprlock_running or is_hyprlock_running)():
        return True
    return bool((locked_hint or logind_locked_hint)())


@functools.cache
def _has_omarchy_check() -> bool:
    return shutil.which(_OMARCHY_LOCK_CHECK) is not None


def is_hyprlock_running(proc: Path = Path("/proc"), uid: Optional[int] = None) -> bool:
    """A process named hyprlock owned by us: while it runs, the screen is
    locked. Read from /proc, no subprocess per poll."""
    uid = os.getuid() if uid is None else uid
    try:
        entries = list(proc.iterdir())
    except OSError:
        return False
    for entry in entries:
        if not entry.name.isdigit():
            continue
        try:
            if (entry / "comm").read_text().strip() == "hyprlock" and entry.stat().st_uid == uid:
                return True
        except OSError:
            continue  # gone meanwhile, or not ours to read
    return False


_LOGIND = "org.freedesktop.login1"
_LOGIND_TIMEOUT_S = 2.0
# Logged once, until LockedHint can be read again.
_logind_failing = False


class _Logind:
    """LockedHint of our logind session, over the system bus (jeepney). The
    session is /session/auto, or, when the app runs outside one (a user
    service), the user's display session. Only the poller thread asks."""

    def __init__(self) -> None:
        self._conn = None
        self._session_path: Optional[str] = None

    def locked_hint(self) -> bool:
        try:
            return self._read()
        except Exception:
            # A dropped bus or a session that went away: start over next time.
            self.close()
            raise

    def _read(self) -> bool:
        if self._conn is None:
            from jeepney.io.blocking import open_dbus_connection

            self._conn = open_dbus_connection(bus="SYSTEM")
        if self._session_path is None:
            self._session_path = self._find_session()
        return bool(self._get(self._session_path, f"{_LOGIND}.Session", "LockedHint"))

    def _find_session(self) -> str:
        auto = "/org/freedesktop/login1/session/auto"
        try:
            self._get(auto, f"{_LOGIND}.Session", "Id")
            return auto
        except Exception:
            _session_id, path = self._get("/org/freedesktop/login1/user/self", f"{_LOGIND}.User", "Display")
            if not path or path == "/":
                raise OSError("logind knows no session for this user")
            return path

    def _get(self, path: str, interface: str, name: str):
        from jeepney import DBusAddress, Properties
        from jeepney.wrappers import unwrap_msg

        address = DBusAddress(path, bus_name=_LOGIND, interface=interface)
        reply = self._conn.send_and_get_reply(Properties(address).get(name), timeout=_LOGIND_TIMEOUT_S)
        ((_signature, value),) = unwrap_msg(reply)
        return value

    def close(self) -> None:
        if self._conn is not None:
            try:
                self._conn.close()
            except Exception:  # noqa: BLE001 - closing a broken connection
                pass
        self._conn = None
        self._session_path = None


_logind = _Logind()


def logind_locked_hint(read: Optional[Callable[[], bool]] = None) -> Optional[bool]:
    """None when logind can't be asked (no system bus, no session); logged once."""
    global _logind_failing
    try:
        hint = (read or _logind.locked_hint)()
    except Exception as exc:  # noqa: BLE001 - an unreadable lock state must never stop the poller
        if not _logind_failing:
            logger.warning("Could not read logind's LockedHint (%s); taking the session as unlocked", exc)
        _logind_failing = True
        return None
    _logind_failing = False
    return hint


_OMARCHY_LOCK_CHECK = "omarchy-hyprland-session-locked"
_OMARCHY_TIMEOUT_S = 2.0
# Logged once, not on every poll, until a check works again.
_omarchy_check_failing = False


def is_omarchy_session_locked(run: Optional[Callable] = None) -> bool:
    """Omarchy's own check (Hyprland's ext-session-lock): exit 0 locked,
    1 unlocked, 2 undetermined. Anything but 0, a failure included, counts as
    unlocked, as Omarchy's own callers do: the cost of a wrong "unlocked" is
    one API call, of a wrong "locked" a wallpaper that never changes."""
    global _omarchy_check_failing
    run = run if run is not None else subprocess.run
    try:
        result = run([_OMARCHY_LOCK_CHECK], capture_output=True, timeout=_OMARCHY_TIMEOUT_S)
    except (OSError, subprocess.SubprocessError) as exc:
        _log_failing_once(f"could not run it: {exc}")
        return False
    if result.returncode == 2:
        # Undetermined: what it says when hyprctl or jq fails, e.g. the app
        # started without HYPRLAND_INSTANCE_SIGNATURE. The poller would then
        # call the API with the screen locked; at least the log says why.
        _log_failing_once("it could not tell (exit 2)")
        return False
    _omarchy_check_failing = False
    return result.returncode == 0


def _log_failing_once(why: str) -> None:
    global _omarchy_check_failing
    if not _omarchy_check_failing:
        logger.warning("Could not check the session lock (%s); taking the session as unlocked", why)
    _omarchy_check_failing = True
