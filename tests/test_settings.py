from src.config.settings import Settings


def test_background_options_default_to_the_current_look():
    settings = Settings()

    assert settings.background_style == "solid"
    assert settings.art_glow is False
    assert settings.text_card == "none"
    assert settings.art_frame == "none"
    assert settings.smooth_transition is False
    assert settings.blur_strength == 26


def test_blurred_art_background_and_frames_are_valid_choices():
    assert Settings.from_dict({"background_style": "blur"}).background_style == "blur"
    assert Settings.from_dict({"art_frame": "single"}).art_frame == "single"
    assert Settings.from_dict({"art_frame": "double"}).art_frame == "double"


def test_the_old_on_off_frame_value_still_reads():
    # config.json files written while the frame was a plain switch.
    assert Settings.from_dict({"art_frame": True}).art_frame == "double"
    assert Settings.from_dict({"art_frame": False}).art_frame == "none"


def test_an_invalid_art_frame_value_resets_to_none():
    assert Settings.from_dict({"art_frame": "triple"}).art_frame == "none"
    assert Settings.from_dict({"art_frame": 1}).art_frame == "none"


def test_from_dict_keeps_valid_background_options():
    settings = Settings.from_dict({"background_style": "mesh", "art_glow": True, "text_card": "glass"})

    assert settings.background_style == "mesh"
    assert settings.art_glow is True
    assert settings.text_card == "glass"


def test_from_dict_replaces_unknown_background_options_with_defaults():
    settings = Settings.from_dict(
        {"background_style": "plasma", "art_glow": "yes", "text_card": 3, "corner_radius": 40}
    )

    assert settings.background_style == "solid"
    assert settings.art_glow is False
    assert settings.text_card == "none"
    # A bad value only resets itself, never its neighbours.
    assert settings.corner_radius == 40


def test_from_dict_ignores_unknown_keys():
    settings = Settings.from_dict({"not_a_setting": 1, "corner_radius": 8})

    assert settings.corner_radius == 8



def test_smooth_transition_is_an_on_off_option():
    assert Settings.from_dict({"smooth_transition": True}).smooth_transition is True
    assert Settings.from_dict({"smooth_transition": "yes"}).smooth_transition is False



def test_blur_strength_is_kept_within_0_and_100():
    assert Settings.from_dict({"blur_strength": 60}).blur_strength == 60
    assert Settings.from_dict({"blur_strength": 250}).blur_strength == 100
    assert Settings.from_dict({"blur_strength": -5}).blur_strength == 0


def test_an_invalid_blur_strength_resets_to_the_default():
    assert Settings.from_dict({"blur_strength": "strong"}).blur_strength == 26
    assert Settings.from_dict({"blur_strength": True}).blur_strength == 26


def test_share_keys_default_to_story_in_the_wallpaper_style():
    settings = Settings()

    assert settings.share_format == "story"
    assert settings.share_style == "wallpaper"
    assert settings.share_background_style == "blur"
    assert settings.share_art_frame == "none"
    assert settings.share_art_glow is True
    assert settings.share_text_card == "none"
    assert settings.share_blur_strength == 40
    assert settings.share_corner_radius == 24


def test_share_keys_take_the_wallpaper_keys_values():
    settings = Settings.from_dict(
        {
            "share_format": "square",
            "share_style": "custom",
            "share_background_style": "mesh",
            "share_art_frame": "double",
            "share_art_glow": False,
            "share_text_card": "glass",
            "share_blur_strength": 80,
            "share_corner_radius": 0,
        }
    )

    assert (settings.share_format, settings.share_style) == ("square", "custom")
    assert (settings.share_background_style, settings.share_art_frame) == ("mesh", "double")
    assert settings.share_art_glow is False
    assert settings.share_text_card == "glass"
    assert (settings.share_blur_strength, settings.share_corner_radius) == (80, 0)


def test_invalid_share_keys_reset_to_their_defaults():
    settings = Settings.from_dict(
        {
            "share_format": "landscape",
            "share_style": "mine",
            "share_background_style": "plasma",
            "share_art_frame": True,
            "share_art_glow": 1,
            "share_text_card": "frosted",
            "share_blur_strength": "a lot",
            "share_corner_radius": True,
        }
    )

    assert settings.share_format == "story"
    assert settings.share_style == "wallpaper"
    assert settings.share_background_style == "blur"
    # Unlike art_frame, share_art_frame never was an on/off switch.
    assert settings.share_art_frame == "none"
    assert settings.share_art_glow is True
    assert settings.share_text_card == "none"
    assert settings.share_blur_strength == 40
    assert settings.share_corner_radius == 24


def test_share_numbers_are_clamped_to_their_range():
    settings = Settings.from_dict({"share_blur_strength": 500, "share_corner_radius": -5})

    assert settings.share_blur_strength == 100
    assert settings.share_corner_radius == 0
    assert Settings.from_dict({"share_corner_radius": 999}).share_corner_radius == 120


def test_share_keys_stay_out_of_the_base_cache_key():
    from src.graphics.base_cache import base_cache_key

    plain = base_cache_key("a1", (1920, 1080), Settings())
    shared = base_cache_key(
        "a1",
        (1920, 1080),
        Settings(share_format="square", share_style="custom", share_background_style="mesh", share_corner_radius=90),
    )

    assert plain == shared
