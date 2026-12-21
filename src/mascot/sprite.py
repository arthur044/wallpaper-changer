"""The mascot's built-in sprite: "Sabre", an original pixel-art knight (steel
helm with a visor, amber scarf, navy tunic, one straight sword). Drawn here as
character grids, so the repo carries no image file and the exe needs no data
file. Pure Python: the Qt side turns each frame into an image."""

from enum import Enum
from typing import Dict, List, Optional, Tuple

RGBA = Tuple[int, int, int, int]

WIDTH = 20
HEIGHT = 24

PALETTE: Dict[str, Optional[RGBA]] = {
    ".": None,  # transparent
    "K": (27, 27, 36, 255),  # outline
    "W": (216, 222, 230, 255),  # steel, lit
    "S": (154, 164, 177, 255),  # steel
    "s": (107, 116, 128, 255),  # steel, shaded
    "V": (34, 37, 43, 255),  # visor slit
    "E": (127, 227, 255, 255),  # eye glint
    "F": (231, 180, 140, 255),  # skin
    "f": (196, 141, 102, 255),  # skin, shaded
    "M": (90, 42, 42, 255),  # mouth
    "A": (242, 165, 58, 255),  # scarf
    "a": (194, 122, 28, 255),  # scarf, shaded
    "N": (43, 58, 103, 255),  # tunic
    "n": (29, 39, 72, 255),  # tunic, shaded
    "B": (107, 74, 43, 255),  # belt
    "Y": (230, 196, 80, 255),  # buckle
    "G": (233, 238, 243, 255),  # blade
    "g": (174, 184, 194, 255),  # blade, shaded
    "H": (138, 90, 43, 255),  # hilt
    "D": (58, 42, 32, 255),  # boots
}

# The knight at rest: mouth shut, eyes open.
_BASE = (
    "................K...",
    "...............KGK..",
    "......KKKKKK...KGK..",
    ".....KWWSSSSK..KGK..",
    "....KWSSSSSSsK.KGK..",
    "....KSSSSSSSsK.KGK..",
    "....KVVEVVEVVK.KgK..",
    "....KSSSSSSSsK.KgK..",
    "....KFFFFFFFfK.KgK..",
    "....KFFFFMFFfK.KgK..",
    ".....KFFFFFfK..KgK..",
    "...KKAAAAAAAaKKKgK..",
    "..KNAAaAAAAaaANKgK..",
    "..KNNAAAAAAAaNKHHHK.",
    ".KNNnNNNNNNNNnKFFK..",
    ".KNnKNNNNNNNNKKFfK..",
    ".KFfKBBBBYBBBBKHK...",
    "..KKKNNNNNNNNnKKK...",
    "....KNNNnKNNNnK.....",
    "....KNNnK.KNNnK.....",
    "....KNNnK.KNNnK.....",
    "....KDDDK.KDDDK.....",
    "...KDDDDK.KDDDDK....",
    "...KKKKKK.KKKKKK....",
)


class Frame(Enum):
    IDLE = "idle"
    BLINK = "blink"
    TALK_OPEN = "talk_open"
    TALK_SHUT = "talk_shut"


def _patched(rows, patches) -> Tuple[str, ...]:
    grid = [list(row) for row in rows]
    for (x, y), char in patches.items():
        grid[y][x] = char
    return tuple("".join(row) for row in grid)


_EYES = {(7, 6): "V", (10, 6): "V"}  # the glints go dark
_OPEN_MOUTH = {(8, 9): "M", (9, 9): "M", (10, 9): "M", (8, 10): "M", (9, 10): "M"}

FRAMES: Dict[Frame, Tuple[str, ...]] = {
    Frame.IDLE: _BASE,
    Frame.BLINK: _patched(_BASE, _EYES),
    Frame.TALK_SHUT: _BASE,
    Frame.TALK_OPEN: _patched(_BASE, _OPEN_MOUTH),
}


def pixels(frame: Frame) -> List[List[Optional[RGBA]]]:
    """The frame as rows of RGBA colors (None: transparent)."""
    return [[PALETTE[char] for char in row] for row in FRAMES[frame]]
