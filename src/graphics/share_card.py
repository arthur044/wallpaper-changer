"""The share card: the track on the wallpaper as an image to post, story
(9:16) or square, with the album art, the track and the artist.

Drawn in memory with the wallpaper's own pieces (_build_base_canvas and
_draw_track_info) on a layout of its own: the screen's layout sizes the art by
the canvas height, which on a portrait canvas would push the art past the
width. Nothing is read from or written to the base cache: a custom style must
never evict the wallpaper's base. The art comes from the art cache (or the
Spotify CDN when it has none), never from the local session, and no Web API
call is made."""

import dataclasses
import logging
from typing import Dict, Optional, Tuple

from PIL import Image

from src.config.settings import SHARE_STYLES, Settings
from src.graphics.art_cache import AlbumArtCache
from src.graphics.layout import ArtLayout
from src.graphics.renderer import _base_from_art, _draw_track_info, _font_sizes
from src.spotify.client import NowPlaying

logger = logging.getLogger(__name__)

SHARE_SIZES: Dict[str, Tuple[int, int]] = {"story": (1080, 1920), "square": (1080, 1080)}
# Art side as a fraction of the image width.
_ART_OF_WIDTH = {"story": 0.80, "square": 0.60}
# Text is sized as on a 1920-tall canvas in both formats, so the square card
# shows the same type as the story one instead of a smaller copy.
SHARE_TYPE_HEIGHT = 1920


def share_settings(settings: Settings, style: str) -> Settings:
    """A copy of [settings] to draw the card with: the wallpaper's own look, or
    the share_* overrides for "custom". A copy either way, because the tray
    edits [settings] from another thread."""
    snapshot = dataclasses.replace(settings)
    if style != "custom":
        return snapshot
    return dataclasses.replace(
        snapshot,
        background_style=snapshot.share_background_style,
        art_frame=snapshot.share_art_frame,
        art_glow=snapshot.share_art_glow,
        text_card=snapshot.share_text_card,
        blur_strength=snapshot.share_blur_strength,
        corner_radius=snapshot.share_corner_radius,
    )


def _text_height() -> int:
    """Height of the title and artist lines and the gaps before and between
    them, as _layout_track_info places them at SHARE_TYPE_HEIGHT."""
    title_size, artist_size = _font_sizes(SHARE_TYPE_HEIGHT)
    return int(SHARE_TYPE_HEIGHT * 0.035) + title_size + int(SHARE_TYPE_HEIGHT * 0.012) + artist_size


def share_layout(share_format: str) -> ArtLayout:
    """Art centered across, and art plus text centered top to bottom."""
    width, height = SHARE_SIZES[share_format]
    art_size = int(width * _ART_OF_WIDTH[share_format])
    top = max(0, (height - art_size - _text_height()) // 2)
    return ArtLayout(canvas_size=(width, height), art_size=art_size, art_position=((width - art_size) // 2, top))


def render_share_card(
    now_playing: Optional[NowPlaying],
    settings: Settings,
    share_format: str,
    share_style: str,
    art_cache: Optional[AlbumArtCache] = None,
) -> Optional[Image.Image]:
    """The card for [now_playing], or None when it has no resolved album (the
    art is always Spotify's own, so without it there is nothing to draw)."""
    if now_playing is None or not now_playing.album_id or not now_playing.art_url:
        return None
    if share_format not in SHARE_SIZES:
        raise ValueError(f"Unknown share format: {share_format!r}")
    if share_style not in SHARE_STYLES:
        raise ValueError(f"Unknown share style: {share_style!r}")
    drawn = share_settings(settings, share_style)
    layout = share_layout(share_format)
    card = _base_from_art(now_playing, drawn, layout, art_cache)
    _draw_track_info(
        card, layout, drawn.text_card, now_playing.track_name, now_playing.artist_name, SHARE_TYPE_HEIGHT
    )
    logger.info("Rendered %s share card for album %s (%s style)", share_format, now_playing.album_id, share_style)
    return card
