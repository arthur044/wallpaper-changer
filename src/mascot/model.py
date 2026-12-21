"""What the mascot shows, as pure functions (no Qt): which frame, what the
speech bubble says, its colors and where the window sits."""

from dataclasses import dataclass
from typing import Optional, Tuple

from src.config.settings import _clamp_mascot_scale
from src.lyrics_widget.colors import RGB, relative_luminance
from src.lyrics_widget.view_model import Phase, View
from src.mascot.sprite import Frame

# Without a line to sing the bubble shows a few of these, rotating.
SYMBOLS = ("♪", "🎸", "♫", "🥁", "🎶", "🎵")
SYMBOLS_SHOWN = 3
SYMBOL_SECONDS = 1.5
# The mouth opens and shuts this often while a line lasts.
TALK_FRAME_SECONDS = 0.2
# At rest the knight blinks for BLINK_SECONDS every BLINK_EVERY_SECONDS.
BLINK_EVERY_SECONDS = 3.2
BLINK_SECONDS = 0.15

# The bubble's text must keep WCAG AA contrast on the album's color.
MIN_CONTRAST = 4.5
DARK_TEXT: RGB = (20, 20, 24)
LIGHT_TEXT: RGB = (255, 255, 255)
# A classic comic bubble when there is no album color yet.
DEFAULT_BUBBLE: RGB = (255, 255, 255)
OUTLINE: RGB = (27, 27, 36)

SCREEN_MARGIN = 24


@dataclass(frozen=True)
class MascotView:
    visible: bool
    frame: Frame = Frame.IDLE
    # What the bubble says; None: no bubble.
    text: Optional[str] = None
    # True: a lyric line; False: the music symbols.
    singing: bool = False


def singing_line(view: View) -> Optional[str]:
    """The synced line being sung, if it has words. It stays until the next
    line starts; a stanza break or the time before the first line is none."""
    if view.phase != Phase.SYNCED or view.current is None:
        return None
    if not 0 <= view.current < len(view.lines):
        return None
    return view.lines[view.current].strip() or None


def symbols_at(now: float) -> str:
    start = int(now / SYMBOL_SECONDS) % len(SYMBOLS)
    return " ".join(SYMBOLS[(start + i) % len(SYMBOLS)] for i in range(SYMBOLS_SHOWN))


def idle_frame(now: float) -> Frame:
    return Frame.BLINK if now % BLINK_EVERY_SECONDS < BLINK_SECONDS else Frame.IDLE


def talk_frame(now: float) -> Frame:
    return Frame.TALK_OPEN if int(now / TALK_FRAME_SECONDS) % 2 == 0 else Frame.TALK_SHUT


def mascot_view(view: View, now: float) -> MascotView:
    """[now] is a monotonic clock, in seconds, that drives the animation."""
    if view.phase == Phase.HIDDEN:
        return MascotView(visible=False)
    line = singing_line(view)
    if line is not None:
        return MascotView(visible=True, frame=talk_frame(now), text=line, singing=True)
    return MascotView(visible=True, frame=idle_frame(now), text=symbols_at(now))


def contrast(a: RGB, b: RGB) -> float:
    la, lb = relative_luminance(a), relative_luminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)


def _mix(color: RGB, toward: RGB, amount: float) -> RGB:
    return tuple(int(round(c + (t - c) * amount)) for c, t in zip(color, toward))


def bubble_colors(tint: Optional[RGB]) -> Tuple[RGB, RGB]:
    """(bubble, text): the album's color with dark or light text, whichever
    reads better. If neither reaches MIN_CONTRAST the bubble is pushed away
    from the text (lighter under dark text, darker under light) until it does,
    so the words never fade into it. No album color yet: white, dark text."""
    if tint is None:
        return DEFAULT_BUBBLE, DARK_TEXT
    tint = tuple(int(v) for v in tint)
    dark = contrast(tint, DARK_TEXT) >= contrast(tint, LIGHT_TEXT)
    text = DARK_TEXT if dark else LIGHT_TEXT
    away = (255, 255, 255) if dark else (0, 0, 0)
    bubble = tint
    step = 0
    while contrast(bubble, text) < MIN_CONTRAST and step < 20:
        step += 1
        bubble = _mix(tint, away, step / 20)
    return bubble, text


def clamp_scale(value) -> int:
    """settings.py already clamps what it loads; this covers values set in code."""
    return _clamp_mascot_scale(value)


def default_position(available, size, margin: int = SCREEN_MARGIN) -> Tuple[int, int]:
    """Bottom-left of the available area (the lyrics widget takes the
    bottom-right), [margin] away from the edges, never off the top-left."""
    x, y, width, height = available
    _w, window_height = size
    return x + margin, max(y, y + height - window_height - margin)
