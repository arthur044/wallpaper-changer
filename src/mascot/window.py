"""The mascot's window: the pixel knight with a comic speech bubble above it.
Fixed size (it comes from the scale), transparent around the drawing, and
clicks outside the drawing go to whatever is below (the window's mask)."""

from typing import Callable, Dict, Optional, Tuple

from PySide6.QtCore import QPoint, QRect, QRectF, Qt, QTimer
from PySide6.QtGui import QColor, QFont, QImage, QPainter, QPainterPath, QPen, QPolygon, QRegion, QTextOption
from PySide6.QtWidgets import QApplication, QWidget

from src.lyrics_widget.colors import RGB
from src.lyrics_widget.hyprland_window import MASCOT_TITLE
from src.lyrics_widget.qt_host import _wrapped_height, window_flags
from src.mascot import sprite
from src.mascot.model import DEFAULT_BUBBLE, DARK_TEXT, OUTLINE, MascotView, default_position
from src.mascot.sprite import Frame

_MARGIN = 6  # around everything, so the bubble's outline isn't cut
_BUBBLE_WIDTH = 360
_BUBBLE_PADDING = 12
_BUBBLE_RADIUS = 16
_BUBBLE_MAX_HEIGHT = 150  # room for a long line; the font shrinks to fit
_TAIL = 16  # from the bubble's bottom down toward the knight's head
_OUTLINE_WIDTH = 2.5
_MAX_FONT_PX = 17
_MIN_FONT_PX = 10
_SAVE_AFTER_MOVE_MS = 600
_INTERACTION_MS = 1000


def frame_image(frame: Frame) -> QImage:
    """The frame at 1 px per pixel; scaled when painted, without smoothing."""
    image = QImage(sprite.WIDTH, sprite.HEIGHT, QImage.Format_ARGB32)
    image.fill(Qt.transparent)
    for y, row in enumerate(sprite.pixels(frame)):
        for x, color in enumerate(row):
            if color is not None:
                image.setPixelColor(x, y, QColor(*color))
    return image


def window_size(scale: int) -> Tuple[int, int]:
    width = max(_BUBBLE_WIDTH, sprite.WIDTH * scale) + 2 * _MARGIN
    height = _BUBBLE_MAX_HEIGHT + _TAIL + sprite.HEIGHT * scale + 2 * _MARGIN
    return width, height


class MascotWindow(QWidget):
    def __init__(
        self,
        scale: int,
        on_user_moved: Callable[[], None] = lambda: None,
        before_show: Optional[Callable[[], None]] = None,
    ) -> None:
        super().__init__(None, window_flags(locked=False, on_top=True))
        self._before_show = before_show
        # Hyprland's rule finds it by title; harmless elsewhere.
        self.setWindowTitle(MASCOT_TITLE)
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.setAttribute(Qt.WA_ShowWithoutActivating)
        self._scale = scale
        self._on_user_moved = on_user_moved
        self._images: Dict[Frame, QImage] = {frame: frame_image(frame) for frame in Frame}
        self._view = MascotView(visible=True)
        self._bubble: RGB = DEFAULT_BUBBLE
        self._text_color: RGB = DARK_TEXT
        self._font = QFont()
        self._font.setBold(True)
        self._bubble_rect = QRectF()
        self._mask = QRegion()
        self._interacting = False
        self._save_timer = QTimer(self)
        self._save_timer.setSingleShot(True)
        self._save_timer.setInterval(_SAVE_AFTER_MOVE_MS)
        self._save_timer.timeout.connect(self._user_moved)
        self._interaction_timer = QTimer(self)
        self._interaction_timer.setSingleShot(True)
        self._interaction_timer.setInterval(_INTERACTION_MS)
        self._interaction_timer.timeout.connect(self._interaction_over)
        self.setFixedSize(*window_size(scale))
        self._relayout()

    # --- state ----------------------------------------------------------------

    @property
    def view(self) -> MascotView:
        return self._view

    @property
    def colors(self) -> Tuple[RGB, RGB]:
        return self._bubble, self._text_color

    @property
    def font_px(self) -> int:
        return self._font.pixelSize()

    def sprite_rect(self) -> QRect:
        width, height = sprite.WIDTH * self._scale, sprite.HEIGHT * self._scale
        return QRect(_MARGIN, self.height() - _MARGIN - height, width, height)

    def bubble_rect(self) -> QRectF:
        return QRectF(self._bubble_rect)

    def set_state(self, view: MascotView, colors: Tuple[RGB, RGB]) -> None:
        if view == self._view and colors == (self._bubble, self._text_color):
            return
        text_changed = view.text != self._view.text
        self._view = view
        self._bubble, self._text_color = colors
        if text_changed:
            self._relayout()
        self.update()

    def apply_layer(self, locked: bool) -> None:
        was_visible = self.isVisible()
        # Always on top: on Hyprland a floating window is above the tiled ones
        # anyway; on Windows the "behind" layer comes later.
        self.setWindowFlags(window_flags(locked, on_top=True))
        if was_visible:
            self.show()

    def setVisible(self, visible: bool) -> None:  # noqa: N802 - Qt override
        if visible and not self.isVisible() and self._before_show is not None:
            self._before_show()
        super().setVisible(visible)

    def move_to_default_position(self) -> None:
        screen = QApplication.primaryScreen()
        if screen is None:
            return
        area = screen.availableGeometry()
        self.move(*default_position((area.x(), area.y(), area.width(), area.height()), (self.width(), self.height())))

    # --- layout ---------------------------------------------------------------

    def _relayout(self) -> None:
        """The bubble grows up from just above the knight to fit the whole
        line, shrinking the font only when the line wouldn't fit otherwise."""
        text = self._view.text
        if not text:
            self._bubble_rect = QRectF()
            self._update_mask()
            return
        inner_width = _BUBBLE_WIDTH - 2 * _BUBBLE_PADDING
        inner_max = _BUBBLE_MAX_HEIGHT - 2 * _BUBBLE_PADDING
        px = _MAX_FONT_PX
        while True:
            self._font.setPixelSize(px)
            height = _wrapped_height(text, self._font, inner_width)
            if height <= inner_max or px <= _MIN_FONT_PX:
                break
            px -= 1
        bubble_height = min(_BUBBLE_MAX_HEIGHT, height + 2 * _BUBBLE_PADDING)
        bottom = self.sprite_rect().top() - _TAIL
        self._bubble_rect = QRectF(_MARGIN, bottom - bubble_height, _BUBBLE_WIDTH, bubble_height)
        self._update_mask()

    def _tail(self) -> QPolygon:
        """From the bubble's bottom edge down to the knight's head."""
        head = self.sprite_rect()
        base_x = int(head.left() + head.width() * 0.55)
        bottom = int(self._bubble_rect.bottom()) - 1
        tip = QPoint(int(head.left() + head.width() * 0.45), head.top() + 2)
        return QPolygon([QPoint(base_x - 10, bottom), QPoint(base_x + 10, bottom), tip])

    def _update_mask(self) -> None:
        # Clicks pass through everything but the knight and the bubble.
        region = QRegion(self.sprite_rect())
        if not self._bubble_rect.isEmpty():
            region = region.united(QRegion(self._bubble_rect.toAlignedRect().adjusted(-3, -3, 3, 3)))
            region = region.united(QRegion(self._tail().boundingRect().adjusted(-3, -3, 3, 3)))
        self._mask = region
        self._apply_mask()

    def _apply_mask(self) -> None:
        # On the window, not the widget: QWidget.setMask would also clip the
        # painting, and on Wayland what was drawn outside a smaller mask (the
        # previous, longer line) stayed on screen under the new one. The
        # window's mask is only where input goes.
        handle = self.windowHandle()
        if handle is not None:
            handle.setMask(self._mask)

    def input_region(self) -> QRegion:
        return QRegion(self._mask)

    def showEvent(self, event) -> None:  # noqa: N802 - Qt override
        super().showEvent(event)
        self._apply_mask()  # a flag change makes a new native window

    # --- moving (unlocked only: locked, no input reaches here) ------------------

    def mousePressEvent(self, event) -> None:  # noqa: N802 - Qt override
        if event.button() != Qt.LeftButton or self.windowHandle() is None:
            return
        self._interacting = True
        self._interaction_timer.start()
        self.windowHandle().startSystemMove()

    def moveEvent(self, event) -> None:  # noqa: N802 - Qt override
        if self._interacting:
            self._save_timer.start()
            self._interaction_timer.start()
        super().moveEvent(event)

    def _interaction_over(self) -> None:
        if not self._save_timer.isActive():
            self._interacting = False

    def _user_moved(self) -> None:
        self._interacting = False
        self._on_user_moved()

    def cancel_user_move(self) -> None:
        self._save_timer.stop()
        self._interaction_timer.stop()
        self._interacting = False

    # --- painting -------------------------------------------------------------

    def paintEvent(self, event) -> None:  # noqa: N802 - Qt override
        painter = QPainter(self)
        if self._view.text and not self._bubble_rect.isEmpty():
            self._paint_bubble(painter)
        # Pixel art: every sprite pixel becomes a crisp square.
        painter.setRenderHint(QPainter.SmoothPixmapTransform, False)
        painter.setRenderHint(QPainter.Antialiasing, False)
        painter.drawImage(self.sprite_rect(), self._images[self._view.frame])

    def _paint_bubble(self, painter: QPainter) -> None:
        painter.save()
        painter.setRenderHint(QPainter.Antialiasing)
        painter.setRenderHint(QPainter.TextAntialiasing)
        shape = QPainterPath()
        shape.addRoundedRect(self._bubble_rect, _BUBBLE_RADIUS, _BUBBLE_RADIUS)
        tail = QPainterPath()
        tail.addPolygon(self._tail())
        tail.closeSubpath()
        shape = shape.united(tail)
        painter.setPen(QPen(QColor(*OUTLINE), _OUTLINE_WIDTH))
        painter.setBrush(QColor(*self._bubble))
        painter.drawPath(shape)
        painter.setPen(QColor(*self._text_color))
        painter.setFont(self._font)
        option = QTextOption(Qt.AlignCenter)
        option.setWrapMode(QTextOption.WrapAtWordBoundaryOrAnywhere)
        inner = self._bubble_rect.adjusted(_BUBBLE_PADDING, _BUBBLE_PADDING, -_BUBBLE_PADDING, -_BUBBLE_PADDING)
        painter.drawText(inner, self._view.text, option)
        painter.restore()
