import threading
from typing import Callable, Optional

from PIL import Image

from src.config.settings import Settings
from src.graphics.art_cache import AlbumArtCache
from src.graphics.share_card import render_share_card
from src.spotify.client import NowPlaying


class ShareService:
    """Draws the share card for the track on the wallpaper. Call it off the Qt
    thread: a card takes a few hundred ms. [art_lock] is the one the wallpaper
    render holds while it uses [art_cache], which is not safe to use from two
    threads at once (its temporary files have fixed names)."""

    def __init__(
        self,
        on_screen: Callable[[], Optional[NowPlaying]],
        settings: Settings,
        art_cache: Optional[AlbumArtCache],
        art_lock: threading.Lock,
    ) -> None:
        self._on_screen = on_screen
        self._settings = settings
        self._art_cache = art_cache
        self._art_lock = art_lock

    def can_share(self) -> bool:
        return self._on_screen() is not None

    def shown_track(self) -> Optional[str]:
        """Which track is on the wallpaper (None: none), to notice a change."""
        now_playing = self._on_screen()
        return None if now_playing is None else f"{now_playing.album_id}|{now_playing.track_id}"

    def render(self, share_format: str, share_style: str) -> Optional[Image.Image]:
        """The card, or None when nothing is on the wallpaper yet."""
        now_playing = self._on_screen()
        if now_playing is None:
            return None
        with self._art_lock:
            return render_share_card(now_playing, self._settings, share_format, share_style, self._art_cache)
