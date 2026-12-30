import ctypes
import html
import json
import logging
import re
import shutil
import subprocess
import sys
from ctypes import wintypes
from pathlib import Path
from typing import Optional

from src.config.paths import data_dir
from src.os_integration import frozen
from src.os_integration.no_window import NO_WINDOW

if sys.platform == "win32":
    import winreg

logger = logging.getLogger(__name__)

_TASK_NAME = "SpotifyWallpaperEngine_LockScreen"
# The exe build packs this small exe (scripts/apply_lockscreen.py) inside the app.
HELPER_NAME = "apply-lockscreen.exe"
_CSP_KEY = r"SOFTWARE\Microsoft\Windows\CurrentVersion\PersonalizationCSP"
_SEE_MASK_NOCLOSEPROCESS = 0x00000040
_SW_HIDE = 0
_WAIT_TIMEOUT_MS = 30_000
# schtasks.exe is a console program. The app runs under pythonw, which has no
# console to share, so without this Windows opens one per call: a terminal
# flashing on screen on every track change.
_NO_WINDOW = NO_WINDOW


def follows_the_wallpaper() -> bool:
    """Off Windows there is nothing to sync: Omarchy's lock screen reads the
    same background link as the desktop (plugins/lock/Service.qml). Every
    call below is then a no-op, so no toggle can reach schtasks or UAC:
    install/ensure/uninstall report success, and is_task_installed() is
    always False, since there is no task."""
    return sys.platform != "win32"


def omarchy_shows_the_wallpaper(settings) -> bool:
    """Linux: the lock screen shows the app's wallpaper only on Omarchy with
    Omarchy as the backend (its lock screen reads the same link). Another
    backend, chosen or the only one there (awww, hyprpaper, swaybg, a
    command), leaves the lock screen (hyprlock or another) on its own
    background. Mirrors the pick in hyprland_wallpaper.linux_backends."""
    if sys.platform == "win32":
        return False
    from src.os_integration import omarchy_wallpaper

    if getattr(settings, "wallpaper_command", "").strip():
        return False
    if getattr(settings, "wallpaper_backend", "auto") not in ("auto", "omarchy"):
        return False
    return omarchy_wallpaper.background_link().parent.is_dir()


def _pending_path_file() -> Path:
    return data_dir() / "lockscreen_pending.json"


def _installed_helper() -> Path:
    return data_dir() / HELPER_NAME


def _sync_helper() -> bool:
    """Copies the helper packed in the exe to a folder that never moves. False
    when this exe has none. The task runs on every track change: it must not
    unpack the whole app each time, and it must not point at an exe the user
    replaces or moves when updating."""
    bundled = frozen.bundled_file(HELPER_NAME)
    if bundled is None or not bundled.exists():
        return False
    target = _installed_helper()
    try:
        if not target.exists() or target.read_bytes() != bundled.read_bytes():
            shutil.copyfile(bundled, target)
    except OSError as exc:
        logger.warning("Could not copy the lock screen helper to %s: %s", target, exc)
        return target.exists()
    return True


def refresh_helper() -> None:
    """At startup of the exe: an installed task keeps running the helper of an
    older build otherwise. Needs no elevation."""
    if frozen.is_frozen() and _installed_helper().exists():
        _sync_helper()


def _remove_helper() -> None:
    """The task is gone, so is the exe it ran. Exe build only: from source there is none."""
    if not frozen.is_frozen():
        return
    try:
        _installed_helper().unlink(missing_ok=True)
    except OSError as exc:
        logger.info("Could not remove the lock screen helper: %s", exc)


def _launch_command() -> str:
    if frozen.is_frozen():
        if _sync_helper():
            return f'"{_installed_helper()}"'
        return f'"{sys.executable}" --apply-lockscreen'
    main_script = Path(__file__).resolve().parents[2] / "main.py"
    pythonw = Path(sys.executable).with_name("pythonw.exe")
    interpreter = str(pythonw) if pythonw.exists() else sys.executable
    return f'"{interpreter}" "{main_script}" --apply-lockscreen'


class _ShellExecuteInfo(ctypes.Structure):
    _fields_ = [
        ("cbSize", wintypes.DWORD),
        ("fMask", ctypes.c_ulong),
        ("hwnd", wintypes.HWND),
        ("lpVerb", wintypes.LPCWSTR),
        ("lpFile", wintypes.LPCWSTR),
        ("lpParameters", wintypes.LPCWSTR),
        ("lpDirectory", wintypes.LPCWSTR),
        ("nShow", ctypes.c_int),
        ("hInstApp", wintypes.HINSTANCE),
        ("lpIDList", ctypes.c_void_p),
        ("lpClass", wintypes.LPCWSTR),
        ("hKeyClass", wintypes.HKEY),
        ("dwHotKey", wintypes.DWORD),
        ("hIcon", wintypes.HANDLE),
        ("hProcess", wintypes.HANDLE),
    ]


def _run_elevated(exe: str, params: str) -> bool:
    """Launches exe with the 'runas' verb (triggers one UAC prompt) and waits
    for it to finish. Returns False on a clean decline/failure instead of
    raising, since the caller must be able to continue running unelevated."""
    info = _ShellExecuteInfo()
    info.cbSize = ctypes.sizeof(info)
    info.fMask = _SEE_MASK_NOCLOSEPROCESS
    info.lpVerb = "runas"
    info.lpFile = exe
    info.lpParameters = params
    info.nShow = _SW_HIDE

    if not ctypes.windll.shell32.ShellExecuteExW(ctypes.byref(info)):
        error = ctypes.GetLastError()
        logger.warning("Elevated launch of %s failed or was declined (error %s)", exe, error)
        return False

    ctypes.windll.kernel32.WaitForSingleObject(info.hProcess, _WAIT_TIMEOUT_MS)
    exit_code = wintypes.DWORD()
    ctypes.windll.kernel32.GetExitCodeProcess(info.hProcess, ctypes.byref(exit_code))
    ctypes.windll.kernel32.CloseHandle(info.hProcess)
    return exit_code.value == 0


def is_task_installed() -> bool:
    if follows_the_wallpaper():
        return False
    result = subprocess.run(["schtasks", "/query", "/tn", _TASK_NAME], capture_output=True, creationflags=_NO_WINDOW)
    return result.returncode == 0


def install_task() -> bool:
    """Elevates once (UAC) to register a Task Scheduler task with 'highest'
    privileges. Windows treats that consent as durable for the task, so
    subsequent /run calls execute elevated without prompting again."""
    if follows_the_wallpaper():
        return True
    command = _launch_command()
    escaped_command = command.replace('"', '\\"')
    params = f'/create /tn "{_TASK_NAME}" /tr "{escaped_command}" /sc onlogon /rl highest /f'
    success = _run_elevated("schtasks.exe", params)
    if success:
        logger.info("Lock screen scheduled task installed")
    else:
        logger.warning("Lock screen scheduled task installation failed or was declined")
    return success


def _oem_encoding() -> str:
    """The code page console programs like schtasks write to a pipe."""
    return f"cp{ctypes.windll.kernel32.GetOEMCP()}"


def _registered_command() -> Optional[str]:
    """What the installed task runs ("<Command> <Arguments>"), or None."""
    result = subprocess.run(
        ["schtasks", "/query", "/tn", _TASK_NAME, "/xml"], capture_output=True, creationflags=_NO_WINDOW
    )
    if result.returncode != 0:
        return None
    # Declared UTF-16 but piped in the OEM code page (850 here), one byte per
    # character: decoding as UTF-8 would drop the "ã" of C:\Users\João and the
    # comparison would reinstall (one UAC) every time. A regex is enough for
    # two elements and avoids the XML parser tripping on the declaration.
    xml = result.stdout.decode(_oem_encoding(), errors="replace")
    command = re.search(r"<Command>(.*?)</Command>", xml, re.S)
    arguments = re.search(r"<Arguments>(.*?)</Arguments>", xml, re.S)
    if command is None:
        return None
    text = command.group(1).strip()
    if arguments is not None:
        text += " " + arguments.group(1).strip()
    return html.unescape(text)


def ensure_task() -> bool:
    """The task, pointing at this copy of the app. A task left by another
    folder (the app moved to its own clone) is replaced, not kept: it would
    run that folder's code with admin rights."""
    if follows_the_wallpaper():
        return True
    registered = _registered_command()
    if registered is not None and registered.lower() == _launch_command().lower():
        return True
    if registered is not None:
        logger.info("Lock screen task runs %s; reinstalling it for this folder", registered)
    return install_task()


def uninstall_task() -> bool:
    """False when the task is still there afterwards (UAC declined). The task
    was created elevated, and deleting it usually needs elevation too."""
    if follows_the_wallpaper():
        return True
    subprocess.run(["schtasks", "/delete", "/tn", _TASK_NAME, "/f"], capture_output=True, creationflags=_NO_WINDOW)
    if not is_task_installed():
        logger.info("Lock screen scheduled task removed")
        _remove_helper()
        return True
    if _run_elevated("schtasks.exe", f'/delete /tn "{_TASK_NAME}" /f') and not is_task_installed():
        logger.info("Lock screen scheduled task removed (elevated)")
        _remove_helper()
        return True
    logger.warning("Lock screen scheduled task could not be removed")
    return False


def request_update(path: Path) -> None:
    """Fire-and-forget: records the target path, then triggers the
    pre-elevated scheduled task. No UAC prompt on this path."""
    if follows_the_wallpaper():
        return
    try:
        _pending_path_file().write_text(json.dumps({"path": str(path.resolve())}), encoding="utf-8")
    except OSError as exc:
        logger.warning("Could not write lock screen pending path: %s", exc)
        return

    result = subprocess.run(["schtasks", "/run", "/tn", _TASK_NAME], capture_output=True, creationflags=_NO_WINDOW)
    if result.returncode != 0:
        logger.warning("Failed to trigger lock screen task: %s", result.stderr.decode(errors="ignore"))


def _read_pending_path() -> Optional[str]:
    pending = _pending_path_file()
    if not pending.exists():
        return None
    try:
        data = json.loads(pending.read_text(encoding="utf-8"))
        return data["path"]
    except (json.JSONDecodeError, OSError, KeyError) as exc:
        logger.error("Invalid lock screen pending file: %s", exc)
        return None


def _write_registry(image_path: str) -> None:
    with winreg.CreateKeyEx(winreg.HKEY_LOCAL_MACHINE, _CSP_KEY, 0, winreg.KEY_SET_VALUE) as key:
        winreg.SetValueEx(key, "LockScreenImagePath", 0, winreg.REG_SZ, image_path)
        winreg.SetValueEx(key, "LockScreenImageUrl", 0, winreg.REG_SZ, image_path)
        winreg.SetValueEx(key, "LockScreenImageStatus", 0, winreg.REG_DWORD, 1)


def apply_pending() -> None:
    """Runs elevated, invoked by the scheduled task. Reads the path written by
    request_update() and writes it into the registry keys Windows reads for
    the lock screen image."""
    if follows_the_wallpaper():
        return
    image_path = _read_pending_path()
    if image_path is None:
        return
    try:
        _write_registry(image_path)
        logger.info("Lock screen image set to %s", image_path)
    except OSError as exc:
        logger.error("Failed to write lock screen registry keys (are we elevated?): %s", exc)
