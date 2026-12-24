"""Where a share card goes: a PNG in the user's Pictures folder, or the
clipboard through wl-copy when Qt can't reach the Wayland one."""

import logging
import os
import shutil
import subprocess
import sys
import uuid
from datetime import datetime
from io import BytesIO
from pathlib import Path
from typing import Callable, Optional

from PIL import Image

logger = logging.getLogger(__name__)

_COMMAND_TIMEOUT_SECONDS = 5
# FOLDERID_Pictures: where Windows keeps Pictures, moved to OneDrive or not.
_FOLDERID_PICTURES = "{33E28130-4E1E-4676-835A-98395C3BC3BB}"


def pictures_dir() -> Path:
    """The user's Pictures folder: the known folder on Windows, XDG_PICTURES_DIR
    elsewhere (xdg-user-dir reads user-dirs.dirs), else ~/Pictures."""
    found = _windows_pictures() if sys.platform == "win32" else _xdg_pictures()
    return found or Path.home() / "Pictures"


def _xdg_pictures() -> Optional[Path]:
    try:
        result = subprocess.run(
            ["xdg-user-dir", "PICTURES"], capture_output=True, text=True, timeout=_COMMAND_TIMEOUT_SECONDS
        )
    except (OSError, subprocess.SubprocessError):
        return None
    path = Path(result.stdout.strip()) if result.returncode == 0 and result.stdout.strip() else None
    # xdg-user-dir answers $HOME when PICTURES isn't set: not a Pictures folder.
    if path is None or path == Path.home():
        return None
    return path


def _windows_pictures() -> Optional[Path]:
    try:
        import ctypes
        from ctypes import wintypes

        guid = (ctypes.c_byte * 16)()
        # oledll: a failed HRESULT raises OSError instead of passing unnoticed.
        ctypes.oledll.ole32.CLSIDFromString(_FOLDERID_PICTURES, ctypes.byref(guid))
        buffer = ctypes.c_wchar_p()
        ctypes.oledll.shell32.SHGetKnownFolderPath(ctypes.byref(guid), 0, None, ctypes.byref(buffer))
        try:
            return Path(buffer.value) if buffer.value else None
        finally:
            ctypes.windll.ole32.CoTaskMemFree(ctypes.cast(buffer, wintypes.LPVOID))
    except (AttributeError, OSError, ValueError) as exc:
        logger.warning("Could not find the Pictures folder (%s); using ~/Pictures", exc)
        return None


def save_card(image: Image.Image, directory: Path, now: Callable[[], datetime] = datetime.now) -> Path:
    """Saves [image] as capa-<date>-<time>.png in [directory], never over an
    existing file. Written aside and moved in, so a crash leaves no half PNG."""
    directory.mkdir(parents=True, exist_ok=True)
    stem = f"capa-{now():%Y%m%d-%H%M%S}"
    path = directory / f"{stem}.png"
    counter = 2
    while path.exists():
        path = directory / f"{stem}-{counter}.png"
        counter += 1
    temporary = directory / f".{path.name}.{uuid.uuid4().hex}.tmp"
    try:
        image.save(temporary, format="PNG")
        os.replace(temporary, path)
    except BaseException:
        try:
            temporary.unlink()
        except OSError:
            pass
        raise
    logger.info("Saved share card to %s", path)
    return path


def png_bytes(image: Image.Image) -> bytes:
    buffer = BytesIO()
    image.save(buffer, format="PNG")
    return buffer.getvalue()


def wl_copy_available() -> bool:
    """A Wayland session with wl-copy on PATH (wl-clipboard)."""
    return sys.platform != "win32" and bool(os.environ.get("WAYLAND_DISPLAY")) and shutil.which("wl-copy") is not None


def copy_with_wl_copy(image: Image.Image) -> bool:
    """The card on the Wayland clipboard as image/png; False when it failed.
    wl-copy forks a process that keeps serving the clipboard, so the copy
    lasts after this returns."""
    try:
        result = subprocess.run(
            ["wl-copy", "--type", "image/png"],
            input=png_bytes(image),
            capture_output=True,
            timeout=_COMMAND_TIMEOUT_SECONDS,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        logger.warning("wl-copy could not run: %s", exc)
        return False
    if result.returncode != 0:
        logger.warning("wl-copy failed (%s): %s", result.returncode, result.stderr.decode(errors="replace").strip())
        return False
    return True
