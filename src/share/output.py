"""Where a share card goes: a PNG in the user's Pictures folder, or the
clipboard through wl-copy when Qt can't reach the Wayland one."""

import errno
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
        try:
            # Its buffer is freed even when it fails (CoTaskMemFree takes NULL).
            ctypes.oledll.shell32.SHGetKnownFolderPath(ctypes.byref(guid), 0, None, ctypes.byref(buffer))
            return Path(buffer.value) if buffer.value else None
        finally:
            ctypes.windll.ole32.CoTaskMemFree(ctypes.cast(buffer, wintypes.LPVOID))
    except (AttributeError, OSError, ValueError) as exc:
        logger.warning("Could not find the Pictures folder (%s); using ~/Pictures", exc)
        return None


def save_card(image: Image.Image, directory: Path, now: Callable[[], datetime] = datetime.now) -> Path:
    """Saves [image] as capa-<date>-<time>.png in [directory], never over an
    existing file. Written aside and linked in (a link fails on an existing
    name, where a rename would replace it), so a crash leaves no half PNG."""
    directory.mkdir(parents=True, exist_ok=True)
    stem = f"capa-{now():%Y%m%d-%H%M%S}"
    temporary = directory / f".{stem}.{uuid.uuid4().hex}.tmp"
    try:
        image.save(temporary, format="PNG")
        path = _link_to_free_name(temporary, directory, stem)
    finally:
        try:
            temporary.unlink()
        except OSError:
            pass
    logger.info("Saved share card to %s", path)
    return path


# What os.link raises where the file system has no hard links (FAT, some
# network shares): EPERM, EXDEV, ENOTSUP/EOPNOTSUPP, EMLINK, and on Windows
# ERROR_INVALID_FUNCTION. Anything else (EACCES, ENOSPC, EIO) is a real failure.
_NO_HARD_LINKS = {errno.EPERM, errno.EXDEV, errno.EMLINK, errno.ENOTSUP, getattr(errno, "EOPNOTSUPP", errno.ENOTSUP)}
_WINDOWS_INVALID_FUNCTION = 1


def _link_to_free_name(source: Path, directory: Path, stem: str) -> Path:
    counter = 1
    linking = True
    while True:
        path = directory / (f"{stem}.png" if counter == 1 else f"{stem}-{counter}.png")
        try:
            if linking:
                os.link(source, path)
            else:
                # Without hard links: created exclusively, so still never over a file.
                with source.open("rb") as src, path.open("xb") as dst:
                    try:
                        shutil.copyfileobj(src, dst)
                    except BaseException:
                        dst.close()
                        path.unlink()  # ours (created above): no half PNG left behind
                        raise
            return path
        except FileExistsError:
            counter += 1
        except OSError as exc:
            if not linking or not _lacks_hard_links(exc):
                raise
            linking = False


def _lacks_hard_links(exc: OSError) -> bool:
    return exc.errno in _NO_HARD_LINKS or getattr(exc, "winerror", None) == _WINDOWS_INVALID_FUNCTION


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
            # Not pipes: the child wl-copy forks to keep serving the clipboard
            # would hold them open, and run() would wait for it until timeout.
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=_COMMAND_TIMEOUT_SECONDS,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        logger.warning("wl-copy could not run: %s", exc)
        return False
    if result.returncode != 0:
        logger.warning("wl-copy failed with exit code %s", result.returncode)
        return False
    return True
