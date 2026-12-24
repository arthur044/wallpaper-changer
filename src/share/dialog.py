import logging
import threading
from pathlib import Path
from typing import Callable, Optional

from PIL import Image
from PySide6.QtCore import QObject, QSize, Qt, QTimer, Signal
from PySide6.QtGui import QGuiApplication, QImage, QPixmap
from PySide6.QtWidgets import (
    QButtonGroup,
    QCheckBox,
    QComboBox,
    QGroupBox,
    QHBoxLayout,
    QLabel,
    QPushButton,
    QRadioButton,
    QSpinBox,
    QVBoxLayout,
    QWidget,
)

from src.config.settings import (
    ART_FRAMES,
    BACKGROUND_STYLES,
    SHARE_CORNER_RADIUS_RANGE,
    SHARE_FORMATS,
    SHARE_STYLES,
    Settings,
)
from src.share.output import copy_with_wl_copy, pictures_dir, save_card, wl_copy_available
from src.share.service import ShareService

logger = logging.getLogger(__name__)

_FORMATS = (("story", "Story (9:16)"), ("square", "Square (1:1)"))
_STYLES = (("wallpaper", "Like the wallpaper"), ("custom", "Custom"))
_BACKGROUNDS = (("solid", "Solid color"), ("mesh", "Mesh gradient"), ("blur", "Blurred art"))
_FRAMES = (("none", "No frame"), ("single", "Single glass frame"), ("double", "Double glass frame"))
assert tuple(v for v, _ in _FORMATS) == SHARE_FORMATS and tuple(v for v, _ in _STYLES) == SHARE_STYLES
assert tuple(v for v, _ in _BACKGROUNDS) == BACKGROUND_STYLES and tuple(v for v, _ in _FRAMES) == ART_FRAMES

# The wallpaper's presets around the share's own default (share_blur_strength).
_BLUR_LEVELS = (("Soft", 10), ("Medium", 26), ("Default", 40), ("Strong", 50), ("Maximum", 100))
_BLUR_PRESETS = tuple(value for _name, value in _BLUR_LEVELS)
_PREVIEW_BOX = QSize(300, 534)  # a 9:16 story fills it; a square fits its width
# Clicks on the spin box or quick changes in a row draw once, after they stop.
_RENDER_DELAY_MS = 150
_NOTHING_TO_SHARE = "Nothing on the wallpaper to share yet."
# While open, the preview follows the track on the wallpaper, checked this often.
_TRACK_CHECK_MS = 1000

Runner = Callable[[Callable[[], None]], None]


def _in_background(work: Callable[[], None]) -> None:
    threading.Thread(target=work, daemon=True, name="share").start()


def to_qimage(image: Image.Image) -> QImage:
    rgb = image.convert("RGB")
    data = rgb.tobytes()
    # copy(): the QImage must own its pixels, not borrow the bytes about to go.
    return QImage(data, rgb.width, rgb.height, rgb.width * 3, QImage.Format_RGB888).copy()


class _Bridge(QObject):
    """Results from the worker thread, delivered on the Qt thread."""

    rendered = Signal(int, object, str)
    saved = Signal(object, str)
    copied = Signal(bool)


class ShareDialog(QWidget):
    """"Share cover": a preview of the card for the track on the wallpaper,
    the format and style to draw it in, and where it goes (Pictures or the
    clipboard). Qt thread only; drawing and saving run on [run] (a worker
    thread). The choices are the share_* settings, saved as they change."""

    def __init__(
        self,
        settings: Settings,
        save: Callable[[Settings], None],
        service: ShareService,
        run: Runner = _in_background,
        pictures: Callable[[], Path] = pictures_dir,
        use_wl_copy: Optional[Callable[[], bool]] = None,
    ) -> None:
        super().__init__()
        self._settings = settings
        self._save = save
        self._service = service
        self._run = run
        self._pictures = pictures
        self._use_wl_copy = use_wl_copy if use_wl_copy is not None else self._qt_lacks_the_clipboard
        self._card: Optional[Image.Image] = None
        self._generation = 0
        self._busy = False
        self._bridge = _Bridge()
        self._bridge.rendered.connect(self._on_rendered)
        self._bridge.saved.connect(self._on_saved)
        self._bridge.copied.connect(self._on_copied)
        self._render_timer = QTimer(self)
        self._render_timer.setSingleShot(True)
        self._render_timer.setInterval(_RENDER_DELAY_MS)
        self._render_timer.timeout.connect(self.render_now)
        self._shown_track: Optional[str] = None
        self._track_timer = QTimer(self)
        self._track_timer.setInterval(_TRACK_CHECK_MS)
        self._track_timer.timeout.connect(self._follow_the_track)

        self.setWindowTitle("Share cover")
        layout = QHBoxLayout(self)
        self._preview = QLabel()
        self._preview.setFixedSize(_PREVIEW_BOX)
        self._preview.setAlignment(Qt.AlignCenter)
        self._preview.setWordWrap(True)
        layout.addWidget(self._preview)
        layout.addLayout(self._build_controls())
        self._show_choices()

    # --- building -------------------------------------------------------------

    def _build_controls(self) -> QVBoxLayout:
        column = QVBoxLayout()
        format_box = QGroupBox("Format")
        self._formats = self._radio_group(format_box, QVBoxLayout(format_box), _FORMATS, self._set_format)
        column.addWidget(format_box)

        style_box = QGroupBox("Style")
        self._styles = self._radio_group(style_box, QVBoxLayout(style_box), _STYLES, self._set_style)
        column.addWidget(style_box)

        self._custom = QGroupBox("Custom style")
        custom = QVBoxLayout(self._custom)
        self._backgrounds = self._radio_group(self._custom, custom, _BACKGROUNDS, self._setter("share_background_style"))
        self._blur = QComboBox()
        for name, value in _BLUR_LEVELS:
            self._blur.addItem(f"Blur: {name}", value)
        self._blur.activated.connect(lambda index: self._change("share_blur_strength", self._blur.itemData(index)))
        custom.addWidget(self._blur)
        self._glow = QCheckBox("Art glow")
        self._glow.clicked.connect(lambda checked: self._change("share_art_glow", bool(checked)))
        custom.addWidget(self._glow)
        self._frames = self._radio_group(self._custom, custom, _FRAMES, self._setter("share_art_frame"))
        self._glass = QCheckBox("Glass card behind the text")
        self._glass.clicked.connect(lambda checked: self._change("share_text_card", "glass" if checked else "none"))
        custom.addWidget(self._glass)
        corners = QHBoxLayout()
        corners.addWidget(QLabel("Corner radius"))
        self._corners = QSpinBox()
        self._corners.setRange(*SHARE_CORNER_RADIUS_RANGE)
        self._corners.setSuffix(" px")
        self._corners.valueChanged.connect(lambda value: self._change("share_corner_radius", int(value)))
        corners.addWidget(self._corners)
        custom.addLayout(corners)
        column.addWidget(self._custom)

        self._status = QLabel()
        self._status.setWordWrap(True)
        column.addWidget(self._status)
        buttons = QHBoxLayout()
        self._save_button = QPushButton("Save to Pictures")
        self._save_button.clicked.connect(lambda _checked=False: self.save_to_pictures())
        buttons.addWidget(self._save_button)
        self._copy_button = QPushButton("Copy")
        self._copy_button.clicked.connect(lambda _checked=False: self.copy())
        buttons.addWidget(self._copy_button)
        column.addLayout(buttons)
        column.addStretch(1)
        return column

    @staticmethod
    def _radio_group(parent, layout, choices, on_pick) -> dict:
        group = QButtonGroup(parent)
        buttons = {}
        for value, label in choices:
            button = QRadioButton(label)
            group.addButton(button)
            layout.addWidget(button)
            # clicked, not toggled: showing the settings must not read as a pick.
            button.clicked.connect(lambda _checked=False, v=value: on_pick(v))
            buttons[value] = button
        return buttons

    # --- choices --------------------------------------------------------------

    def _setter(self, key: str) -> Callable[[str], None]:
        return lambda value: self._change(key, value)

    def _set_format(self, value: str) -> None:
        self._change("share_format", value)

    def _set_style(self, value: str) -> None:
        self._change("share_style", value)
        self._custom.setEnabled(value == "custom")

    def _change(self, key: str, value) -> None:
        if getattr(self._settings, key) == value:
            return
        setattr(self._settings, key, value)
        self._save(self._settings)
        self._render_timer.start()

    def _show_choices(self) -> None:
        """The controls set to the current share_* settings, without drawing."""
        s = self._settings
        widgets = (self._corners, self._blur)
        for widget in widgets:
            widget.blockSignals(True)
        try:
            self._formats[s.share_format].setChecked(True)
            self._styles[s.share_style].setChecked(True)
            self._backgrounds[s.share_background_style].setChecked(True)
            self._frames[s.share_art_frame].setChecked(True)
            self._glow.setChecked(s.share_art_glow)
            self._glass.setChecked(s.share_text_card == "glass")
            self._corners.setValue(s.share_corner_radius)
            self._show_blur(s.share_blur_strength)
        finally:
            for widget in widgets:
                widget.blockSignals(False)
        self._custom.setEnabled(s.share_style == "custom")

    def _show_blur(self, strength: int) -> None:
        index = self._blur.findData(strength)
        if index < 0:  # a value typed into config.json: keep it selectable
            if self._blur.itemData(self._blur.count() - 1) not in _BLUR_PRESETS:
                self._blur.removeItem(self._blur.count() - 1)
            self._blur.addItem(f"Blur: Custom ({strength})", strength)
            index = self._blur.count() - 1
        self._blur.setCurrentIndex(index)

    # --- drawing --------------------------------------------------------------

    def showEvent(self, event) -> None:  # noqa: N802 - Qt override
        # The track may have changed since the dialog was last open.
        self._show_choices()
        self.render_now()
        self._track_timer.start()
        super().showEvent(event)

    def hideEvent(self, event) -> None:  # noqa: N802 - Qt override
        self._track_timer.stop()
        super().hideEvent(event)

    def _follow_the_track(self) -> None:
        """A new track on the wallpaper (or the first one) draws a new card, so
        Save never writes the one before."""
        if self._service.shown_track() != self._shown_track:
            self.render_now()

    def render_now(self) -> None:
        self._render_timer.stop()
        self._generation += 1
        generation = self._generation
        share_format, share_style = self._settings.share_format, self._settings.share_style
        self._shown_track = self._service.shown_track()
        self._card = None
        self._set_status("Drawing...")
        self._update_buttons()

        def work() -> None:
            if generation != self._generation:
                return  # waited for the art lock while a newer choice came in
            try:
                card = self._service.render(share_format, share_style)
            except Exception as exc:  # noqa: BLE001 - a failed card must not take the app down
                logger.exception("Share card failed: %s", exc)
                self._emit(self._bridge.rendered, generation, None, f"Could not draw the card: {exc}")
                return
            self._emit(self._bridge.rendered, generation, card, "" if card is not None else _NOTHING_TO_SHARE)

        self._run(work)

    def _on_rendered(self, generation: int, card, message: str) -> None:
        if generation != self._generation:
            return  # a newer choice is already being drawn
        self._card = card
        if card is None:
            self._preview.clear()
            self._preview.setText(message)
        else:
            pixmap = QPixmap.fromImage(to_qimage(card))
            self._preview.setPixmap(pixmap.scaled(_PREVIEW_BOX, Qt.KeepAspectRatio, Qt.SmoothTransformation))
        self._set_status(message)
        self._update_buttons()

    # --- output ---------------------------------------------------------------

    def save_to_pictures(self) -> None:
        card = self._card
        if card is None or self._busy:
            return
        self._busy = True
        self._update_buttons()
        self._set_status("Saving...")

        def work() -> None:
            try:
                path = save_card(card, self._pictures())
            except OSError as exc:
                logger.warning("Could not save the share card: %s", exc)
                self._emit(self._bridge.saved, None, str(exc))
                return
            self._emit(self._bridge.saved, path, "")

        self._run(work)

    def _on_saved(self, path, error: str) -> None:
        self._busy = False
        self._update_buttons()
        self._set_status(f"Saved to {path}" if path is not None else f"Could not save: {error}")

    def copy(self) -> None:
        card = self._card
        if card is None or self._busy:
            return
        if not self._use_wl_copy():
            QGuiApplication.clipboard().setImage(to_qimage(card))
            self._on_copied(True)
            return
        self._busy = True
        self._update_buttons()
        self._run(lambda: self._emit(self._bridge.copied, copy_with_wl_copy(card)))

    def _on_copied(self, ok: bool) -> None:
        self._busy = False
        self._update_buttons()
        self._set_status("Copied to the clipboard." if ok else "Could not copy the card.")

    @staticmethod
    def _qt_lacks_the_clipboard() -> bool:
        """Qt on XWayland (or offscreen) can't hand an image to Wayland apps:
        wl-copy does, when there is one."""
        return QGuiApplication.platformName() != "wayland" and wl_copy_available()

    @staticmethod
    def _emit(signal, *args) -> None:
        """From the worker: the app may be quitting, its bridge already gone."""
        try:
            signal.emit(*args)
        except RuntimeError:
            logger.debug("Share result dropped: the dialog is gone")

    # --- state ----------------------------------------------------------------

    def _update_buttons(self) -> None:
        ready = self._card is not None and not self._busy
        self._save_button.setEnabled(ready)
        self._copy_button.setEnabled(ready)

    def _set_status(self, text: str) -> None:
        self._status.setText(text)
