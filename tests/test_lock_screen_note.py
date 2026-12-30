import sys

import pytest

from src.config import paths
from src.config.settings import Settings
from src.os_integration import lockscreen

pytestmark = pytest.mark.skipif(sys.platform == "win32", reason="Linux lock screens")


@pytest.fixture
def home(monkeypatch, tmp_path):
    home = tmp_path / "home"
    monkeypatch.setattr(paths.Path, "home", lambda: home)
    return home


def _omarchy(home):
    (home / ".local" / "state" / "omarchy" / "current").mkdir(parents=True)


@pytest.mark.parametrize("backend", ["auto", "omarchy"])
def test_on_omarchy_with_omarchy_as_backend_the_lock_screen_shows_the_wallpaper(home, backend):
    _omarchy(home)

    assert lockscreen.omarchy_shows_the_wallpaper(Settings(wallpaper_backend=backend))


@pytest.mark.parametrize("settings", [Settings(wallpaper_backend="awww"), Settings(wallpaper_command="feh --bg-fill {path}")])
def test_another_backend_on_omarchy_leaves_its_lock_screen_behind(home, settings):
    # Omarchy's lock screen reads its link, which only the Omarchy backend moves.
    _omarchy(home)

    assert not lockscreen.omarchy_shows_the_wallpaper(settings)


def test_without_omarchy_the_lock_screen_keeps_its_own_background(home):
    assert not lockscreen.omarchy_shows_the_wallpaper(Settings())


def test_windows_is_not_asked(monkeypatch, home):
    _omarchy(home)
    monkeypatch.setattr(lockscreen.sys, "platform", "win32")

    assert not lockscreen.omarchy_shows_the_wallpaper(Settings())
