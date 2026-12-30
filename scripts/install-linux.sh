#!/usr/bin/env bash
# Installs the desktop app on Linux with Hyprland: Arch, Fedora, Debian/Ubuntu.
#
# 1. Checks the system packages the app needs. It never runs sudo: it prints
#    the install command for what is missing and stops, so you run it and
#    then run this script again.
# 2. Creates .venv in the clone and installs requirements.txt.
# 3. Installs the XDG autostart (--install-autostart).
#
# Usage: scripts/install-linux.sh [--no-venv] [--no-autostart]
#
# A package is only suggested if the package manager knows it: what your
# distribution doesn't ship (e.g. hyprland on Ubuntu 24.04) is listed apart.
set -euo pipefail

venv=1
autostart=1
for argument in "$@"; do
  case "$argument" in
    --no-venv) venv=0 ;;
    --no-autostart) autostart=0 ;;
    -h|--help) sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown option: $argument" >&2; exit 64 ;;
  esac
done

repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
os_release="${WALLPAPER_OS_RELEASE:-/etc/os-release}"

family() {
  local id="" like=""
  if [[ -r "$os_release" ]]; then
    id="$(. "$os_release" && echo "${ID:-}")"
    like="$(. "$os_release" && echo "${ID_LIKE:-}")"
  fi
  for name in $id $like; do
    case "$name" in
      arch) echo arch; return ;;
      fedora|rhel) echo fedora; return ;;
      debian|ubuntu) echo debian; return ;;
    esac
  done
  echo unknown
}

# Alternatives are separated by "|": the first one installed wins, else the
# first one the repositories have. The wallpaper daemon: awww (swww's new
# name), then swww, then hyprpaper.
case "$(family)" in
  arch)
    install="sudo pacman -S --needed"
    wanted=(hyprland "awww|swww|hyprpaper" hyprlock gnome-keyring python tk fontconfig
            wl-clipboard xdg-user-dirs git libxkbcommon mesa)
    known() { pacman -Si "$1" >/dev/null 2>&1; }
    installed() { pacman -Q "$1" >/dev/null 2>&1; }
    ;;
  fedora)
    install="sudo dnf install"
    wanted=(hyprland "awww|swww|hyprpaper" hyprlock gnome-keyring python3 python3-tkinter
            fontconfig wl-clipboard xdg-user-dirs git libxkbcommon mesa-libEGL)
    known() { dnf -q info "$1" >/dev/null 2>&1; }
    installed() { rpm -q "$1" >/dev/null 2>&1; }
    ;;
  debian)
    install="sudo apt install"
    wanted=(hyprland "awww|swww|hyprpaper" hyprlock gnome-keyring python3 python3-venv python3-tk
            fontconfig wl-clipboard xdg-user-dirs git libxkbcommon0 libegl1)
    known() { apt-cache show "$1" >/dev/null 2>&1; }
    installed() { dpkg-query -W -f='${Status}' "$1" 2>/dev/null | grep -q "install ok installed"; }
    ;;
  *)
    echo "This script knows Arch, Fedora and Debian/Ubuntu (from $os_release)." >&2
    echo "Elsewhere, install by hand what README.md lists for Linux." >&2
    exit 1
    ;;
esac

# Omarchy draws the wallpaper and locks the screen itself: no daemon, no hyprlock.
if command -v omarchy-shell >/dev/null 2>&1; then
  kept=()
  for entry in "${wanted[@]}"; do
    case "$entry" in *awww*|hyprlock) ;; *) kept+=("$entry") ;; esac
  done
  wanted=("${kept[@]}")
fi

to_install=()
not_shipped=()
for entry in "${wanted[@]}"; do
  IFS='|' read -r -a options <<< "$entry"
  pick=""
  for option in "${options[@]}"; do
    if installed "$option"; then pick="installed"; break; fi
  done
  if [[ -z "$pick" ]]; then
    for option in "${options[@]}"; do
      if known "$option"; then pick="$option"; break; fi
    done
    if [[ -n "$pick" ]]; then
      to_install+=("$pick")
    else
      not_shipped+=("${entry//|/ or }")
    fi
  fi
done

if (( ${#not_shipped[@]} )); then
  echo "Not in your distribution's repositories (install them another way, e.g. the Hyprland wiki):"
  printf '  %s\n' "${not_shipped[@]}"
fi

if (( ${#to_install[@]} )); then
  echo "Run this, then run $0 again:"
  echo "  $install ${to_install[*]}"
  exit 2
fi
if (( ${#not_shipped[@]} )); then
  echo "System packages: done, except the ones listed above."
else
  echo "System packages: done."
fi

python="python3"
command -v "$python" >/dev/null 2>&1 || python="python"
if ! "$python" -c 'import sys; sys.exit(sys.version_info < (3, 11))' 2>/dev/null; then
  echo "The app needs Python 3.11 or newer; $python is $("$python" -V 2>&1 || echo missing)." >&2
  exit 1
fi

if (( venv )); then
  if [[ ! -x "$repo/.venv/bin/python" ]]; then
    "$python" -m venv "$repo/.venv"
  fi
  "$repo/.venv/bin/pip" install -r "$repo/requirements.txt"
  echo "Python packages: done (.venv)."
fi

if (( autostart )); then
  "$repo/.venv/bin/python" "$repo/main.py" --install-autostart
fi

echo
echo "Start it with: $repo/.venv/bin/python $repo/main.py"
if ! command -v omarchy-shell >/dev/null 2>&1; then
  cat <<EOF
Plain Hyprland doesn't run the XDG autostart: open the app's Settings,
Hyprland group, and click "Set up Hyprland..." so Hyprland starts the app and
the wallpaper daemon at login.
EOF
fi
