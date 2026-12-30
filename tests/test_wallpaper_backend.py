import logging
import sys

import pytest

from src.config import paths
from src.os_integration import omarchy_wallpaper
from src.os_integration.wallpaper_backend import NoBackend, OmarchyBackend, WindowsBackend, detect_backend
from src.os_integration.wallpaper_unavailable import WallpaperUnavailable


class _Fake:
    def __init__(self, name, available):
        self.name = name
        self._available = available
        self.asked = 0

    def available(self):
        self.asked += 1
        return self._available


def test_the_first_available_backend_is_picked_in_order():
    first, second, third = _Fake("a", False), _Fake("b", True), _Fake("c", True)

    assert detect_backend([first, second, third]) is second
    assert third.asked == 0, "stops at the first available one"


def test_without_any_backend_it_logs_and_falls_back_to_none(caplog):
    with caplog.at_level(logging.WARNING):
        chosen = detect_backend([_Fake("omarchy", False)])

    assert isinstance(chosen, NoBackend)
    assert "omarchy" in caplog.text


def test_no_backend_raises_wallpaper_unavailable_naming_what_was_tried(monkeypatch, tmp_path):
    # WallpaperUnavailable: the poller logs it once and keeps the song.
    with pytest.raises(WallpaperUnavailable, match="omarchy"):
        NoBackend(tried=["omarchy"]).apply(tmp_path / "x.png", smooth=False)


def test_no_backend_draws_into_one_file_so_nothing_piles_up(monkeypatch, tmp_path):
    monkeypatch.setattr("src.os_integration.wallpaper_backend.cache_dir", lambda: tmp_path)
    backend = NoBackend()

    assert backend.next_output_path() == backend.next_output_path() == tmp_path / "wallpaper_unapplied.png"
    assert backend.pinned_paths() == frozenset()


def test_windows_is_always_available():
    assert WindowsBackend().available()


@pytest.mark.skipif(sys.platform == "win32", reason="Omarchy backend: Linux only")
class TestOmarchy:
    @pytest.fixture
    def home(self, monkeypatch, tmp_path):
        home = tmp_path / "home"
        monkeypatch.setattr(paths.Path, "home", lambda: home)
        monkeypatch.setattr(paths.sys, "platform", "linux")
        monkeypatch.delenv("XDG_STATE_HOME", raising=False)
        monkeypatch.setattr(omarchy_wallpaper, "_replaced_at", {})
        return home

    def test_available_only_with_omarchys_link_folder(self, home):
        assert not OmarchyBackend().available()
        (home / ".local" / "state" / "omarchy" / "current").mkdir(parents=True)
        assert OmarchyBackend().available()

    def test_apply_sets_the_link_and_pins_the_file_it_points_to(self, home, monkeypatch):
        (home / ".local" / "state" / "omarchy" / "current").mkdir(parents=True)
        monkeypatch.setattr(omarchy_wallpaper.subprocess, "run", lambda *a, **k: _Done())
        backend = OmarchyBackend()
        path = backend.next_output_path()
        path.write_bytes(b"png")

        backend.apply(path, smooth=False)

        assert omarchy_wallpaper.background_link().resolve() == path.resolve()
        assert path.resolve() in backend.pinned_paths()

    def test_a_file_replaced_moments_ago_stays_pinned_until_the_linger_ends(self, home):
        (home / ".local" / "state" / "omarchy" / "current").mkdir(parents=True)
        old = home / "old.png"
        omarchy_wallpaper._replaced_at[old] = 100.0

        assert old in omarchy_wallpaper.pinned_paths(moment=100.0 + omarchy_wallpaper._LINGER_S)
        assert old not in omarchy_wallpaper.pinned_paths(moment=100.1 + omarchy_wallpaper._LINGER_S)


class _Done:
    returncode = 0
    stdout = stderr = ""
