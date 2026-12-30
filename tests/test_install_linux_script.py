"""scripts/install-linux.sh with fake package managers: what it suggests on
each distribution. Never with the real ones, and never past the package
check (--no-venv --no-autostart)."""

import shutil
import subprocess
import sys
from pathlib import Path

import pytest

pytestmark = pytest.mark.skipif(sys.platform == "win32" or shutil.which("bash") is None, reason="bash script, Linux")

SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "install-linux.sh"

# Each fake tool answers 0 for the packages listed in $KNOWN / $INSTALLED.
_KNOWN = '#!/bin/sh\nfor a in "$@"; do case " $KNOWN " in *" $a "*) exit 0;; esac; done; exit 1\n'
_INSTALLED = '#!/bin/sh\nfor a in "$@"; do case " $INSTALLED " in *" $a "*) exit 0;; esac; done; exit 1\n'
_DPKG = (
    '#!/bin/sh\nfor a in "$@"; do case " $INSTALLED " in *" $a "*) printf "install ok installed"; exit 0;; esac; done; exit 1\n'
)
_PYTHON_OK = "#!/bin/sh\nexit 0\n"
_PYTHON_OLD = '#!/bin/sh\n[ "$1" = "-V" ] && echo "Python 3.10.12"\nexit 1\n'


def _run(tmp_path, os_id, known="", installed="", like="", python=_PYTHON_OK, omarchy=False):
    bin_dir = tmp_path / "bin"
    bin_dir.mkdir(exist_ok=True)
    tools = {
        "pacman": "#!/bin/sh\ncase \"$1\" in -Si) shift; exec \"$0\"-known \"$@\";; -Q) shift; exec \"$0\"-installed \"$@\";; esac; exit 1\n",
        "pacman-known": _KNOWN,
        "pacman-installed": _INSTALLED,
        "dnf": '#!/bin/sh\nshift 2; exec "$(dirname "$0")/pacman-known" "$@"\n',
        "rpm": '#!/bin/sh\nshift; exec "$(dirname "$0")/pacman-installed" "$@"\n',
        "apt-cache": '#!/bin/sh\nshift; exec "$(dirname "$0")/pacman-known" "$@"\n',
        "dpkg-query": '#!/bin/sh\nshift 2; exec "$(dirname "$0")/dpkg-real" "$@"\n',
        "dpkg-real": _DPKG,
        "python3": python,
    }
    if omarchy:
        tools["omarchy-shell"] = "#!/bin/sh\nexit 0\n"
    for name, body in tools.items():
        path = bin_dir / name
        path.write_text(body)
        path.chmod(0o755)
    release = tmp_path / "os-release"
    release.write_text(f'ID={os_id}\nID_LIKE="{like}"\n')
    # Only the fakes and the few real tools the script uses: no real package
    # manager, and no omarchy-shell unless faked (Omarchy puts it in /usr/bin).
    for tool in ("sh", "bash", "sed", "grep", "dirname", "cat"):
        link = bin_dir / tool
        if not link.exists():
            link.symlink_to(shutil.which(tool))
    env = {
        "PATH": str(bin_dir),
        "WALLPAPER_OS_RELEASE": str(release),
        "KNOWN": known,
        "INSTALLED": installed,
        "HOME": str(tmp_path),
    }
    return subprocess.run(
        ["bash", str(SCRIPT), "--no-venv", "--no-autostart"], capture_output=True, text=True, env=env, timeout=30
    )


ARCH_ALL = "hyprland awww swww hyprpaper hyprlock gnome-keyring python tk fontconfig wl-clipboard xdg-user-dirs git libxkbcommon mesa"


def test_arch_suggests_one_pacman_line_and_stops_without_running_it(tmp_path):
    result = _run(tmp_path, "arch", known=ARCH_ALL, installed="python git")

    assert result.returncode == 2
    line = next(l for l in result.stdout.splitlines() if l.strip().startswith("sudo "))
    assert line.split()[:4] == ["sudo", "pacman", "-S", "--needed"]
    packages = line.split()[4:]
    assert "awww" in packages and "swww" not in packages and "hyprpaper" not in packages, "one wallpaper daemon: awww first"
    assert "python" not in packages and "git" not in packages, "already installed"


def test_an_installed_hyprpaper_is_enough_for_the_wallpaper_daemon(tmp_path):
    result = _run(tmp_path, "arch", known=ARCH_ALL, installed="hyprpaper")

    assert "awww" not in result.stdout


def test_with_everything_installed_it_goes_on(tmp_path):
    result = _run(tmp_path, "arch", known=ARCH_ALL, installed=ARCH_ALL)

    assert result.returncode == 0, result.stderr
    assert "System packages: done." in result.stdout
    assert "Set up Hyprland..." in result.stdout


def test_ubuntu_without_hyprland_in_its_repositories_says_so(tmp_path):
    known = "awww swww hyprpaper hyprlock gnome-keyring python3 python3-venv python3-tk fontconfig wl-clipboard xdg-user-dirs git libxkbcommon0 libegl1"
    result = _run(tmp_path, "ubuntu", like="debian", known=known)

    assert "Not in your distribution's repositories" in result.stdout
    assert "  hyprland" in result.stdout.splitlines()
    assert "sudo apt install" in result.stdout and "python3-venv" in result.stdout


def test_fedora_uses_dnf_and_its_package_names(tmp_path):
    known = "hyprland swww hyprpaper hyprlock gnome-keyring python3 python3-tkinter fontconfig wl-clipboard xdg-user-dirs git libxkbcommon mesa-libEGL"
    result = _run(tmp_path, "fedora", known=known)

    line = next(l for l in result.stdout.splitlines() if "sudo dnf install" in l)
    assert "swww" in line and "python3-tkinter" in line and "hyprpaper" not in line


def test_on_omarchy_no_wallpaper_daemon_nor_hyprlock_is_asked(tmp_path):
    result = _run(tmp_path, "arch", known=ARCH_ALL, installed="", omarchy=True)

    line = next(l for l in result.stdout.splitlines() if l.strip().startswith("sudo "))
    assert "awww" not in line and "hyprlock" not in line and "hyprland" in line


def test_an_unknown_distribution_is_refused(tmp_path):
    result = _run(tmp_path, "gentoo")

    assert result.returncode == 1
    assert "Arch, Fedora and Debian/Ubuntu" in result.stderr


def test_python_older_than_3_11_is_refused(tmp_path):
    result = _run(tmp_path, "arch", known=ARCH_ALL, installed=ARCH_ALL, python=_PYTHON_OLD)

    assert result.returncode == 1
    assert "3.11" in result.stderr


def test_the_script_never_calls_sudo(tmp_path):
    text = SCRIPT.read_text()

    code = [line for line in text.splitlines() if not line.lstrip().startswith("#")]
    assert not any(line.lstrip().startswith("sudo ") for line in code)


def test_done_says_except_when_something_is_not_shipped(tmp_path):
    installed = ARCH_ALL.replace("hyprland ", "")
    result = _run(tmp_path, "arch", known=installed, installed=installed)

    assert result.returncode == 0
    assert "  hyprland" in result.stdout.splitlines()
    assert "System packages: done, except the ones listed above." in result.stdout


def test_the_script_is_committed_executable():
    # A clone gets the mode from git, not from this checkout.
    staged = subprocess.run(
        ["git", "ls-files", "-s", str(SCRIPT)], capture_output=True, text=True, cwd=SCRIPT.parent
    ).stdout
    assert staged.startswith("100755"), staged
