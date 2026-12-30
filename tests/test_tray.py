import sys

import pytest

from src.config.settings import Settings
from src.os_integration.tray import TrayApp  # first: it picks pystray's backend

import pystray  # noqa: E402,I001
from src.utils.app_state import AppState


class _MenuOnlyIcon(pystray.Icon):
    """Off Windows the app gives TrayApp a Qt icon (desktop.tray_icon_factory)
    and pystray runs its dummy backend, which has no native menu to update.
    This stands in for the Qt icon there: the menu logic under test is ours."""

    def _update_menu(self):
        pass


# pystray registers a window class named after id(icon) when an icon is built
# and unregisters it only when run() ends. These trays never run, so a freed
# tray's id can come back for a new one and Windows refuses the class with
# "Class already exists" (1410), now and then. Keeping every tray alive for the
# whole session keeps the ids unique. The app itself builds one tray per process.
# The icon is kept on its own too: a test that swaps tray._icon for a fake would
# otherwise free it, and its id with it.
_ALIVE = []
_build_tray = TrayApp.__init__


@pytest.fixture(autouse=True)
def _keep_trays_alive(monkeypatch):
    def init(self, *args, **kwargs):
        if sys.platform != "win32":
            kwargs.setdefault("icon_factory", _MenuOnlyIcon)
        _build_tray(self, *args, **kwargs)
        _ALIVE.append((self, self._icon))

    monkeypatch.setattr(TrayApp, "__init__", init)


def _tray(**callbacks):
    defaults = {
        "on_reauthenticate": lambda: None,
        "on_exit": lambda: None,
        "on_setup": lambda: None,
    }
    defaults.update(callbacks)
    return TrayApp(AppState(), Settings(), **defaults)


@pytest.mark.skipif(sys.platform != "win32", reason="shows a real pystray icon, whose Linux backends need a tray this test can't count on")
def test_pystray_setup_hook_is_not_shadowed_by_an_injected_callback():
    """Regression: storing the wizard callback as self._on_setup shadowed the
    _on_setup(self, icon) method that pystray invokes via run(setup=...),
    so the icon never became visible and its status colour never updated."""
    tray = _tray()

    # This is exactly how pystray calls the hook: setup(icon).
    tray._on_setup(tray._icon)

    assert tray._icon.visible is True


def test_second_setup_click_is_ignored_while_the_wizard_is_open():
    """Two concurrent Tk() roots on two threads is not a supported tkinter
    configuration, so a second click must not spawn a second wizard."""
    import threading

    release = threading.Event()
    started = []

    def blocking_wizard():
        started.append(1)
        release.wait(timeout=5.0)

    tray = _tray(on_setup=blocking_wizard)
    try:
        tray._setup(tray._icon, None)
        for _ in range(100):  # wait for the first wizard thread to actually start
            if started:
                break
            release.wait(timeout=0.01)

        tray._setup(tray._icon, None)  # second click, wizard still open

        assert started == [1]
    finally:
        release.set()


def test_setup_menu_item_runs_the_injected_callback_and_can_run_again_after_the_wizard_closes():
    calls = []
    tray = _tray(on_setup=lambda: calls.append(1))

    for _ in range(2):
        tray._setup(tray._icon, None)
        if tray._wizard_thread is not None:
            tray._wizard_thread.join(timeout=5.0)

    assert calls == [1, 1]


def test_restart_runs_the_callback_and_closes_the_tray(monkeypatch):
    calls = []
    tray = TrayApp(
        AppState(),
        Settings(),
        on_reauthenticate=lambda: None,
        on_exit=lambda: None,
        on_setup=lambda: None,
        on_restart=lambda: calls.append("restart"),
    )
    stopped = []
    monkeypatch.setattr(tray._icon, "stop", lambda: stopped.append(1))

    tray._restart(tray._icon, None)

    assert calls == ["restart"]
    assert stopped == [1]



@pytest.mark.parametrize(
    ("version", "title"),
    [
        ("f93217c (2026-09-29)", "Spotify Wallpaper Engine - f93217c (2026-09-29)"),
        ("", "Spotify Wallpaper Engine"),
    ],
    ids=["running_version_is_in_the_tooltip", "without_a_version_the_title_stays_plain"],
)
def test_tooltip_carries_the_running_version_only_when_there_is_one(version, title):
    tray = TrayApp(
        AppState(),
        Settings(),
        on_reauthenticate=lambda: None,
        on_exit=lambda: None,
        on_setup=lambda: None,
        version=version,
    )

    assert tray._icon.title == title


class _InlineUpdater:
    """Stands in for Updater: one update available, applied on request."""

    def __init__(self):
        from src.os_integration.updater import Action, ApplyResult, Decision

        self._decision = Decision(Action.UPDATE, target="bbbbbbb", commits=2)
        self._result = ApplyResult(self._decision, restart=True)

    def check(self):
        return self._decision

    def apply(self):
        return self._result


@pytest.mark.parametrize(
    ("task_removed", "stays_on"),
    [(False, True), (True, False)],
    ids=["stays_on_when_its_task_cannot_be_removed", "turns_off_once_its_task_is_gone"],
)
def test_lock_sync_turns_off_only_once_its_task_is_gone(monkeypatch, task_removed, stays_on):
    from src.os_integration import tray as tray_module

    monkeypatch.setattr(tray_module.lockscreen, "uninstall_task", lambda: task_removed)
    saved = []
    monkeypatch.setattr(tray_module, "save_settings", lambda s: saved.append(s))
    settings = Settings(sync_lock_screen=True)
    tray = TrayApp(AppState(), settings, on_reauthenticate=lambda: None, on_exit=lambda: None, on_setup=lambda: None)

    tray._apply_lock_sync_toggle()

    assert settings.sync_lock_screen is stays_on
    if stays_on:
        assert saved == []


def test_a_left_click_on_the_icon_opens_the_settings_window():
    opened = []
    tray = TrayApp(
        AppState(), Settings(), on_reauthenticate=lambda: None, on_exit=lambda: None, on_setup=lambda: None,
        on_open_settings=lambda: opened.append(1),
    )

    item = next(i for i in tray._build_menu().items if i.default)
    item(tray._icon)

    assert item.text == "Settings..." and opened == [1]


def _commands_tray(monkeypatch, **kwargs):
    tray = TrayApp(
        AppState(), Settings(), on_reauthenticate=lambda: None, on_exit=lambda: None, on_setup=lambda: None, **kwargs
    )
    stopped = []
    monkeypatch.setattr(tray._icon, "stop", lambda: stopped.append(1))
    return tray, stopped


def _join_background_threads():
    import threading

    for thread in threading.enumerate():
        if thread.name in ("restart", "exit"):
            thread.join(timeout=5.0)


def test_the_menu_is_only_open_pause_reauthenticate_and_exit():
    tray = _tray()

    shown = [i.text for i in tray._build_menu().items if i.visible and i.text and not i.text.startswith("-")]
    assert shown == ["Settings...", "Pause", "Exit"]


def test_reauthenticate_shows_in_the_menu_only_on_an_error():
    tray = _tray()
    item = next(i for i in tray._build_menu().items if i.text == "Re-authenticate")
    assert item.visible is False

    tray._app_state.set_error("expired")

    assert item.visible is True
    assert tray.commands().needs_reauthentication() is True


def test_commands_pause_and_sync_reach_the_app_state():
    tray = _tray()
    commands = tray.commands()

    commands.toggle_pause()
    assert commands.is_paused() is True
    commands.force_sync()

    assert tray._app_state.force_sync_event.is_set()


def test_commands_restart_runs_off_the_calling_thread_and_closes_the_tray(monkeypatch):
    import threading

    calls = []
    tray, stopped = _commands_tray(monkeypatch, on_restart=lambda: calls.append(threading.current_thread().name))

    tray.commands().restart()
    _join_background_threads()

    assert calls == ["restart"] and stopped == [1]


def test_commands_exit_stops_the_app_and_the_tray(monkeypatch):
    exits = []
    tray, stopped = _commands_tray(monkeypatch)
    tray._on_exit = lambda: exits.append(1)

    tray.commands().exit()
    _join_background_threads()

    assert exits == [1] and stopped == [1] and tray._app_state.stop_event.is_set()


def test_commands_carry_the_version_and_whether_there_is_an_updater():
    plain = _tray().commands()
    assert plain.version == "" and plain.has_updater() is False and plain.update_label() == ""

    tray = TrayApp(
        AppState(), Settings(), on_reauthenticate=lambda: None, on_exit=lambda: None, on_setup=lambda: None,
        version="f93217c (2026-09-29)", updater=_InlineUpdater(),
    )
    commands = tray.commands()
    assert commands.version == "f93217c (2026-09-29)"
    assert commands.has_updater() is True and commands.update_label() == "Check for updates"


def test_commands_update_checks_then_applies_through_restart(monkeypatch):
    calls = []
    tray, stopped = _commands_tray(monkeypatch, on_restart=lambda: calls.append("restart"), updater=_InlineUpdater())
    monkeypatch.setattr(tray._update_menu, "_spawn", lambda fn: fn())
    commands = tray.commands()

    commands.update_click()
    assert commands.update_label() == "Update to bbbbbbb (2 commits)" and calls == []
    commands.update_click()

    assert calls == ["restart"] and stopped == [1]


def test_exit_in_the_menu_is_blocked_while_an_update_is_applied(monkeypatch):
    tray, _ = _commands_tray(monkeypatch, updater=_InlineUpdater())
    pending = []
    monkeypatch.setattr(tray._update_menu, "_spawn", pending.append)
    commands = tray.commands()
    exit_item = next(i for i in tray._build_menu().items if i.text == "Exit")

    commands.update_click()
    assert commands.updating() is False and exit_item.enabled is True  # a check is harmless
    pending.pop()()  # the check finds the update

    commands.update_click()
    assert commands.updating() is True and exit_item.enabled is False


def test_a_second_lock_sync_click_is_ignored_while_the_first_is_pending(monkeypatch):
    import threading
    import time

    from src.os_integration import tray as tray_module

    release, started = threading.Event(), []

    def slow_install():
        started.append(1)
        release.wait(timeout=5.0)
        return True

    monkeypatch.setattr(tray_module.lockscreen, "ensure_task", slow_install)
    monkeypatch.setattr(tray_module, "save_settings", lambda s: None)
    tray = TrayApp(AppState(), Settings(), on_reauthenticate=lambda: None, on_exit=lambda: None, on_setup=lambda: None)
    monkeypatch.setattr(tray._icon, "update_menu", lambda: None)
    commands = tray.commands()
    try:
        commands.toggle_lock_sync()
        for _ in range(200):
            if started:
                break
            release.wait(timeout=0.01)
        assert commands.lock_sync_busy() is True

        commands.toggle_lock_sync()  # the UAC prompt is still open

        assert started == [1]
    finally:
        release.set()
    for _ in range(500):
        if not commands.lock_sync_busy():
            break
        time.sleep(0.01)
    assert commands.lock_sync_busy() is False and tray._settings.sync_lock_screen is True


@pytest.mark.parametrize(
    "start, uninstall_ok, ensure_ok",
    [(True, True, None), (True, False, None), (False, None, True), (False, None, False)],
    ids=["turned-off", "removal-declined", "turned-on", "install-declined"],
)
def test_lock_sync_refreshes_the_menu_once_the_slow_toggle_finishes(monkeypatch, start, uninstall_ok, ensure_ok):
    # pystray rebuilds the menu right after the click handler returns. The toggle
    # runs on a thread (UAC), so that rebuild sees the old state and the check
    # mark stays stale until something else refreshes it: the user clicks again
    # and undoes the change.
    from src.os_integration import tray as tray_module

    monkeypatch.setattr(tray_module.lockscreen, "uninstall_task", lambda: uninstall_ok)
    monkeypatch.setattr(tray_module.lockscreen, "ensure_task", lambda: ensure_ok)
    monkeypatch.setattr(tray_module, "save_settings", lambda s: None)
    settings = Settings(sync_lock_screen=start)
    tray = TrayApp(AppState(), settings, on_reauthenticate=lambda: None, on_exit=lambda: None, on_setup=lambda: None)
    seen = []

    class _Icon:
        def update_menu(self):
            seen.append(settings.sync_lock_screen)

    tray._icon = _Icon()

    tray._apply_lock_sync_toggle()

    expected = (not start) if (uninstall_ok or ensure_ok) else start
    assert seen == [expected]


def test_a_stopped_icon_does_not_hide_the_toggles_own_error_or_change_the_result(monkeypatch):
    # Exit was clicked while the UAC prompt was open: the icon is gone, and
    # update_menu() raises. The toggle's own error must still be what surfaces.
    from src.os_integration import tray as tray_module

    saved = []
    monkeypatch.setattr(tray_module, "save_settings", lambda s: saved.append(s))
    settings = Settings(sync_lock_screen=False)
    tray = TrayApp(AppState(), settings, on_reauthenticate=lambda: None, on_exit=lambda: None, on_setup=lambda: None)

    class _StoppedIcon:
        def update_menu(self):
            raise RuntimeError("icon stopped")

    tray._icon = _StoppedIcon()

    monkeypatch.setattr(tray_module.lockscreen, "ensure_task", lambda: True)
    tray._apply_lock_sync_toggle()  # refresh failure alone is not an error
    assert settings.sync_lock_screen is True and saved == [settings]

    def broken():
        raise OSError("schtasks failed")

    monkeypatch.setattr(tray_module.lockscreen, "ensure_task", broken)
    settings.sync_lock_screen = False
    saved.clear()
    with pytest.raises(OSError, match="schtasks failed"):
        tray._apply_lock_sync_toggle()
    assert settings.sync_lock_screen is False and saved == []


class _Mascot:
    def __init__(self):
        self.visible = False

    def toggle_mascot(self):
        self.visible = not self.visible

    def is_mascot_visible(self):
        return self.visible


def test_the_mascot_item_toggles_it_and_shows_its_state():
    mascot = _Mascot()
    tray = TrayApp(AppState(), Settings(), lambda: None, lambda: None, lambda: None, mascot=mascot)
    item = next(i for i in tray._build_menu().items if i.text == "Mascot")

    assert item.visible and item.checked is False
    item(tray._icon)
    assert mascot.visible is True and item.checked is True


def _share_item(tray):
    return next(i for i in tray._build_menu().items if i.text == "Share cover...")


def test_share_item_is_hidden_without_a_share_dialog():
    tray = _tray()

    assert not _share_item(tray).visible
    assert tray.commands().can_share() is False


def test_share_item_follows_the_track_on_screen():
    opened, on_screen = [], [False]
    tray = _tray(on_open_share=lambda: opened.append(1), can_share=lambda: on_screen[0])
    item = _share_item(tray)

    assert item.visible and not item.enabled
    on_screen[0] = True
    assert item.enabled and tray.commands().can_share()

    item(tray._icon)
    tray.commands().share_cover()
    assert opened == [1, 1]


def test_share_does_nothing_once_the_track_is_gone():
    opened = []
    tray = _tray(on_open_share=lambda: opened.append(1), can_share=lambda: False)

    tray.commands().share_cover()

    assert opened == []


class _NoticeIcon:
    def __init__(self, fails=False):
        self.visible = False
        self.notices = []
        self.fails = fails

    def notify(self, message, title=None):
        if self.fails:
            raise NotImplementedError("no notifications here")
        self.notices.append((title, message))


def test_a_notice_sent_before_the_icon_shows_waits_for_it():
    tray = _tray()
    icon = _NoticeIcon()
    tray._icon = icon

    tray.notify("Wallpaper not changed", "no backend")
    assert icon.notices == [], "no notification without a visible icon"

    tray._watch_status = lambda: None
    tray._on_setup(icon)
    tray.notify("Second", "now")

    assert icon.notices == [("Wallpaper not changed", "no backend"), ("Second", "now")]


def test_a_backend_without_notifications_is_logged_not_raised(caplog):
    tray = _tray()
    icon = _NoticeIcon(fails=True)
    tray._icon = icon
    tray._watch_status = lambda: None
    tray._on_setup(icon)

    with caplog.at_level("WARNING"):
        tray.notify("Wallpaper not changed", "no backend")

    assert "Could not show a tray notification" in caplog.text
