import sys

import pytest

from src.os_integration import hyprland_config
from src.os_integration.hyprland_config import (
    HyprlandIntegration,
    find_config,
    integrate,
    is_integrated,
    own_file_text,
    refresh_on_start,
    remove_integration,
    startup_commands,
)

pytestmark = pytest.mark.skipif(sys.platform == "win32", reason="Hyprland: Linux only")

APP = ["/home/u/wallpaper/.venv/bin/python", "/home/u/wallpaper/main.py"]
USER_LUA = '-- mine\nrequire("hypr.bindings")\n'
USER_CONF = "# mine\nsource = ~/.config/hypr/bindings.conf\n"


def _config(tmp_path, kind):
    hypr = tmp_path / "hypr"
    hypr.mkdir(exist_ok=True)
    (hypr / f"hyprland.{kind}").write_text(USER_LUA if kind == "lua" else USER_CONF)
    return find_config(tmp_path)


def _clock(start=1000.0):
    moments = iter(range(int(start), int(start) + 100))
    return lambda: next(moments)


# --- finding ------------------------------------------------------------------------


def test_lua_config_wins_when_both_exist(tmp_path):
    _config(tmp_path, "conf")
    config = _config(tmp_path, "lua")

    assert config.kind == "lua"
    assert config.own == tmp_path / "hypr" / "wallpaper-changer.lua"


def test_without_a_hyprland_config_there_is_nothing_to_set_up(tmp_path):
    assert find_config(tmp_path) is None


# --- the app's own file -------------------------------------------------------------


def test_lua_file_runs_the_daemon_then_the_app_at_start(tmp_path):
    config = _config(tmp_path, "lua")

    text = own_file_text(config, startup_commands(APP, "awww-daemon"))

    assert 'hl.on("hyprland.start", function()' in text
    assert text.index('hl.exec_cmd("awww-daemon")') < text.index('hl.exec_cmd("/home/u')
    assert 'hl.exec_cmd("/home/u/wallpaper/.venv/bin/python /home/u/wallpaper/main.py")' in text


def test_hyprlang_file_uses_exec_once_and_quotes_paths_with_spaces(tmp_path):
    config = _config(tmp_path, "conf")

    text = own_file_text(config, startup_commands(["/opt/my apps/python", "/opt/my apps/main.py"], None))

    assert "exec-once = '/opt/my apps/python' '/opt/my apps/main.py'\n" in text
    assert text.count("exec-once") == 1, "no daemon for swaybg: the app starts it"


@pytest.mark.parametrize("path", ["/home/u/#wall/main.py", "/home/$USER/main.py"])
def test_hyprlang_refuses_what_it_would_read_as_a_comment_or_a_variable(tmp_path, path):
    with pytest.raises(OSError):
        own_file_text(_config(tmp_path, "conf"), [["python", path]])


def test_lua_strings_are_escaped(tmp_path):
    text = own_file_text(_config(tmp_path, "lua"), [['/x/"odd"\\dir/main.py']])

    assert '\\"odd\\"\\\\dir' in text


# --- setting up and taking it out ---------------------------------------------------


@pytest.mark.parametrize("kind", ["lua", "conf"])
def test_set_up_keeps_a_copy_then_appends_only_the_marker_and_the_include(tmp_path, kind):
    config = _config(tmp_path, kind)
    before = config.main.read_text()

    backup = integrate(config, startup_commands(APP, None), now=lambda: 1234)

    assert backup.name == f"hyprland.{kind}.bak.wallpaper-changer.1234"
    assert backup.read_text() == before
    assert config.main.read_text() == f"{before}\n{config.marker}\n{config.include}\n"
    assert config.own.is_file()
    assert is_integrated(config)


def test_the_lua_include_is_guarded_against_a_missing_or_broken_file(tmp_path):
    config = _config(tmp_path, "lua")

    assert config.include.startswith("pcall(function()") and "io.open(p" in config.include
    assert str(config.own) in config.include


def test_setting_up_twice_adds_the_line_once_and_keeps_no_second_copy(tmp_path):
    config = _config(tmp_path, "lua")
    integrate(config, startup_commands(APP, None), now=lambda: 1)

    assert integrate(config, startup_commands(APP, "hyprpaper"), now=lambda: 2) is None

    assert config.main.read_text().count(config.include) == 1
    assert not (config.main.parent / "hyprland.lua.bak.wallpaper-changer.2").exists()
    assert "hyprpaper" in config.own.read_text(), "the app's file is refreshed"


@pytest.mark.parametrize("kind", ["lua", "conf"])
def test_remove_gives_back_the_users_config_as_it_was(tmp_path, kind):
    config = _config(tmp_path, kind)
    before = config.main.read_text()
    integrate(config, startup_commands(APP, None), now=lambda: 1)

    backup = remove_integration(config, now=lambda: 2)

    assert config.main.read_text() == before
    assert backup.name.endswith(".2")
    assert not config.own.exists()


def test_remove_keeps_what_the_user_added_after_our_line(tmp_path):
    config = _config(tmp_path, "conf")
    integrate(config, startup_commands(APP, None), now=lambda: 1)
    with config.main.open("a") as file:
        file.write("bind = SUPER, Q, killactive\n")

    remove_integration(config, now=lambda: 2)

    text = config.main.read_text()
    assert config.include not in text and config.marker not in text
    assert "bind = SUPER, Q, killactive" in text and "# mine" in text


def test_hyprlang_line_goes_before_the_file_does(tmp_path, monkeypatch):
    # `source =` on a missing file is a config error: never that state.
    config = _config(tmp_path, "conf")
    integrate(config, startup_commands(APP, None), now=lambda: 1)
    seen = []
    real_unlink = type(config.own).unlink

    def unlink(path, missing_ok=False):
        seen.append(is_integrated(config))
        return real_unlink(path, missing_ok=missing_ok)

    monkeypatch.setattr(type(config.own), "unlink", unlink)
    remove_integration(config, now=lambda: 2)

    assert seen and seen[-1] is False


def test_a_linked_config_stays_a_link(tmp_path):
    # A dotfiles manager links hyprland.lua: the file it points to changes.
    config = _config(tmp_path, "lua")
    real = tmp_path / "dotfiles" / "hyprland.lua"
    real.parent.mkdir()
    real.write_text(config.main.read_text())
    config.main.unlink()
    config.main.symlink_to(real)

    integrate(config, startup_commands(APP, None), now=lambda: 1)

    assert config.main.is_symlink()
    assert config.include in real.read_text()


def test_on_start_a_deleted_file_is_written_back_while_the_line_is_there(tmp_path):
    config = _config(tmp_path, "conf")
    integrate(config, startup_commands(APP, None), now=lambda: 1)
    config.own.unlink()

    refresh_on_start(config, "hyprpaper", lambda: APP)

    assert "exec-once = hyprpaper" in config.own.read_text()


@pytest.mark.parametrize("kind", ["lua", "conf"])
def test_a_copy_started_from_elsewhere_does_not_take_over_the_login(tmp_path, kind):
    # e.g. `.venv/bin/python main.py` from a worktree: once that worktree is
    # removed, a login exec pointing at it would start nothing.
    config = _config(tmp_path, kind)
    integrate(config, startup_commands(APP, "awww-daemon"), now=lambda: 1)
    worktree = ["/home/u/wallpaper-x/.venv/bin/python", "/home/u/wallpaper-x/main.py"]

    refresh_on_start(config, "hyprpaper", lambda: worktree)

    text = config.own.read_text()
    assert "/home/u/wallpaper/main.py" in text and "wallpaper-x" not in text
    assert "hyprpaper" in text and "awww-daemon" not in text, "the daemon follows the backend in use"
    assert hyprland_config.saved_app_command(config) == APP


def test_an_explicit_set_up_points_the_login_at_the_running_copy(tmp_path):
    config = _config(tmp_path, "lua")
    integrate(config, startup_commands(APP, None), now=lambda: 1)
    other = ["/opt/new/python", "/opt/new/main.py"]

    integrate(config, startup_commands(other, None), now=lambda: 2)

    assert hyprland_config.saved_app_command(config) == other


def test_on_start_without_the_line_nothing_is_written(tmp_path):
    config = _config(tmp_path, "lua")

    refresh_on_start(config, None, lambda: APP)

    assert not config.own.exists()


# --- the settings group's object ----------------------------------------------------


class _Backend:
    def __init__(self, name, daemon=None):
        self.name = name
        self.daemon_command = daemon


def test_on_omarchy_nothing_is_offered_and_nothing_is_refreshed(tmp_path):
    config = _config(tmp_path, "lua")
    integration = HyprlandIntegration(_Backend("omarchy"), lambda: APP, config=lambda: config)

    status = integration.status()
    integration.refresh_on_start()

    assert not status.can_set_up and not status.can_remove
    assert "Omarchy" in status.text
    assert not config.own.exists() and config.main.read_text() == USER_LUA


def test_the_group_offers_set_up_then_remove(tmp_path):
    config = _config(tmp_path, "lua")
    real = [sys.executable, __file__]  # paths that exist: not "starts a removed copy"
    integration = HyprlandIntegration(_Backend("awww", "awww-daemon"), lambda: real, config=lambda: config, now=lambda: 7)

    assert integration.status().can_set_up
    assert "awww-daemon" in integration.describe_set_up() and config.include in integration.describe_set_up()
    assert "hyprland.lua.bak.wallpaper-changer.7" in integration.set_up()
    assert integration.status().can_remove and not integration.status().can_set_up
    integration.remove()
    assert integration.status().can_set_up


def test_without_a_config_the_group_says_so(tmp_path):
    integration = HyprlandIntegration(_Backend("swaybg"), lambda: APP, config=lambda: None)

    assert not integration.status().can_set_up
    with pytest.raises(OSError):
        integration.set_up()


def test_an_app_path_hyprlang_cant_hold_leaves_the_config_alone(tmp_path):
    config = _config(tmp_path, "conf")
    integration = HyprlandIntegration(_Backend("swaybg"), lambda: ["python", "/a#b/main.py"], config=lambda: config)

    with pytest.raises(OSError):
        integration.set_up()

    assert config.main.read_text() == USER_CONF
    assert not list(config.main.parent.glob("*.bak.*"))



def test_details_show_hyprland_the_backend_its_daemon_and_the_line(tmp_path):
    config = _config(tmp_path, "lua")
    integration = HyprlandIntegration(
        _Backend("awww", "awww-daemon"),
        lambda: APP,
        config=lambda: config,
        process_running=lambda name: name == "awww-daemon",
        hyprland_running=lambda: True,
    )

    lines = integration.details()

    assert lines[:3] == ["Hyprland: running", "Wallpaper backend in use: awww", "awww-daemon: running"]
    assert lines[3].startswith("Not set up")


def test_details_say_when_no_backend_is_available(tmp_path):
    integration = HyprlandIntegration(_Backend("none"), lambda: APP, config=lambda: None, hyprland_running=lambda: False)

    lines = integration.details()

    assert "not detected" in lines[0]
    assert "none available" in lines[1]


def test_choose_saves_only_a_change(tmp_path):
    from src.config.settings import Settings

    settings, saved = Settings(), []
    integration = HyprlandIntegration(_Backend("awww"), lambda: APP, config=lambda: None, settings=settings, save=saved.append)

    assert integration.choose("auto", "  ") is False
    assert integration.choose("swaybg", " feh {path} ") is True

    assert (settings.wallpaper_backend, settings.wallpaper_command) == ("swaybg", "feh {path}")
    assert saved == [settings]


def test_a_process_is_found_by_its_name(tmp_path):
    import os

    proc = tmp_path / "proc"
    (proc / "12").mkdir(parents=True)
    (proc / "12" / "comm").write_text("awww-daemon\n")
    (proc / "self").mkdir()

    assert hyprland_config.process_running_by_name("awww-daemon", proc)
    assert not hyprland_config.process_running_by_name("hyprpaper", proc)
    assert os.getuid() >= 0



def test_a_login_pointing_at_a_removed_copy_offers_set_up_again(tmp_path):
    config = _config(tmp_path, "lua")
    here = [str(tmp_path / "python"), str(tmp_path / "main.py")]
    for path in here:
        open(path, "w").close()
    integrate(config, startup_commands(["/gone/worktree/python", "/gone/worktree/main.py"], None), now=lambda: 1)
    integration = HyprlandIntegration(_Backend("awww"), lambda: here, config=lambda: config, now=lambda: 2)

    status = integration.status()
    assert status.can_set_up and status.can_remove
    assert "/gone/worktree/python" in status.text

    integration.set_up()

    assert hyprland_config.saved_app_command(config) == here
    assert not integration.status().can_set_up
    assert config.main.read_text().count(config.include) == 1



@pytest.mark.parametrize(
    "command, error",
    [
        ("", None),
        ("sh -c true {path}", None),
        ("setter '{path}", "can't be split"),
        ("no-such-setter-here {path}", "not installed"),
    ],
)
def test_a_wallpaper_command_is_checked_on_save(command, error):
    found = HyprlandIntegration.command_error(command)

    if error is None:
        assert found is None
    else:
        assert error in found
