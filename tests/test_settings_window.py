import os

os.environ["QT_QPA_PLATFORM"] = "offscreen"

import pytest
from PySide6.QtWidgets import QApplication, QLabel, QPushButton

from src.config.settings import Settings
from src.os_integration import lockscreen
from src.settings_window.commands import AppCommands
from src.settings_window.style_actions import StyleActions
from src.settings_window.window import SettingsWindow


@pytest.fixture(scope="module")
def app():
    return QApplication.instance() or QApplication([])


class _Lyrics:
    def __init__(self):
        self.visible = self.locked = self.on_top = False
        self.resets = 0

    def toggle_widget(self):
        self.visible = not self.visible

    def is_widget_visible(self):
        return self.visible

    def toggle_locked(self):
        self.locked = not self.locked

    def is_locked(self):
        return self.locked

    def toggle_on_top(self):
        self.on_top = not self.on_top

    def is_on_top(self):
        return self.on_top

    def reset_position(self):
        self.resets += 1


class _App:
    """Records what the window asks of the app; the state it reports is set by the test."""

    def __init__(self):
        self.calls = []
        self.paused = False
        self.lock_busy = False
        self.has_updater = True
        self.label = "Check for updates"
        self.updating = False
        self.reauth = False

    def commands(self):
        def record(name):
            return lambda: self.calls.append(name)

        return AppCommands(
            version="abc123",
            is_paused=lambda: self.paused,
            toggle_pause=record("pause"),
            force_sync=record("sync"),
            lock_sync_busy=lambda: self.lock_busy,
            toggle_lock_sync=record("lock"),
            has_updater=lambda: self.has_updater,
            update_label=lambda: self.label,
            update_click=record("update"),
            updating=lambda: self.updating,
            needs_reauthentication=lambda: self.reauth,
            reauthenticate=record("reauth"),
            setup=record("setup"),
            restart=record("restart"),
            exit=record("exit"),
        )


def _window(app, **fields):
    settings = Settings(**fields)
    saved, redraws = [], []
    style = StyleActions(settings, saved.append, lambda: redraws.append(1))
    lyrics, fake_app = _Lyrics(), _App()
    window = SettingsWindow(settings, style, lyrics, fake_app.commands())
    return window, settings, saved, redraws, lyrics, fake_app


def _button(window, text):
    return next(b for b in window.findChildren(QPushButton) if b.text() == text)


def test_it_shows_the_current_settings(app):
    window, *_ = _window(app, background_style="mesh", art_frame="single", art_glow=True, blur_strength=50)

    assert window._backgrounds["mesh"].isChecked()
    assert window._frames["single"].isChecked()
    assert window._glow.isChecked() and not window._glass.isChecked()
    assert window._blur.currentData() == 50


def test_picking_a_background_saves_and_redraws(app):
    window, settings, saved, redraws, *_ = _window(app)

    window._backgrounds["blur"].click()

    assert settings.background_style == "blur"
    assert saved == [settings] and redraws == [1]


def test_the_checkboxes_and_the_frame_and_blur_write_through(app):
    window, settings, saved, *_ = _window(app)

    window._glow.click()
    window._glass.click()
    window._smooth.click()
    window._frames["double"].click()
    window._blur.setCurrentIndex(3)
    window._blur.activated.emit(3)

    assert (settings.art_glow, settings.text_card, settings.smooth_transition) == (True, "glass", True)
    assert (settings.art_frame, settings.blur_strength) == ("double", 100)
    assert len(saved) == 5


def test_refresh_does_not_count_as_a_user_change(app):
    window, settings, saved, redraws, *_ = _window(app)
    settings.background_style = "mesh"
    settings.art_glow = True

    window.refresh()

    assert window._backgrounds["mesh"].isChecked() and window._glow.isChecked()
    assert saved == [] and redraws == []


def test_a_blur_value_outside_the_presets_stays_selectable(app):
    window, settings, *_ = _window(app, blur_strength=37)

    assert window._blur.currentData() == 37
    settings.blur_strength = 10
    window.refresh()
    assert window._blur.currentData() == 10


def test_the_lyrics_controls_drive_the_widget_and_show_its_state(app, windows):
    window, _s, _sv, _r, lyrics, _app = _window(app)

    for box in (window._lyrics_show, window._lyrics_locked, window._lyrics_on_top):
        box.click()
    _button(window, "Reset position").click()

    assert (lyrics.visible, lyrics.locked, lyrics.on_top, lyrics.resets) == (True, True, True, 1)
    assert all(b.isChecked() for b in (window._lyrics_show, window._lyrics_locked, window._lyrics_on_top))


@pytest.fixture
def windows(monkeypatch):
    # The lock screen toggle (schtasks, UAC) exists on Windows only.
    monkeypatch.setattr(lockscreen.sys, "platform", "win32")


def test_off_windows_the_lock_screen_box_explains_instead_of_offering_a_toggle(app, monkeypatch):
    monkeypatch.setattr(lockscreen.sys, "platform", "linux")
    monkeypatch.setattr(lockscreen, "omarchy_shows_the_wallpaper", lambda settings: True)
    window, _s, _sv, _r, _l, fake_app = _window(app)

    window.refresh()

    assert window._lock_sync is None
    assert any("already shows the wallpaper" in label.text() for label in window.findChildren(QLabel))
    assert "lock" not in fake_app.calls


def test_the_lock_screen_box_shows_what_happened_not_what_was_clicked(app, windows):
    # The UAC prompt was declined: the app did nothing, so the box goes back off.
    window, settings, _sv, _r, _l, fake_app = _window(app)

    window._lock_sync.click()

    assert fake_app.calls == ["lock"]
    assert settings.sync_lock_screen is False and not window._lock_sync.isChecked()


def test_the_lock_screen_box_is_disabled_while_the_change_is_pending(app, windows):
    window, _s, _sv, _r, _l, fake_app = _window(app)
    fake_app.lock_busy = True

    window.refresh()

    assert not window._lock_sync.isEnabled()


def test_a_lock_screen_change_finished_later_shows_up_on_the_next_refresh(app, windows):
    window, settings, _sv, _r, _l, fake_app = _window(app)
    window._lock_sync.click()  # the UAC prompt is open: nothing has changed yet

    settings.sync_lock_screen = True  # accepted, on the tray's thread
    window.refresh()

    assert window._lock_sync.isChecked()


def test_playback_buttons_and_the_pause_label(app):
    window, *_rest, fake_app = _window(app)
    assert _button(window, "Pause")

    _button(window, "Pause").click()
    _button(window, "Sync now").click()
    fake_app.paused = True
    window.refresh()

    assert fake_app.calls == ["pause", "sync"] and window._pause.text() == "Resume"


def test_the_app_buttons_run_their_commands(app):
    window, *_rest, fake_app = _window(app)

    for text in ("Check for updates", "Re-authenticate with Spotify", "Setup...", "Restart", "Exit"):
        _button(window, text).click()

    assert fake_app.calls == ["update", "reauth", "setup", "restart", "exit"]


def test_the_update_and_reauthenticate_buttons_show_only_when_they_apply(app):
    window, *_rest, fake_app = _window(app)
    window.show()
    assert window._update.isVisible() and not window._reauth.isVisible()

    fake_app.has_updater, fake_app.reauth = False, True
    window.refresh()
    assert not window._update.isVisible() and window._reauth.isVisible()

    fake_app.has_updater, fake_app.label = True, "Updating..."
    window.refresh()
    assert window._update.text() == "Updating..."
    window.hide()


def test_restart_and_exit_are_disabled_while_an_update_is_applied(app):
    window, *_rest, fake_app = _window(app)
    assert window._restart.isEnabled() and window._exit.isEnabled()

    fake_app.updating = True
    window.refresh()

    assert not window._restart.isEnabled() and not window._exit.isEnabled()


def test_the_window_refreshes_itself_only_while_it_is_visible(app):
    window, *_ = _window(app)

    assert not window._timer.isActive()
    window.show()
    assert window._timer.isActive()
    window.hide()
    assert not window._timer.isActive()


def test_on_linux_always_on_top_is_explained_not_offered(app, monkeypatch):
    # Hyprland keeps a floating window above the tiled ones: there is no "behind".
    monkeypatch.setattr(lockscreen.sys, "platform", "linux")
    window, _s, _sv, _r, lyrics, _app = _window(app)

    window._lyrics_show.click()
    window._lyrics_locked.click()
    window.refresh()

    assert window._lyrics_on_top is None
    assert any("can't stay behind" in label.text() for label in window.findChildren(QLabel))
    assert (lyrics.visible, lyrics.locked, lyrics.on_top) == (True, True, False)


class _Mascot:
    def __init__(self):
        self.visible = self.locked = False
        self.resets = 0

    def toggle_mascot(self):
        self.visible = not self.visible

    def is_mascot_visible(self):
        return self.visible

    def toggle_mascot_locked(self):
        self.locked = not self.locked

    def is_mascot_locked(self):
        return self.locked

    def reset_mascot_position(self):
        self.resets += 1


def test_the_mascot_controls_drive_it_and_show_its_state(app):
    settings = Settings()
    style = StyleActions(settings, lambda s: None, lambda: None)
    mascot = _Mascot()
    window = SettingsWindow(settings, style, _Lyrics(), _App().commands(), mascot=mascot)

    window._mascot_show.click()
    window._mascot_locked.click()
    _button(window, "Reset mascot position").click()

    assert mascot.visible and mascot.locked and mascot.resets == 1
    mascot.visible = False  # changed elsewhere (the tray)
    window.refresh()
    assert not window._mascot_show.isChecked()


def test_without_a_mascot_there_is_no_mascot_box(app):
    window, *_ = _window(app)
    assert not any(b.text() == "Reset mascot position" for b in window.findChildren(QPushButton))


def test_a_short_window_scrolls_instead_of_squeezing_the_rows(app):
    from PySide6.QtWidgets import QScrollArea

    window, *_ = _window(app)
    window.resize(400, 200)
    window.show()
    app.processEvents()

    scroll = window.findChild(QScrollArea)
    assert scroll is not None and scroll.verticalScrollBar().maximum() > 0
    radio = window._backgrounds["solid"]
    assert radio.height() >= radio.sizeHint().height()
    window.hide()


def test_share_button_follows_can_share_and_opens_the_dialog(app):
    import dataclasses

    settings = Settings()
    style = StyleActions(settings, lambda s: None, lambda: None)
    shared, can = [], [False]
    commands = dataclasses.replace(
        _App().commands(), can_share=lambda: can[0], share_cover=lambda: shared.append(1)
    )
    window = SettingsWindow(settings, style, _Lyrics(), commands)
    button = _button(window, "Share cover...")

    assert not button.isEnabled()
    can[0] = True
    window.refresh()
    assert button.isEnabled()
    button.click()
    assert shared == [1]


class _Hyprland:
    """The Hyprland group's object, faked: set up or not, and what was done."""

    def __init__(self, integrated=False, can=True):
        from src.os_integration.hyprland_config import IntegrationStatus

        self.Status = IntegrationStatus
        self.integrated = integrated
        self.can = can
        self.calls = []

    def status(self):
        if not self.can:
            return self.Status("Omarchy: nothing to set up.", False, False)
        if self.integrated:
            return self.Status("Set up.", False, True)
        return self.Status("Not set up.", True, False)

    def describe_set_up(self):
        return "adds one line"

    @staticmethod
    def command_error(command):
        return "it can't be split into arguments" if "'" in command else None

    def details(self):
        return ["Hyprland: running", self.status().text]

    def chosen(self):
        return getattr(self, "choice", ("auto", ""))

    def choose(self, backend, command):
        if (backend, command.strip()) == self.chosen():
            return False
        self.choice = (backend, command.strip())
        return True

    def set_up(self):
        self.calls.append("set_up")
        self.integrated = True
        return "Done."

    def remove(self):
        self.calls.append("remove")
        self.integrated = False
        return "Removed."


def _hyprland_window(hyprland):
    settings = Settings()
    style = StyleActions(settings, lambda s: None, lambda: None)
    return SettingsWindow(settings, style, _Lyrics(), _App().commands(), hyprland=hyprland)


def _answer(monkeypatch, answer):
    from PySide6.QtWidgets import QMessageBox

    asked, told = [], []
    monkeypatch.setattr(QMessageBox, "question", lambda *a, **k: asked.append(a[2]) or answer)
    monkeypatch.setattr(QMessageBox, "information", lambda *a, **k: told.append(a[2]))
    monkeypatch.setattr(QMessageBox, "warning", lambda *a, **k: told.append(a[2]))
    return asked, told


def test_without_hyprland_there_is_no_hyprland_group(app):
    window, *_ = _window(app)

    assert not [b for b in window.findChildren(QPushButton) if b.text() == "Set up Hyprland..."]


def test_the_users_config_changes_only_after_an_ok(app, monkeypatch):
    from PySide6.QtWidgets import QMessageBox

    hyprland = _Hyprland()
    window = _hyprland_window(hyprland)
    asked, _ = _answer(monkeypatch, QMessageBox.Cancel)

    _button(window, "Set up Hyprland...").click()

    assert asked == ["adds one line"], "the prompt says what will change"
    assert hyprland.calls == []


def test_set_up_then_remove_from_the_group(app, monkeypatch):
    from PySide6.QtWidgets import QMessageBox

    hyprland = _Hyprland()
    window = _hyprland_window(hyprland)
    _asked, told = _answer(monkeypatch, QMessageBox.Yes)
    set_up, remove = _button(window, "Set up Hyprland..."), _button(window, "Remove integration")
    assert set_up.isEnabled() and not remove.isEnabled()

    set_up.click()
    assert hyprland.calls == ["set_up"] and told == ["Done."]
    assert remove.isEnabled() and not set_up.isEnabled()

    remove.click()
    assert hyprland.calls == ["set_up", "remove"]
    assert set_up.isEnabled()


def test_on_omarchy_both_hyprland_buttons_are_off(app):
    window = _hyprland_window(_Hyprland(can=False))

    assert not _button(window, "Set up Hyprland...").isEnabled()
    assert not _button(window, "Remove integration").isEnabled()
    assert any("Omarchy" in label.text() for label in window.findChildren(QLabel))


def test_a_failed_set_up_is_shown_not_raised(app, monkeypatch):
    from PySide6.QtWidgets import QMessageBox

    hyprland = _Hyprland()

    def broken():
        raise OSError("read-only file system")

    hyprland.set_up = broken
    window = _hyprland_window(hyprland)
    _asked, told = _answer(monkeypatch, QMessageBox.Yes)

    _button(window, "Set up Hyprland...").click()

    assert told == ["It did not finish: read-only file system"]


def test_the_backend_choice_shows_and_saving_offers_a_restart(app, monkeypatch):
    from PySide6.QtWidgets import QComboBox, QLineEdit, QMessageBox

    hyprland = _Hyprland()
    hyprland.choice = ("hyprpaper", "")
    settings = Settings()
    style = StyleActions(settings, lambda s: None, lambda: None)
    fake_app = _App()
    window = SettingsWindow(settings, style, _Lyrics(), fake_app.commands(), hyprland=hyprland)
    combo = next(c for c in window.findChildren(QComboBox) if c.findData("swaybg") >= 0)
    field = window.findChildren(QLineEdit)[0]
    assert combo.currentData() == "hyprpaper"

    asked, _ = _answer(monkeypatch, QMessageBox.Yes)
    field.setText("  swww img {path} ")
    _button(window, "Save wallpaper backend").click()

    assert hyprland.choice == ("hyprpaper", "swww img {path}")
    assert len(asked) == 1 and fake_app.calls == ["restart"]

    _button(window, "Save wallpaper backend").click()  # nothing changed: no prompt
    assert len(asked) == 1


def test_the_hyprland_status_lists_the_details(app):
    window = _hyprland_window(_Hyprland())

    assert any("Hyprland: running" in label.text() for label in window.findChildren(QLabel))


def test_off_omarchy_the_lock_screen_box_says_it_keeps_its_own_background(app, monkeypatch):
    monkeypatch.setattr(lockscreen.sys, "platform", "linux")
    monkeypatch.setattr(lockscreen, "omarchy_shows_the_wallpaper", lambda settings: False)
    window, *_ = _window(app)

    texts = [label.text() for label in window.findChildren(QLabel)]

    assert window._lock_sync is None
    assert any("keeps its own background" in text and "hyprlock.conf" in text for text in texts)
    assert not any("already shows the wallpaper" in text for text in texts)


def test_a_command_that_cant_run_is_not_saved_and_says_why(app, monkeypatch):
    from PySide6.QtWidgets import QLineEdit, QMessageBox

    hyprland = _Hyprland()
    window = _hyprland_window(hyprland)
    _asked, told = _answer(monkeypatch, QMessageBox.Yes)
    window.findChildren(QLineEdit)[0].setText("setter '{path}")

    _button(window, "Save wallpaper backend").click()

    assert told == ["Not saved: it can't be split into arguments."]
    assert hyprland.chosen() == ("auto", "")
