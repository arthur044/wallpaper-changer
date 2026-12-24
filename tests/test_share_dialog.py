import os

os.environ["QT_QPA_PLATFORM"] = "offscreen"

import pytest
from PIL import Image
from PySide6.QtGui import QGuiApplication
from PySide6.QtWidgets import QApplication

from src.config.settings import Settings
from src.share import dialog as dialog_module
from src.share.dialog import ShareDialog


@pytest.fixture(scope="module")
def app():
    return QApplication.instance() or QApplication([])


class _Service:
    """Hands out a card per (format, style), or None when nothing is on screen."""

    def __init__(self, on_screen=True, fail=False):
        self.on_screen = on_screen
        self.fail = fail
        self.calls = []

    def can_share(self):
        return self.on_screen

    def shown_track(self):
        return getattr(self, "track", "a1|t1") if self.on_screen else None

    def render(self, share_format, share_style):
        self.calls.append((share_format, share_style))
        if self.fail:
            raise RuntimeError("boom")
        if not self.on_screen:
            return None
        size = (1080, 1920) if share_format == "story" else (1080, 1080)
        return Image.new("RGB", size, (200, 30, 30) if share_style == "wallpaper" else (30, 30, 200))


def _dialog(app, tmp_path, service=None, use_wl_copy=lambda: False, **fields):
    settings = Settings(**fields)
    saved = []
    service = service or _Service()
    dialog = ShareDialog(
        settings,
        saved.append,
        service,
        run=lambda work: work(),  # synchronous: results land before the call returns
        pictures=lambda: tmp_path / "Pictures",
        use_wl_copy=use_wl_copy,
    )
    return dialog, settings, saved, service


def test_it_shows_the_saved_choices(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path, share_format="square", share_style="custom", share_art_frame="double")

    assert dialog._formats["square"].isChecked()
    assert dialog._styles["custom"].isChecked()
    assert dialog._frames["double"].isChecked()
    assert dialog._custom.isEnabled()


def test_custom_controls_are_off_in_the_wallpaper_style(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path)

    assert not dialog._custom.isEnabled()


def test_buttons_are_disabled_without_a_track(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path, service=_Service(on_screen=False))

    dialog.render_now()

    assert not dialog._save_button.isEnabled()
    assert not dialog._copy_button.isEnabled()
    assert dialog._status.text() == dialog_module._NOTHING_TO_SHARE


def test_a_drawn_card_enables_the_buttons_and_fills_the_preview(app, tmp_path):
    dialog, _, _, service = _dialog(app, tmp_path)

    dialog.render_now()

    assert service.calls == [("story", "wallpaper")]
    assert dialog._save_button.isEnabled() and dialog._copy_button.isEnabled()
    pixmap = dialog._preview.pixmap()
    assert not pixmap.isNull()
    assert pixmap.height() == dialog_module._PREVIEW_BOX.height()


def test_a_failed_card_says_so_and_keeps_the_buttons_off(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path, service=_Service(fail=True))

    dialog.render_now()

    assert "Could not draw" in dialog._status.text()
    assert not dialog._save_button.isEnabled()


def test_picking_a_format_saves_it_and_draws_it(app, tmp_path):
    dialog, settings, saved, service = _dialog(app, tmp_path)

    dialog._formats["square"].click()
    dialog._render_timer.timeout.emit()

    assert settings.share_format == "square"
    assert saved and saved[-1] is settings
    assert service.calls[-1] == ("square", "wallpaper")


def test_picking_custom_enables_its_controls(app, tmp_path):
    dialog, settings, _, service = _dialog(app, tmp_path)

    dialog._styles["custom"].click()
    dialog._render_timer.timeout.emit()

    assert settings.share_style == "custom"
    assert dialog._custom.isEnabled()
    assert service.calls[-1] == ("story", "custom")


def test_custom_controls_write_the_share_keys_only(app, tmp_path):
    dialog, settings, _, _ = _dialog(app, tmp_path, share_style="custom")

    dialog._backgrounds["mesh"].click()
    dialog._frames["single"].click()
    dialog._glow.click()
    dialog._glass.click()
    dialog._corners.setValue(60)
    dialog._blur.activated.emit(4)

    assert settings.share_background_style == "mesh"
    assert settings.share_art_frame == "single"
    assert settings.share_art_glow is False
    assert settings.share_text_card == "glass"
    assert settings.share_corner_radius == 60
    assert settings.share_blur_strength == 100
    # The wallpaper's own look is untouched.
    assert (settings.background_style, settings.art_frame, settings.text_card) == ("solid", "none", "none")


def test_a_stale_card_is_dropped(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path)
    dialog.render_now()
    old = dialog._generation

    dialog._generation += 1  # a newer choice is being drawn
    dialog._on_rendered(old, Image.new("RGB", (10, 10)), "")

    assert dialog._card is None or dialog._card.size != (10, 10)


def test_save_writes_a_png_in_pictures(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path)
    dialog.render_now()

    dialog.save_to_pictures()

    files = list((tmp_path / "Pictures").glob("capa-*.png"))
    assert len(files) == 1
    assert Image.open(files[0]).size == (1080, 1920)
    assert str(files[0]) in dialog._status.text()
    assert dialog._save_button.isEnabled()


def test_save_reports_a_failure(app, tmp_path):
    blocker = tmp_path / "Pictures"
    blocker.write_text("a file where the folder should be")
    dialog, *_ = _dialog(app, tmp_path)
    dialog.render_now()

    dialog.save_to_pictures()

    assert "Could not save" in dialog._status.text()


def test_copy_puts_the_card_on_the_qt_clipboard(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path)
    dialog.render_now()

    dialog.copy()

    copied = QGuiApplication.clipboard().image()
    assert (copied.width(), copied.height()) == (1080, 1920)
    assert "Copied" in dialog._status.text()


def test_copy_goes_through_wl_copy_when_qt_cant(app, tmp_path, monkeypatch):
    sent = []
    monkeypatch.setattr(dialog_module, "copy_with_wl_copy", lambda image: sent.append(image.size) or True)
    dialog, *_ = _dialog(app, tmp_path, use_wl_copy=lambda: True)
    dialog.render_now()

    dialog.copy()

    assert sent == [(1080, 1920)]
    assert "Copied" in dialog._status.text()


def test_nothing_happens_without_a_card(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path, service=_Service(on_screen=False))
    dialog.render_now()

    dialog.save_to_pictures()
    dialog.copy()

    assert not (tmp_path / "Pictures").exists()


def test_the_share_default_blur_is_a_preset(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path)

    assert dialog._blur.currentText() == "Blur: Default"
    assert dialog._blur.currentData() == Settings().share_blur_strength


def test_a_choice_overtaken_while_waiting_is_never_drawn(app, tmp_path):
    queued = []
    settings = Settings()
    service = _Service()
    dialog = ShareDialog(settings, lambda s: None, service, run=queued.append, use_wl_copy=lambda: False)

    dialog.render_now()
    dialog.render_now()  # the first one is still waiting for the art lock
    for work in queued:
        work()

    assert len(service.calls) == 1


def test_the_preview_follows_a_new_track(app, tmp_path):
    dialog, _, _, service = _dialog(app, tmp_path)
    dialog.render_now()

    dialog._follow_the_track()
    assert len(service.calls) == 1, "same track: nothing to redraw"

    service.track = "a2|t9"
    dialog._follow_the_track()
    assert len(service.calls) == 2


def test_the_preview_leaves_nothing_to_share_when_a_track_shows_up(app, tmp_path):
    service = _Service(on_screen=False)
    dialog, *_ = _dialog(app, tmp_path, service=service)
    dialog.render_now()
    assert not dialog._save_button.isEnabled()

    service.on_screen = True
    dialog._follow_the_track()

    assert dialog._save_button.isEnabled()


def test_only_one_custom_blur_entry_is_kept(app, tmp_path):
    dialog, *_ = _dialog(app, tmp_path, share_blur_strength=33)
    dialog._show_blur(77)

    labels = [dialog._blur.itemText(i) for i in range(dialog._blur.count())]
    assert [label for label in labels if "Custom" in label] == ["Blur: Custom (77)"]


def test_a_result_after_the_dialog_is_gone_is_dropped(app, tmp_path):
    class _Gone:
        def emit(self, *args):
            raise RuntimeError("Internal C++ object already deleted.")

    ShareDialog._emit(_Gone(), 1, None, "")  # no exception
