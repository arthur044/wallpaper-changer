import subprocess
import sys
from pathlib import Path

import pytest

from src.os_integration import lockscreen

_real_run = subprocess.run


def _program(args) -> str:
    """Bare program name: "schtasks" and C:\\Windows\\System32\\schtasks.exe alike."""
    first = args[0] if isinstance(args, (list, tuple)) else str(args).split()[0]
    return Path(str(first).strip('"')).name.lower()


@pytest.fixture(autouse=True)
def _no_real_scheduled_task(monkeypatch):
    """Every test, every file: nothing reaches the user's real lock screen task.

    A test once got to the real elevation through a fake /query that said the
    task survived: a real UAC prompt, and the user's task was deleted. A plain
    `schtasks /delete` or `/create` needs no UAC at all, so both are refused.
    Tests that need them patch subprocess.run / _run_elevated themselves,
    which replaces these guards for that test.
    """

    def refuse_elevation(exe, params):
        raise AssertionError(f"test reached the real elevation: {exe} {params}")

    def guarded_run(args, *more, **kwargs):
        if _program(args).startswith("schtasks"):
            raise AssertionError(f"test reached the real schtasks: {args}")
        return _real_run(args, *more, **kwargs)

    monkeypatch.setattr(lockscreen, "_run_elevated", refuse_elevation)
    monkeypatch.setattr(subprocess, "run", guarded_run)


@pytest.fixture(autouse=True)
def _no_real_home(monkeypatch, tmp_path_factory):
    """Every test, every file, off Windows: nothing lands in the user's real
    home.

    A test once wrote the real ~/.config/autostart entry on Linux (it would
    have started a stray copy of the app at the next login). Path.home()
    reads $HOME off Windows and config/data/cache/state follow the XDG
    variables there, so all of them point into a throwaway folder. On
    Windows Python reads USERPROFILE and the app APPDATA/LOCALAPPDATA, which
    this leaves alone, as before. $XDG_RUNTIME_DIR is left too: Qt's GTK
    platform theme finds the display through it, and without it the process
    exits; the flock tests give their own folder. Tests that need a specific
    home still patch it themselves."""
    home = tmp_path_factory.mktemp("home")
    monkeypatch.setenv("HOME", str(home))
    for var in ("XDG_CONFIG_HOME", "XDG_DATA_HOME", "XDG_CACHE_HOME", "XDG_STATE_HOME"):
        monkeypatch.delenv(var, raising=False)


@pytest.fixture(autouse=True)
def _qt_hosts_stop_ticking_after_the_test(monkeypatch):
    """Every QtHost a test builds is switched off when the test ends.

    A host left on keeps its 100 ms tick, and the tick shows its window again
    whenever Qt runs events, in any later test. Qt 6's quit() closes the
    windows but leaves the tick running, so a host from an earlier test once
    called a later test's patched set_window_layer: that test saw the wrong
    layer in 2 of 5 runs of the whole suite. Only the files that already
    imported qt_host are touched; the others never load Qt for this."""
    qt_host = sys.modules.get("src.lyrics_widget.qt_host")
    if qt_host is None:
        yield
        return
    hosts = []
    original_init = qt_host.QtHost.__init__

    def tracking_init(self, *args, **kwargs):
        original_init(self, *args, **kwargs)
        hosts.append(self)

    monkeypatch.setattr(qt_host.QtHost, "__init__", tracking_init)
    yield
    for host in hosts:
        host._timer.stop()
        for window in (host._window, host._mascot):
            if window is not None:
                window.hide()
