import pytest

from src.spotify.client import NowPlaying
from src.spotify.state_machine import PollDecision, decide


def _playing(track_id="t1", album_id="a1", is_playing=True):
    return NowPlaying(
        is_playing=is_playing,
        track_id=track_id,
        album_id=album_id,
        art_url="http://x/y.jpg",
        track_name="Some Track",
        artist_name="Some Artist",
    )


@pytest.mark.parametrize(
    "now_playing",
    [None, _playing(is_playing=False)],
    ids=["nothing_playing", "paused"],
)
def test_decide_idle_when_nothing_playing_or_paused(now_playing):
    assert decide(now_playing, last_track_id=None) is PollDecision.IDLE


@pytest.mark.parametrize(
    "now_playing, last_track_id",
    [
        (_playing(track_id="t2", album_id="a2"), "t1"),
        # Track text must update even when the album (and its cached base art) is unchanged.
        (_playing(track_id="t2", album_id="a1"), "t1"),
        (_playing(track_id="t1", album_id="a1"), None),
    ],
    ids=["new_album", "new_track_same_album", "first_ever_track"],
)
def test_decide_render_on_new_album_new_track_or_first_track(now_playing, last_track_id):
    assert decide(now_playing, last_track_id=last_track_id) is PollDecision.RENDER


def test_decide_noop_when_same_track_still_playing():
    assert decide(_playing(track_id="t1", album_id="a1"), last_track_id="t1") is PollDecision.NOOP
