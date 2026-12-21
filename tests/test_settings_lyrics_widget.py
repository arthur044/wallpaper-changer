import pytest

from src.config.settings import Settings


def test_the_widget_starts_off_unlocked_behind_the_windows_at_the_default_spot():
    settings = Settings()
    assert settings.lyrics_widget_enabled is False
    assert settings.lyrics_widget_locked is False
    assert settings.lyrics_widget_on_top is False
    assert settings.lyrics_widget_geometry is None


def test_saved_widget_settings_are_read_back():
    geometry = {"monitor": "DISPLAY1|||", "rect": [10, 20, 420, 190]}
    settings = Settings.from_dict(
        {
            "lyrics_widget_enabled": True,
            "lyrics_widget_locked": True,
            "lyrics_widget_on_top": True,
            "lyrics_widget_geometry": geometry,
        }
    )
    assert (settings.lyrics_widget_enabled, settings.lyrics_widget_locked, settings.lyrics_widget_on_top) == (True, True, True)
    assert settings.lyrics_widget_geometry == geometry


def test_an_invalid_switch_falls_back_to_its_default_alone():
    settings = Settings.from_dict({"lyrics_widget_on_top": "yes", "lyrics_widget_enabled": True})
    assert settings.lyrics_widget_on_top is False
    assert settings.lyrics_widget_enabled is True


def test_an_invalid_geometry_falls_back_to_the_default_spot():
    for bad in (
        "top-left",
        {"rect": [0, 0, 420, 190]},
        {"monitor": "DISPLAY1", "rect": [0, 0, 420]},
        {"monitor": "DISPLAY1", "rect": [0, 0, -5, 190]},
        {"monitor": "DISPLAY1", "rect": [0, 0, True, 190]},
        {"monitor": "DISPLAY1", "rect": [0, 0, 420.5, 190]},
    ):
        assert Settings.from_dict({"lyrics_widget_geometry": bad}).lyrics_widget_geometry is None, bad


# --- the mascot ---------------------------------------------------------------


def test_the_mascot_is_off_by_default():
    settings = Settings()
    assert settings.mascot_enabled is False and settings.mascot_locked is False
    assert settings.mascot_geometry is None and settings.mascot_scale == 4


def test_the_mascot_keys_round_trip():
    data = {
        "mascot_enabled": True,
        "mascot_locked": True,
        "mascot_geometry": {"monitor": "DP-1", "rect": [10, 20, 372, 274]},
        "mascot_scale": 6,
    }
    settings = Settings.from_dict(data)
    assert (settings.mascot_enabled, settings.mascot_locked, settings.mascot_scale) == (True, True, 6)
    assert settings.mascot_geometry == data["mascot_geometry"]



@pytest.mark.parametrize("value, expected", [(0, 1), (99, 12), (True, 4), ("5", 4), (3.5, 4), (7, 7)])
def test_the_mascot_scale_is_clamped_or_falls_back(value, expected):
    assert Settings.from_dict({"mascot_scale": value}).mascot_scale == expected


def test_invalid_mascot_values_fall_back_to_the_defaults():
    settings = Settings.from_dict({"mascot_enabled": "yes", "mascot_geometry": {"rect": [1, 2]}})
    assert settings.mascot_enabled is False and settings.mascot_geometry is None
