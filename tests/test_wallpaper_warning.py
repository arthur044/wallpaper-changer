import main
from src.config.settings import Settings
from src.os_integration.wallpaper_unavailable import WallpaperUnavailable
from src.spotify.client import NowPlaying
from src.spotify.poller import Poller
from src.utils.app_state import AppState


def _poller(render, on_unavailable):
    return Poller(
        client=object(),
        settings=Settings(),
        app_state=AppState(),
        render_fn=render,
        reauth_fn=lambda: object(),
        on_wallpaper_unavailable=on_unavailable,
    )


def _track(n):
    return NowPlaying(True, f"t{n}", "a1", "http://x/a1.jpg", "Track", "Artist")


def test_the_warning_is_told_once_per_run_even_after_a_wallpaper_went_through():
    outcomes = [WallpaperUnavailable("no backend"), None, WallpaperUnavailable("no backend again")]

    def render(now_playing):
        outcome = outcomes.pop(0)
        if outcome is not None:
            raise outcome

    told = []
    poller = _poller(render, told.append)
    for n in range(3):
        poller._render(_track(n))

    assert told == ["no backend"]


def test_a_failing_warning_never_stops_the_poller():
    def render(now_playing):
        raise WallpaperUnavailable("no backend")

    def broken(why):
        raise RuntimeError("tray gone")

    poller = _poller(render, broken)

    poller._render(_track(1))  # no exception

    assert poller._last_rendered_track_id == "t1"


def test_other_render_failures_are_not_the_wallpaper_warning():
    def render(now_playing):
        raise OSError("404")

    told = []
    _poller(render, told.append)._render(_track(1))

    assert told == []


def test_notices_before_the_tray_wait_for_it():
    notices, shown = main._Notices(), []
    notices.send("Wallpaper not changed", "no backend")

    notices.attach(lambda title, message: shown.append((title, message)))
    notices.send("Later", "x")

    assert shown == [("Wallpaper not changed", "no backend"), ("Later", "x")]


def test_on_linux_the_warning_points_at_the_hyprland_group(monkeypatch):
    monkeypatch.setattr(main.sys, "platform", "linux")

    title, message = main._wallpaper_warning(None, "no wallpaper backend available on this system (tried: omarchy)")

    assert title == "Wallpaper not changed"
    assert "Hyprland group" in message and "tried: omarchy" in message
