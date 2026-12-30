"""Wallpaper backends for Hyprland without Omarchy: awww (formerly swww,
preferred: it fades), hyprpaper over hyprctl, then swaybg. Each one writes a
new file per wallpaper into the same folder as the Omarchy backend and
removes the old ones, keeping the current and the one before it.

None of this was tried on a real distro yet: the commands follow the tools'
documentation and waypaper's use of them."""

import logging
import os
import shlex
import shutil
import signal
import subprocess
import time
from pathlib import Path
from typing import Callable, FrozenSet, Iterable, List, Optional, Sequence

from src.config.paths import state_dir
from src.os_integration import hyprland, omarchy_wallpaper
from src.os_integration.wallpaper_unavailable import WallpaperUnavailable

logger = logging.getLogger(__name__)

_PREFIX = "wallpaper_"
_COMMAND_TIMEOUT_S = 10.0
# How long a just-started daemon gets to answer before the change is given up.
_DAEMON_START_WAIT_S = 2.0
_DAEMON_POLL_S = 0.1
# swaybg is replaced by starting a new one and stopping the old one after
# this: the new one is drawing by then, so there is no frame without a background.
_SWAYBG_SETTLE_S = 0.3
# The shell's own fade, as the Omarchy backend's smooth change.
_FADE_S = "0.4"
_HYPRPAPER_ERRORS = ("error", "couldn't", "could not", "failed", "invalid")


def _wayland() -> bool:
    return bool(os.environ.get("WAYLAND_DISPLAY"))


def _hyprland() -> bool:
    return bool(os.environ.get("HYPRLAND_INSTANCE_SIGNATURE"))


def _quiet_popen(popen: Callable, command: List[str]):
    """A daemon of its own: its own session, so it outlives the app (the
    wallpaper stays after quitting) and no terminal signal reaches it."""
    return popen(
        command,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        start_new_session=True,
    )


class _FileBackend:
    """A new file for every wallpaper (a tool that keys on the path, like
    hyprpaper's preload, would show an old one again), old ones removed."""

    name = "?"

    def __init__(self) -> None:
        self._current: Optional[Path] = None
        self._previous: Optional[Path] = None

    def next_output_path(self) -> Path:
        folder = state_dir() / "wallpaper"
        folder.mkdir(parents=True, exist_ok=True)
        return folder / f"{_PREFIX}{time.time_ns()}.png"

    def pinned_paths(self) -> FrozenSet[Path]:
        """The current file (a restarted daemon may read it again), the one
        before it, and whatever Omarchy's link points to, should Omarchy be
        here too: its lock screen reads that file."""
        own = {path for path in (self._current, self._previous) if path is not None}
        return frozenset(own) | omarchy_wallpaper.pinned_paths()

    def _check_file(self, path: Path) -> Path:
        if not path.is_file():
            raise OSError(f"Wallpaper file does not exist: {path}")
        return path.resolve()

    def _applied(self, absolute: Path) -> None:
        if absolute != self._current:
            self._previous, self._current = self._current, absolute
        logger.info("Wallpaper set to %s (%s)", absolute, self.name)
        pinned = self.pinned_paths()
        for file in (state_dir() / "wallpaper").glob(f"{_PREFIX}*.png"):
            if file.resolve() in pinned:
                continue
            try:
                file.unlink()
            except OSError as exc:
                logger.debug("Could not remove old wallpaper %s: %s", file, exc)


class AwwwBackend(_FileBackend):
    """`awww img` (or `swww img` where the old name is still packaged). Starts
    the daemon once if it isn't answering, again only after a change went
    through: one that never comes up isn't started on every track. [smooth]
    is a 0.4 s fade."""

    name = "awww"

    def __init__(
        self,
        which: Callable = shutil.which,
        run: Callable = subprocess.run,
        popen: Callable = subprocess.Popen,
        sleep: Callable[[float], None] = time.sleep,
    ) -> None:
        super().__init__()
        self._which, self._run, self._popen, self._sleep = which, run, popen, sleep
        self._started_daemon = False

    def _binary(self) -> Optional[str]:
        return next((name for name in ("awww", "swww") if self._which(name)), None)

    def available(self) -> bool:
        return _wayland() and self._binary() is not None

    @property
    def daemon_command(self) -> Optional[str]:
        """What Hyprland starts at login for it (hyprland_config)."""
        binary = self._binary()
        return f"{binary}-daemon" if binary else None

    def apply(self, path: Path, smooth: bool) -> None:
        absolute = self._check_file(path)
        binary = self._binary()
        if binary is None:
            raise WallpaperUnavailable("neither awww nor swww is installed")
        command = [binary, "img", str(absolute), "--transition-type", "fade" if smooth else "none"]
        if smooth:
            command += ["--transition-duration", _FADE_S]
        error = self._try(command)
        if error is not None and not self._started_daemon:
            # Usually the daemon isn't running yet: start it once, then retry.
            self._started_daemon = True
            logger.info("Starting %s-daemon (%s)", binary, error)
            try:
                _quiet_popen(self._popen, [f"{binary}-daemon"])
            except OSError as exc:
                raise WallpaperUnavailable(f"could not start {binary}-daemon: {exc}") from exc
            self._wait_for_daemon(binary)
            error = self._try(command)
        if error is not None:
            raise WallpaperUnavailable(f"{binary} img failed: {error}")
        # Worked: should the daemon die later, the next failure starts it again.
        self._started_daemon = False
        self._applied(absolute)

    def _wait_for_daemon(self, binary: str) -> None:
        waited = 0.0
        while waited < _DAEMON_START_WAIT_S:
            if self._try([binary, "query"]) is None:
                return
            self._sleep(_DAEMON_POLL_S)
            waited += _DAEMON_POLL_S

    def _try(self, command: List[str]) -> Optional[str]:
        """None when the command worked, else why it didn't."""
        try:
            result = self._run(command, capture_output=True, text=True, timeout=_COMMAND_TIMEOUT_S)
        except (OSError, subprocess.SubprocessError) as exc:
            return str(exc)
        if result.returncode != 0:
            return f"exit {result.returncode}: {(result.stderr or result.stdout or '').strip()[:200]}"
        return None


class HyprpaperBackend(_FileBackend):
    """hyprpaper through `hyprctl hyprpaper`, on every enabled monitor.
    `preload` and `unload unused` are for hyprpaper before 0.8, which needs
    them; 0.8 dropped preloading, so their failure is ignored. Starts
    hyprpaper once if it isn't answering, again only after a change went
    through. No fade."""

    name = "hyprpaper"

    def __init__(
        self,
        which: Callable = shutil.which,
        run: Callable = subprocess.run,
        popen: Callable = subprocess.Popen,
        sleep: Callable[[float], None] = time.sleep,
        monitor_names: Optional[Callable[[], List[str]]] = None,
    ) -> None:
        super().__init__()
        self._which, self._run, self._popen, self._sleep = which, run, popen, sleep
        self._monitor_names = monitor_names if monitor_names is not None else self._hyprctl_monitor_names
        self._started_daemon = False

    def available(self) -> bool:
        return _hyprland() and bool(self._which("hyprpaper")) and bool(self._which("hyprctl"))

    daemon_command = "hyprpaper"

    def apply(self, path: Path, smooth: bool) -> None:
        absolute = self._check_file(path)
        try:
            names = self._monitor_names()
        except (OSError, ValueError, subprocess.SubprocessError) as exc:
            raise WallpaperUnavailable(f"could not list Hyprland's monitors: {exc}") from exc
        if not names:
            raise WallpaperUnavailable("hyprctl lists no enabled monitor")
        error = self._set_everywhere(absolute, names)
        if error is not None and not self._started_daemon:
            self._started_daemon = True
            logger.info("Starting hyprpaper (%s)", error)
            try:
                _quiet_popen(self._popen, ["hyprpaper"])
            except OSError as exc:
                raise WallpaperUnavailable(f"could not start hyprpaper: {exc}") from exc
            self._sleep(_DAEMON_START_WAIT_S)
            error = self._set_everywhere(absolute, names)
        if error is not None:
            raise WallpaperUnavailable(f"hyprpaper did not take the wallpaper: {error}")
        self._hyprctl("unload", "unused")
        # Worked: should hyprpaper die later, the next failure starts it again.
        self._started_daemon = False
        self._applied(absolute)

    def _set_everywhere(self, absolute: Path, names: Sequence[str]) -> Optional[str]:
        self._hyprctl("preload", str(absolute))
        for name in names:
            error = self._hyprctl("wallpaper", f"{name},{absolute}")
            if error is not None:
                return error
        return None

    def _hyprctl(self, *arguments: str) -> Optional[str]:
        try:
            result = self._run(
                ["hyprctl", "hyprpaper", *arguments], capture_output=True, text=True, timeout=_COMMAND_TIMEOUT_S
            )
        except (OSError, subprocess.SubprocessError) as exc:
            return str(exc)
        answer = (result.stdout or result.stderr or "").strip()
        if result.returncode != 0 or any(word in answer.lower() for word in _HYPRPAPER_ERRORS):
            return f"exit {result.returncode}: {answer[:200]}"
        return None

    def _hyprctl_monitor_names(self) -> List[str]:
        return [
            monitor["name"]
            for monitor in hyprland.monitors(self._run)
            if isinstance(monitor, dict)
            and monitor.get("name")
            and not monitor.get("disabled", False)
            and monitor.get("mirrorOf", "none") in ("none", "", None)
        ]


class SwaybgBackend(_FileBackend):
    """A new swaybg per wallpaper, the old one stopped once the new one is
    up. Its pid is saved, so the swaybg a previous run of the app left
    drawing is stopped too, never another program's. No fade."""

    name = "swaybg"

    def __init__(
        self,
        which: Callable = shutil.which,
        popen: Callable = subprocess.Popen,
        sleep: Callable[[float], None] = time.sleep,
        kill: Callable[[int, int], None] = os.kill,
        pid_file: Optional[Path] = None,
    ) -> None:
        super().__init__()
        self._which, self._popen, self._sleep, self._kill = which, popen, sleep, kill
        self._pid_file = pid_file

    def available(self) -> bool:
        return _wayland() and bool(self._which("swaybg"))

    def apply(self, path: Path, smooth: bool) -> None:
        absolute = self._check_file(path)
        try:
            process = _quiet_popen(self._popen, ["swaybg", "-i", str(absolute), "-m", "fill"])
        except OSError as exc:
            raise WallpaperUnavailable(f"could not start swaybg: {exc}") from exc
        self._sleep(_SWAYBG_SETTLE_S)
        if process.poll() is not None:
            raise WallpaperUnavailable(f"swaybg exited right away ({process.returncode})")
        previous = self._saved_pid()
        self._save_pid(process.pid)
        if previous is not None and previous != process.pid:
            self._stop(previous)
        self._applied(absolute)

    def _pid_path(self) -> Path:
        return self._pid_file if self._pid_file is not None else state_dir() / "swaybg.pid"

    def _saved_pid(self) -> Optional[int]:
        try:
            return int(self._pid_path().read_text(encoding="utf-8").strip())
        except (OSError, ValueError):
            return None

    def _save_pid(self, pid: int) -> None:
        try:
            self._pid_path().parent.mkdir(parents=True, exist_ok=True)
            self._pid_path().write_text(str(pid), encoding="utf-8")
        except OSError as exc:
            logger.warning("Could not save swaybg's pid: %s", exc)

    def _stop(self, pid: int) -> None:
        # Only if that pid is still a swaybg: after a reboot it can be anything.
        if not _is_swaybg(pid):
            return
        try:
            self._kill(pid, signal.SIGTERM)
        except OSError as exc:
            logger.debug("Could not stop the old swaybg (%s): %s", pid, exc)


def _is_swaybg(pid: int) -> bool:
    try:
        command = Path(f"/proc/{pid}/cmdline").read_bytes().split(b"\0")[0]
    except OSError:
        return False
    return os.path.basename(command.decode(errors="replace")) == "swaybg"


class CommandBackend(_FileBackend):
    """`wallpaper_command`: any other setup (GNOME, KDE, Sway, X11...). Split
    like a shell would (shlex) but run without one; every `{path}` becomes the
    file, or the file goes last when there is none. Exit 0 is success."""

    name = "command"

    def __init__(self, template: str, run: Callable = subprocess.run) -> None:
        super().__init__()
        self._template = template
        self._run = run

    def argv(self, path: Path) -> List[str]:
        try:
            parts = shlex.split(self._template)
        except ValueError as exc:
            raise WallpaperUnavailable(f"wallpaper_command can't be read: {exc}") from exc
        if not parts:
            raise WallpaperUnavailable("wallpaper_command is empty")
        if not any("{path}" in part for part in parts):
            return parts + [str(path)]
        return [part.replace("{path}", str(path)) for part in parts]

    def available(self) -> bool:
        return bool(self._template.strip())

    def apply(self, path: Path, smooth: bool) -> None:
        absolute = self._check_file(path)
        command = self.argv(absolute)
        try:
            result = self._run(command, capture_output=True, text=True, timeout=_COMMAND_TIMEOUT_S)
        except (OSError, subprocess.SubprocessError) as exc:
            raise WallpaperUnavailable(f"wallpaper_command could not run: {exc}") from exc
        if result.returncode != 0:
            output = (result.stderr or result.stdout or "").strip()[:200]
            raise WallpaperUnavailable(f"wallpaper_command failed ({result.returncode}): {output}")
        self._applied(absolute)


def linux_backends(choice: str, command: str = "") -> Iterable:
    """The candidates, in order. `wallpaper_command`, when set, is the only
    one; so is an explicit `wallpaper_backend`: both win even over Omarchy.
    auto keeps Omarchy first."""
    from src.os_integration.wallpaper_backend import OmarchyBackend

    if command.strip():
        return [CommandBackend(command)]

    by_name = {
        "omarchy": OmarchyBackend,
        "awww": AwwwBackend,
        "swww": AwwwBackend,
        "hyprpaper": HyprpaperBackend,
        "swaybg": SwaybgBackend,
    }
    if choice in by_name:
        return [by_name[choice]()]
    return [OmarchyBackend(), AwwwBackend(), HyprpaperBackend(), SwaybgBackend()]
