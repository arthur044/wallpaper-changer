import os

os.environ["QT_QPA_PLATFORM"] = "offscreen"

import pytest  # noqa: E402
from PySide6.QtCore import Qt  # noqa: E402
from PySide6.QtGui import QColor, QImage  # noqa: E402
from PySide6.QtWidgets import QApplication  # noqa: E402

from src.mascot import sprite  # noqa: E402
from src.mascot.model import DARK_TEXT, DEFAULT_BUBBLE, MascotView  # noqa: E402
from src.mascot.sprite import Frame  # noqa: E402
from src.mascot.window import MascotWindow, frame_image, window_size  # noqa: E402


@pytest.fixture(scope="module")
def app():
    return QApplication.instance() or QApplication([])


def _render(window) -> QImage:
    image = QImage(window.size(), QImage.Format_ARGB32)
    image.fill(Qt.transparent)
    window.render(image)
    return image


def test_the_sprite_is_scaled_without_smoothing(app):
    window = MascotWindow(scale=4)
    window.set_state(MascotView(visible=True, frame=Frame.IDLE), (DEFAULT_BUBBLE, DARK_TEXT))
    image = _render(window)
    area = window.sprite_rect()
    palette = {QColor(*c).rgba() for c in sprite.PALETTE.values() if c is not None}

    seen = set()
    for y in range(area.top(), area.bottom() + 1):
        for x in range(area.left(), area.right() + 1):
            pixel = image.pixel(x, y)
            if QColor.fromRgba(pixel).alpha() == 255:
                seen.add(pixel)
    assert seen and seen <= palette, "no blended colors between the sprite's pixels"


def test_the_frame_image_matches_the_grid(app):
    image = frame_image(Frame.IDLE)
    assert (image.width(), image.height()) == (sprite.WIDTH, sprite.HEIGHT)
    assert image.pixelColor(0, 0).alpha() == 0


def test_the_size_follows_the_scale(app):
    assert MascotWindow(scale=2).size().toTuple() == window_size(2)
    assert window_size(8)[1] > window_size(2)[1]


def test_the_bubble_fits_a_long_line_and_sits_above_the_knight(app):
    window = MascotWindow(scale=4)
    short = "just a few made-up words"
    long = " ".join(["an invented line that keeps going"] * 6)

    window.set_state(MascotView(visible=True, text=short, singing=True), (DEFAULT_BUBBLE, DARK_TEXT))
    short_rect, short_px = window.bubble_rect(), window.font_px
    window.set_state(MascotView(visible=True, text=long, singing=True), (DEFAULT_BUBBLE, DARK_TEXT))
    long_rect = window.bubble_rect()

    assert long_rect.height() > short_rect.height()
    assert long_rect.top() >= 0 and long_rect.bottom() < window.sprite_rect().top()
    assert window.font_px <= short_px


def test_no_text_no_bubble_and_clicks_pass_beside_the_knight(app):
    window = MascotWindow(scale=4)
    window.set_state(MascotView(visible=True, text=None), (DEFAULT_BUBBLE, DARK_TEXT))
    assert window.bubble_rect().isEmpty()
    assert not window.input_region().contains(window.rect().topRight())
    assert window.input_region().contains(window.sprite_rect().center())
    assert window.mask().isEmpty(), "the painting is never clipped: nothing old stays drawn"


def test_locking_lets_clicks_through_and_it_stays_on_top(app):
    window = MascotWindow(scale=4)
    window.apply_layer(locked=True)
    assert window.windowFlags() & Qt.WindowTransparentForInput
    assert window.windowFlags() & Qt.WindowStaysOnTopHint
    window.apply_layer(locked=False)
    assert not window.windowFlags() & Qt.WindowTransparentForInput
