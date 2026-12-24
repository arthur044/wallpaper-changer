import threading

from src.config.settings import Settings
from src.share import service as service_module
from src.share.service import ShareService
from src.spotify.client import NowPlaying


def _np():
    return NowPlaying(False, "t1", "a1", "https://i.scdn.co/image/x", "Home", "Dream Theater")


def test_nothing_on_screen_means_no_card_and_no_render(monkeypatch):
    monkeypatch.setattr(service_module, "render_share_card", lambda *a: (_ for _ in ()).throw(AssertionError()))
    service = ShareService(lambda: None, Settings(), None, threading.Lock())

    assert service.can_share() is False
    assert service.render("story", "wallpaper") is None


def test_the_card_is_drawn_under_the_art_lock(monkeypatch):
    lock = threading.Lock()
    seen = []

    def fake_render(now_playing, settings, share_format, share_style, art_cache):
        seen.append((lock.locked(), now_playing.album_id, share_format, share_style, art_cache))
        return "card"

    monkeypatch.setattr(service_module, "render_share_card", fake_render)
    cache = object()
    service = ShareService(_np, Settings(), cache, lock)

    assert service.can_share() is True
    assert service.render("square", "custom") == "card"
    assert seen == [(True, "a1", "square", "custom", cache)]
    assert not lock.locked()


def test_shown_track_tells_tracks_apart():
    shown = [None]
    service = ShareService(lambda: shown[0], Settings(), None, threading.Lock())

    assert service.shown_track() is None
    shown[0] = _np()
    first = service.shown_track()
    shown[0] = NowPlaying(False, "t2", "a1", "https://i.scdn.co/image/x", "Other", "Dream Theater")
    assert first is not None and service.shown_track() != first
