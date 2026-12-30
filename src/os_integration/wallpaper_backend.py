"""Who puts the drawn wallpaper on screen. One backend is picked when the app
starts (detect_backend) and used for every render after that; the render
itself does not change per backend."""

import logging
from pathlib import Path
from typing import FrozenSet, Optional, Protocol, Sequence

from src.config.paths import cache_dir
from src.os_integration import omarchy_wallpaper, wallpaper
from src.os_integration.wallpaper_unavailable import WallpaperUnavailable

logger = logging.getLogger(__name__)


class WallpaperBackend(Protocol):
    name: str

    def available(self) -> bool:
        """Whether this system has what the backend needs. Cheap, no side effects."""

    def next_output_path(self) -> Path:
        """Where the next drawn wallpaper is written before apply()."""

    def apply(self, path: Path, smooth: bool) -> None:
        """Puts [path] on screen. Raises WallpaperUnavailable when the system
        takes none, OSError for anything else."""

    def pinned_paths(self) -> FrozenSet[Path]:
        """Our wallpaper files the screen may still show: never removed."""


class OmarchyBackend:
    """Omarchy's background link plus its shell's IPC (omarchy_wallpaper)."""

    name = "omarchy"

    def available(self) -> bool:
        return omarchy_wallpaper.background_link().parent.is_dir()

    def next_output_path(self) -> Path:
        return omarchy_wallpaper.next_output_path()

    def apply(self, path: Path, smooth: bool) -> None:
        omarchy_wallpaper.set_wallpaper(path, smooth=smooth)

    def pinned_paths(self) -> FrozenSet[Path]:
        return omarchy_wallpaper.pinned_paths()


class WindowsBackend:
    """SystemParametersInfoW / IActiveDesktop (wallpaper.py)."""

    name = "windows"

    def available(self) -> bool:
        return True

    def next_output_path(self) -> Path:
        return wallpaper.next_output_path()

    def apply(self, path: Path, smooth: bool) -> None:
        wallpaper.set_wallpaper(path, smooth=smooth)

    def pinned_paths(self) -> FrozenSet[Path]:
        # Two fixed files, rewritten in turn: nothing of ours piles up.
        return frozenset()


class NoBackend:
    """Nothing on this system takes a wallpaper from us. Every render still
    draws (the lyrics widget's tint follows the album), into one file that is
    overwritten, so nothing piles up; apply() raises WallpaperUnavailable,
    which the poller logs once without forgetting the song."""

    name = "none"

    def __init__(self, tried: Sequence[str] = ()):
        self._tried = tuple(tried)

    def available(self) -> bool:
        return False

    def next_output_path(self) -> Path:
        return cache_dir() / "wallpaper_unapplied.png"

    def apply(self, path: Path, smooth: bool) -> None:
        tried = ", ".join(self._tried) or "none"
        raise WallpaperUnavailable(f"no wallpaper backend available on this system (tried: {tried})")

    def pinned_paths(self) -> FrozenSet[Path]:
        return frozenset()


def detect_backend(candidates: Sequence[WallpaperBackend]) -> WallpaperBackend:
    """The first available candidate, in order; NoBackend when none is."""
    chosen: Optional[WallpaperBackend] = next((backend for backend in candidates if backend.available()), None)
    if chosen is None:
        tried = [backend.name for backend in candidates]
        logger.warning("No wallpaper backend available (tried: %s): the wallpaper won't change", ", ".join(tried) or "none")
        chosen = NoBackend(tried=tried)
    else:
        logger.info("Wallpaper backend: %s", chosen.name)
    return chosen
