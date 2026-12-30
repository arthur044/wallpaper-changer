import signal
import subprocess
import sys
from types import SimpleNamespace

import pytest

from src.config import paths
from src.config.settings import Settings
from src.os_integration import hyprland_wallpaper, omarchy_wallpaper
from src.os_integration.hyprland_wallpaper import AwwwBackend, CommandBackend, HyprpaperBackend, SwaybgBackend, linux_backends
from src.os_integration.wallpaper_backend import OmarchyBackend, detect_backend
from src.os_integration.wallpaper_unavailable import WallpaperUnavailable

pytestmark = pytest.mark.skipif(sys.platform == "win32", reason="Linux backends")


@pytest.fixture(autouse=True)
def home(monkeypatch, tmp_path):
    home = tmp_path / "home"
    monkeypatch.setattr(paths.Path, "home", lambda: home)
    monkeypatch.setattr(paths.sys, "platform", "linux")
    monkeypatch.delenv("XDG_STATE_HOME", raising=False)
    monkeypatch.setenv("WAYLAND_DISPLAY", "wayland-1")
    monkeypatch.setenv("HYPRLAND_INSTANCE_SIGNATURE", "abc")
    monkeypatch.setattr(omarchy_wallpaper, "_replaced_at", {})
    return home


class Run:
    """subprocess.run, faked: answers each call with the next of [answers]
    (returncode, stdout), the last one repeating."""

    def __init__(self, *answers):
        self.calls = []
        self.answers = list(answers) or [(0, "ok")]

    def __call__(self, command, **kwargs):
        self.calls.append(command)
        code, out = self.answers.pop(0) if len(self.answers) > 1 else self.answers[0]
        return SimpleNamespace(returncode=code, stdout=out, stderr="")


class Popen:
    def __init__(self, exits=None):
        self.calls = []
        self.exits = exits
        self.next_pid = 100

    def __call__(self, command, **kwargs):
        self.calls.append((command, kwargs))
        self.next_pid += 1
        return SimpleNamespace(pid=self.next_pid, returncode=self.exits, poll=lambda: self.exits)


def _which(*present):
    return lambda name: f"/usr/bin/{name}" if name in present else None


def _drawn(backend):
    path = backend.next_output_path()
    path.write_bytes(b"png")
    return path


# --- choice -------------------------------------------------------------------------


def test_auto_tries_omarchy_first_then_the_hyprland_tools_in_order():
    names = [backend.name for backend in linux_backends("auto")]

    assert names == ["omarchy", "awww", "hyprpaper", "swaybg"]


@pytest.mark.parametrize("choice, name", [("awww", "awww"), ("swww", "awww"), ("hyprpaper", "hyprpaper"), ("swaybg", "swaybg"), ("omarchy", "omarchy")])
def test_an_explicit_choice_is_the_only_candidate_and_wins_over_omarchy(home, choice, name):
    (home / ".local" / "state" / "omarchy" / "current").mkdir(parents=True)  # Omarchy is here

    candidates = list(linux_backends(choice))

    assert [backend.name for backend in candidates] == [name]


def test_an_unknown_choice_in_the_config_falls_back_to_auto():
    assert Settings.from_dict({"wallpaper_backend": "feh"}).wallpaper_backend == "auto"
    assert Settings.from_dict({"wallpaper_backend": "swaybg"}).wallpaper_backend == "swaybg"


def test_with_omarchy_auto_keeps_omarchy(home):
    (home / ".local" / "state" / "omarchy" / "current").mkdir(parents=True)

    assert isinstance(detect_backend(linux_backends("auto")), OmarchyBackend)


# --- awww / swww --------------------------------------------------------------------


def test_awww_is_preferred_over_the_old_swww_name():
    run = Run()
    backend = AwwwBackend(which=_which("awww", "swww"), run=run, popen=Popen(), sleep=lambda s: None)

    backend.apply(_drawn(backend), smooth=False)

    assert run.calls[0][:2] == ["awww", "img"]


def test_swww_is_used_where_only_the_old_name_is_packaged():
    run = Run()
    backend = AwwwBackend(which=_which("swww"), run=run, popen=Popen(), sleep=lambda s: None)

    assert backend.available()
    backend.apply(_drawn(backend), smooth=False)

    assert run.calls[0][:2] == ["swww", "img"]


@pytest.mark.parametrize("smooth, tail", [(False, ["--transition-type", "none"]), (True, ["--transition-type", "fade", "--transition-duration", "0.4"])])
def test_awww_fades_only_when_smooth(smooth, tail):
    run = Run()
    backend = AwwwBackend(which=_which("awww"), run=run, popen=Popen(), sleep=lambda s: None)
    path = _drawn(backend)

    backend.apply(path, smooth=smooth)

    assert run.calls[0] == ["awww", "img", str(path.resolve()), *tail]


def test_awww_starts_its_daemon_once_when_it_isnt_answering():
    run = Run((1, "daemon not running"), (0, ""), (0, ""))  # img fails, query answers, img works
    popen = Popen()
    backend = AwwwBackend(which=_which("awww"), run=run, popen=popen, sleep=lambda s: None)

    backend.apply(_drawn(backend), smooth=False)

    assert [call[0] for call in popen.calls] == [["awww-daemon"]]
    assert popen.calls[0][1]["start_new_session"] is True, "outlives the app: the wallpaper stays"
    assert [command[1] for command in run.calls] == ["img", "query", "img"]


def test_awww_that_keeps_failing_raises_wallpaper_unavailable_and_starts_the_daemon_only_once():
    popen = Popen()
    backend = AwwwBackend(which=_which("awww"), run=Run((1, "no")), popen=popen, sleep=lambda s: None)

    for _ in range(2):
        with pytest.raises(WallpaperUnavailable, match="awww img failed"):
            backend.apply(_drawn(backend), smooth=False)

    assert len(popen.calls) == 1


def test_awww_daemon_that_dies_after_working_is_started_again():
    # Started, worked, then killed (or Hyprland restarted without the app):
    # the wallpaper must not freeze until the app restarts.
    run = Run((1, "no daemon"), (0, ""), (0, ""), (1, "daemon gone"), (0, ""), (0, ""))
    popen = Popen()
    backend = AwwwBackend(which=_which("awww"), run=run, popen=popen, sleep=lambda s: None)

    backend.apply(_drawn(backend), smooth=False)
    backend.apply(_drawn(backend), smooth=False)

    assert [call[0] for call in popen.calls] == [["awww-daemon"], ["awww-daemon"]]


def test_without_wayland_awww_is_not_available(monkeypatch):
    monkeypatch.delenv("WAYLAND_DISPLAY")

    assert not AwwwBackend(which=_which("awww")).available()


def test_a_missing_file_is_a_plain_oserror_not_unavailable(tmp_path):
    # A real render failure: the poller may forget the song once for it.
    backend = AwwwBackend(which=_which("awww"), run=Run(), popen=Popen())

    with pytest.raises(OSError) as raised:
        backend.apply(tmp_path / "nowhere.png", smooth=False)
    assert not isinstance(raised.value, WallpaperUnavailable)


# --- hyprpaper ----------------------------------------------------------------------


def test_hyprpaper_sets_every_monitor_and_unloads_what_is_unused():
    run = Run()
    backend = HyprpaperBackend(which=_which("hyprpaper", "hyprctl"), run=run, popen=Popen(), monitor_names=lambda: ["DP-1", "HDMI-A-1"])
    path = _drawn(backend)
    absolute = str(path.resolve())

    backend.apply(path, smooth=True)

    assert run.calls == [
        ["hyprctl", "hyprpaper", "preload", absolute],
        ["hyprctl", "hyprpaper", "wallpaper", f"DP-1,{absolute}"],
        ["hyprctl", "hyprpaper", "wallpaper", f"HDMI-A-1,{absolute}"],
        ["hyprctl", "hyprpaper", "unload", "unused"],
    ]


def test_hyprpaper_0_8_without_preload_still_sets_the_wallpaper():
    run = Run((1, "unknown request"), (0, "ok"))  # preload is gone in 0.8
    backend = HyprpaperBackend(which=_which("hyprpaper", "hyprctl"), run=run, popen=Popen(), monitor_names=lambda: ["DP-1"])

    backend.apply(_drawn(backend), smooth=False)

    assert run.calls[1][2] == "wallpaper"


def test_hyprpaper_is_started_once_when_it_isnt_answering():
    run = Run((0, ""), (0, "Couldn't connect to hyprpaper"), (0, "ok"))
    popen = Popen()
    backend = HyprpaperBackend(which=_which("hyprpaper", "hyprctl"), run=run, popen=popen, sleep=lambda s: None, monitor_names=lambda: ["DP-1"])

    backend.apply(_drawn(backend), smooth=False)

    assert [call[0] for call in popen.calls] == [["hyprpaper"]]


def test_hyprpaper_that_dies_after_working_is_started_again():
    run = Run(
        (0, ""), (0, "Couldn't connect"), (0, ""), (0, "ok"), (0, ""),  # first: started, then works
        (0, ""), (0, "Couldn't connect"), (0, ""), (0, "ok"), (0, ""),  # gone again: started again
    )
    popen = Popen()
    backend = HyprpaperBackend(which=_which("hyprpaper", "hyprctl"), run=run, popen=popen, sleep=lambda s: None, monitor_names=lambda: ["DP-1"])

    backend.apply(_drawn(backend), smooth=False)
    backend.apply(_drawn(backend), smooth=False)

    assert [call[0] for call in popen.calls] == [["hyprpaper"], ["hyprpaper"]]


def test_hyprpaper_with_no_monitor_raises_wallpaper_unavailable():
    backend = HyprpaperBackend(which=_which("hyprpaper", "hyprctl"), run=Run(), popen=Popen(), monitor_names=lambda: [])

    with pytest.raises(WallpaperUnavailable, match="no enabled monitor"):
        backend.apply(_drawn(backend), smooth=False)


def test_hyprpaper_skips_disabled_and_mirroring_monitors():
    monitors = '[{"name": "DP-1"}, {"name": "DP-2", "disabled": true}, {"name": "DP-3", "mirrorOf": "DP-1"}]'
    backend = HyprpaperBackend(run=Run((0, monitors)))

    assert backend._hyprctl_monitor_names() == ["DP-1"]


def test_hyprpaper_needs_hyprland(monkeypatch):
    monkeypatch.delenv("HYPRLAND_INSTANCE_SIGNATURE")

    assert not HyprpaperBackend(which=_which("hyprpaper", "hyprctl")).available()


# --- swaybg -------------------------------------------------------------------------


def test_swaybg_starts_a_new_one_and_stops_the_one_it_replaced(tmp_path, monkeypatch):
    monkeypatch.setattr(hyprland_wallpaper, "_is_swaybg", lambda pid: True)
    killed = []
    popen = Popen()
    backend = SwaybgBackend(which=_which("swaybg"), popen=popen, sleep=lambda s: None, kill=lambda pid, sig: killed.append((pid, sig)), pid_file=tmp_path / "swaybg.pid")

    first = _drawn(backend)
    backend.apply(first, smooth=False)
    backend.apply(_drawn(backend), smooth=False)

    assert popen.calls[0][0] == ["swaybg", "-i", str(first.resolve()), "-m", "fill"]
    assert killed == [(101, signal.SIGTERM)], "only the first one, after the second is up"
    assert (tmp_path / "swaybg.pid").read_text() == "102"


def test_swaybg_from_a_previous_run_is_stopped_but_never_another_programs(tmp_path, monkeypatch):
    (tmp_path / "swaybg.pid").write_text("42")
    killed = []
    backend = SwaybgBackend(which=_which("swaybg"), popen=Popen(), sleep=lambda s: None, kill=lambda pid, sig: killed.append(pid), pid_file=tmp_path / "swaybg.pid")

    monkeypatch.setattr(hyprland_wallpaper, "_is_swaybg", lambda pid: False)  # pid 42 is something else now
    backend.apply(_drawn(backend), smooth=False)
    assert killed == []


def test_swaybg_that_exits_right_away_raises_wallpaper_unavailable(tmp_path):
    backend = SwaybgBackend(which=_which("swaybg"), popen=Popen(exits=1), sleep=lambda s: None, kill=lambda *a: None, pid_file=tmp_path / "swaybg.pid")

    with pytest.raises(WallpaperUnavailable, match="exited"):
        backend.apply(_drawn(backend), smooth=False)


# --- files --------------------------------------------------------------------------


def test_old_wallpapers_go_keeping_the_current_and_the_one_before(home):
    backend = AwwwBackend(which=_which("awww"), run=Run(), popen=Popen(), sleep=lambda s: None)
    files = []
    for _ in range(4):
        files.append(_drawn(backend))
        backend.apply(files[-1], smooth=False)

    left = sorted(path.name for path in files[0].parent.glob("wallpaper_*.png"))
    assert left == sorted(path.name for path in files[-2:])
    assert backend.pinned_paths() >= {files[-1].resolve(), files[-2].resolve()}


def test_the_file_omarchys_link_points_to_is_never_removed(home):
    # Omarchy here too, but awww chosen: Omarchy's lock screen still reads its link.
    link_dir = home / ".local" / "state" / "omarchy" / "current"
    link_dir.mkdir(parents=True)
    backend = AwwwBackend(which=_which("awww"), run=Run(), popen=Popen(), sleep=lambda s: None)
    theirs = _drawn(backend)
    (link_dir / "background").symlink_to(theirs)

    for _ in range(3):
        backend.apply(_drawn(backend), smooth=False)

    assert theirs.exists()


def test_a_timeout_is_a_failure_not_a_crash():
    def run(command, **kwargs):
        raise subprocess.TimeoutExpired(command, 10)

    backend = AwwwBackend(which=_which("awww"), run=run, popen=Popen(), sleep=lambda s: None)

    with pytest.raises(WallpaperUnavailable):
        backend.apply(_drawn(backend), smooth=False)


def test_what_hyprland_starts_at_login_for_each_backend():
    assert AwwwBackend(which=_which("awww")).daemon_command == "awww-daemon"
    assert AwwwBackend(which=_which("swww")).daemon_command == "swww-daemon"
    assert HyprpaperBackend().daemon_command == "hyprpaper"
    assert getattr(SwaybgBackend(), "daemon_command", None) is None, "the app starts swaybg itself"



# --- wallpaper_command ------------------------------------------------------------


def test_a_wallpaper_command_is_the_only_candidate_even_over_omarchy_and_a_fixed_backend(home):
    (home / ".local" / "state" / "omarchy" / "current").mkdir(parents=True)

    candidates = list(linux_backends("swaybg", "gsettings set org.gnome.desktop.background picture-uri file://{path}"))

    assert [backend.name for backend in candidates] == ["command"]


def test_a_blank_wallpaper_command_is_ignored():
    assert [backend.name for backend in linux_backends("auto", "   ")][0] == "omarchy"


def test_the_command_runs_without_a_shell_with_path_in_place(tmp_path):
    run = Run((0, ""))
    backend = CommandBackend("feh --bg-fill '{path}' --no-fehbg", run=run)
    path = _drawn(backend)

    backend.apply(path, smooth=False)

    assert run.calls == [["feh", "--bg-fill", str(path.resolve()), "--no-fehbg"]]


def test_without_path_in_the_command_the_file_goes_last():
    assert CommandBackend("swaybg -m fill -i").argv(hyprland_wallpaper.Path("/x/w.png")) == ["swaybg", "-m", "fill", "-i", "/x/w.png"]


def test_shell_syntax_is_not_run_by_a_shell():
    # "; rm" stays an argument: there is no shell to split on it.
    assert CommandBackend("setter {path}; rm -rf ~").argv(hyprland_wallpaper.Path("/w.png")) == ["setter", "/w.png;", "rm", "-rf", "~"]


@pytest.mark.parametrize("answer, error", [((1, "nope"), "failed \\(1\\)"), (None, "could not run")])
def test_a_failing_command_raises_wallpaper_unavailable(answer, error):
    if answer is None:
        def run(command, **kwargs):
            raise FileNotFoundError("no such setter")
    else:
        run = Run(answer)
    backend = CommandBackend("setter {path}", run=run)

    with pytest.raises(WallpaperUnavailable, match=error):
        backend.apply(_drawn(backend), smooth=False)


def test_an_unreadable_command_raises_wallpaper_unavailable():
    with pytest.raises(WallpaperUnavailable, match="can't be read"):
        CommandBackend("setter '{path}").argv(hyprland_wallpaper.Path("/w.png"))


def test_the_command_setting_must_be_text():
    assert Settings.from_dict({"wallpaper_command": 3}).wallpaper_command == ""
    assert Settings.from_dict({"wallpaper_command": "x {path}"}).wallpaper_command == "x {path}"
