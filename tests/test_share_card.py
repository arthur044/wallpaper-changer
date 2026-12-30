import io

import pytest
from PIL import Image

from src.config.settings import Settings
from src.graphics import share_card
from src.graphics.art_cache import AlbumArtCache
from src.graphics.layout import ArtLayout
from src.graphics.share_card import (
    SHARE_SIZES,
    render_share_card,
    share_layout,
    share_settings,
)
from src.spotify.client import NowPlaying


def _png_bytes(image: Image.Image) -> bytes:
    buffer = io.BytesIO()
    image.save(buffer, format="PNG")
    return buffer.getvalue()


def _art() -> bytes:
    art = Image.new("RGB", (64, 64), (200, 30, 30))
    art.paste((30, 30, 200), (0, 32, 64, 64))
    return _png_bytes(art)


def _playing(album_id="a1", art_url="https://i.scdn.co/image/x"):
    return NowPlaying(
        is_playing=False,
        track_id="t1",
        album_id=album_id,
        art_url=art_url,
        track_name="Home",
        artist_name="Dream Theater",
    )


@pytest.fixture
def downloads(monkeypatch):
    calls = []

    def fake_download(url):
        calls.append(url)
        return _art()

    monkeypatch.setattr("src.graphics.renderer.download_art", fake_download)
    return calls


@pytest.mark.parametrize("share_format", ["story", "square"])
def test_the_card_has_the_format_size(downloads, share_format):
    card = render_share_card(_playing(), Settings(), share_format, "wallpaper")

    assert card.size == SHARE_SIZES[share_format]
    assert card.mode == "RGB"


@pytest.mark.parametrize("share_format", ["story", "square"])
def test_art_and_text_fit_inside_the_card(share_format):
    layout = share_layout(share_format)
    width, height = layout.canvas_size
    x, y = layout.art_position

    assert layout.art_size < width
    assert x == (width - layout.art_size) // 2
    assert y + layout.art_size + share_card._text_height() <= height
    # Art plus text centered top to bottom, to the pixel.
    assert abs(y - (height - y - layout.art_size - share_card._text_height())) <= 1


def test_the_art_sits_where_the_layout_puts_it(downloads):
    card = render_share_card(_playing(), Settings(corner_radius=0), "square", "wallpaper")
    layout = share_layout("square")
    x, y = layout.art_position
    quarter = layout.art_size // 4

    assert card.getpixel((x + quarter, y + quarter)) == (200, 30, 30)
    assert card.getpixel((x + quarter, y + layout.art_size - quarter)) == (30, 30, 200)


def test_without_a_resolved_album_there_is_no_card(downloads):
    assert render_share_card(None, Settings(), "story", "wallpaper") is None
    assert render_share_card(_playing(album_id=None), Settings(), "story", "wallpaper") is None
    assert render_share_card(_playing(art_url=None), Settings(), "story", "wallpaper") is None
    assert downloads == []


def test_wallpaper_style_keeps_the_wallpaper_look():
    settings = Settings(background_style="mesh", art_frame="double", share_background_style="blur")

    drawn = share_settings(settings, "wallpaper")

    assert drawn.background_style == "mesh"
    assert drawn.art_frame == "double"
    assert drawn is not settings


def test_custom_style_takes_the_share_overrides():
    settings = Settings(
        background_style="solid",
        art_frame="none",
        art_glow=False,
        text_card="none",
        blur_strength=26,
        corner_radius=16,
        share_background_style="mesh",
        share_art_frame="single",
        share_art_glow=True,
        share_text_card="glass",
        share_blur_strength=70,
        share_corner_radius=48,
    )

    drawn = share_settings(settings, "custom")

    assert (drawn.background_style, drawn.art_frame, drawn.art_glow, drawn.text_card) == (
        "mesh",
        "single",
        True,
        "glass",
    )
    assert (drawn.blur_strength, drawn.corner_radius) == (70, 48)
    # The wallpaper's own settings are left as they were.
    assert settings.background_style == "solid"
    assert settings.corner_radius == 16


def test_custom_and_wallpaper_styles_draw_differently(downloads):
    settings = Settings(background_style="solid", share_background_style="blur")

    plain = render_share_card(_playing(), settings, "story", "wallpaper")
    custom = render_share_card(_playing(), settings, "story", "custom")

    assert plain.getpixel((5, 5)) != custom.getpixel((5, 5))


def test_the_card_writes_nothing_but_the_art_cache(tmp_path, downloads):
    art_dir = tmp_path / "art"
    cache = AlbumArtCache(art_dir)

    render_share_card(_playing(), Settings(), "story", "custom", cache)
    render_share_card(_playing(), Settings(), "square", "wallpaper", cache)

    written = sorted(p.relative_to(tmp_path).as_posix() for p in tmp_path.rglob("*") if p.is_file())
    assert all(path.startswith("art/") for path in written)
    assert not any(path.endswith(".png") for path in written)
    # The art is downloaded once, then read from the art cache.
    assert len(downloads) == 1


def test_the_card_never_reads_or_writes_the_base_cache(tmp_path, monkeypatch, downloads):
    def refuse(*args, **kwargs):
        raise AssertionError("the share card touched the base cache")

    monkeypatch.setattr("src.graphics.renderer._load_cached_base", refuse)
    monkeypatch.setattr("src.graphics.renderer._save_png_atomically", refuse)
    monkeypatch.setattr("src.graphics.renderer.prune_album_bases", refuse)
    monkeypatch.setattr("src.graphics.renderer.mark_used", refuse)

    assert render_share_card(_playing(), Settings(), "story", "custom") is not None


def test_the_text_is_drawn_below_the_art(downloads):
    settings = Settings(background_style="solid")
    with_text = render_share_card(_playing(), settings, "story", "wallpaper")
    no_text = render_share_card(
        NowPlaying(False, "t1", "a1", "https://i.scdn.co/image/x", None, None), settings, "story", "wallpaper"
    )
    layout = share_layout("story")
    band_top = layout.art_position[1] + layout.art_size
    band = (0, band_top, layout.canvas_size[0], band_top + share_card._text_height())

    assert with_text.crop(band).tobytes() != no_text.crop(band).tobytes()


@pytest.mark.parametrize(
    ("share_format", "style"),
    [("landscape", "wallpaper"), ("story", "mine")],
    ids=["unknown_format", "unknown_style"],
)
def test_an_unknown_format_or_style_is_refused(downloads, share_format, style):
    with pytest.raises(ValueError):
        render_share_card(_playing(), Settings(), share_format, style)


@pytest.mark.parametrize("text_card", ["none", "glass"])
@pytest.mark.parametrize("canvas_size", [(1920, 1080), (1080, 1920), (400, 300)])
def test_without_type_height_the_wallpaper_text_is_unchanged(text_card, canvas_size):
    # The wallpaper passes no type_height: it must draw exactly as when the
    # text was always sized by the canvas height.
    from src.graphics.renderer import _draw_track_info

    width, height = canvas_size
    art_size = int(min(width, height) * 0.5)
    layout = ArtLayout(canvas_size, art_size, ((width - art_size) // 2, (height - art_size) // 3))
    background = Image.new("RGB", canvas_size, (40, 90, 160))
    background.paste((220, 200, 40), (0, height // 2, width, height))
    default, explicit = background.copy(), background.copy()

    _draw_track_info(default, layout, text_card, "Home", "Dream Theater")
    _draw_track_info(explicit, layout, text_card, "Home", "Dream Theater", type_height=height)

    assert default.tobytes() == explicit.tobytes()
    assert default.tobytes() != background.tobytes()
