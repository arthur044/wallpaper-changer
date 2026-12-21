"""The mascot's pure parts: what it says, which frame, the bubble's colors.
The lyric lines here are made up."""

import pytest

from src.lyrics_widget.view_model import Phase, View
from src.mascot import model, sprite
from src.mascot.model import (
    DARK_TEXT,
    DEFAULT_BUBBLE,
    LIGHT_TEXT,
    MIN_CONTRAST,
    SYMBOLS,
    bubble_colors,
    contrast,
    default_position,
    mascot_view,
    singing_line,
)
from src.mascot.sprite import Frame

LINES = ("a made-up first line", "", "another invented phrase")


def test_the_sprite_frames_are_full_grids_of_known_colors():
    for frame in Frame:
        rows = sprite.FRAMES[frame]
        assert len(rows) == sprite.HEIGHT
        assert all(len(row) == sprite.WIDTH for row in rows)
        assert set("".join(rows)) <= set(sprite.PALETTE)


def test_animation_frames_are_all_distinct():
    assert len({sprite.FRAMES[frame] for frame in Frame}) == len(Frame)


def test_it_sings_the_current_line_until_the_next_one_starts():
    view = View(Phase.SYNCED, LINES, current=0)

    assert singing_line(view) == "a made-up first line"
    shown = mascot_view(view, now=10.0)
    assert shown.visible and shown.singing and shown.text == "a made-up first line"
    assert shown.frame in model.TALK_FRAMES


def test_the_mouth_moves_while_the_line_lasts():
    view = View(Phase.SYNCED, LINES, current=2)
    frames = {mascot_view(view, now=t / 10).frame for t in range(10)}
    assert frames == set(model.TALK_FRAMES)


@pytest.mark.parametrize(
    "view",
    [
        View(Phase.SYNCED, LINES, current=None),  # before the first line
        View(Phase.SYNCED, LINES, current=1),  # a stanza break
        View(Phase.TEXT, LINES),
        View(Phase.LOADING),
        View(Phase.NO_LYRICS),
        View(Phase.INSTRUMENTAL),
        View(Phase.UNAVAILABLE),
        View(Phase.NO_SOURCE),
    ],
)
def test_without_a_line_to_sing_it_shows_music_symbols_and_rests(view):
    shown = mascot_view(view, now=0.5)
    assert shown.visible and not shown.singing
    assert shown.frame in model.IDLE_FRAMES
    assert shown.text and all(part in SYMBOLS for part in shown.text.split(" "))


def test_idle_animation_cycles_breathe_blink_and_glint():
    view = View(Phase.INSTRUMENTAL)
    frames = {mascot_view(view, now=t * 0.05).frame for t in range(200)}
    assert frames == set(model.IDLE_FRAMES)


def test_the_symbols_rotate():
    texts = {mascot_view(View(Phase.INSTRUMENTAL), now=t * model.SYMBOL_SECONDS).text for t in range(4)}
    assert len(texts) > 1


def test_nothing_playing_hides_it():
    assert mascot_view(View(Phase.HIDDEN), now=1.0).visible is False


def test_no_album_color_is_a_white_comic_bubble():
    assert bubble_colors(None) == (DEFAULT_BUBBLE, DARK_TEXT)


@pytest.mark.parametrize(
    "tint",
    [(255, 255, 255), (0, 0, 0), (128, 128, 128), (119, 119, 119), (255, 0, 0), (0, 128, 255), (230, 200, 20), (30, 90, 40)],
)
def test_the_text_never_fades_into_the_album_color(tint):
    bubble, text = bubble_colors(tint)
    assert text in (DARK_TEXT, LIGHT_TEXT)
    assert contrast(bubble, text) >= MIN_CONTRAST


def test_a_color_that_already_reads_well_is_kept():
    assert bubble_colors((250, 220, 120)) == ((250, 220, 120), DARK_TEXT)
    assert bubble_colors((20, 30, 90)) == ((20, 30, 90), LIGHT_TEXT)


def test_the_default_spot_is_the_bottom_left_corner():
    assert default_position((0, 0, 1920, 1040), (372, 280)) == (24, 1040 - 280 - 24)
    assert default_position((1920, 100, 300, 200), (372, 280)) == (1944, 100)  # too tall: top
