"""The OS-specific pieces main.py wires together, picked once by platform.
Each pair has the same interface; Windows keeps exactly what it had."""

import sys

if sys.platform == "win32":
    from src.os_integration.smtc import SmtcWatcher as MediaWatcher
    from src.os_integration.wallpaper_backend import WindowsBackend

    def wallpaper_backends(choice: str, command: str = ""):
        """The candidates detect_backend picks from, in order. Windows has one;
        `wallpaper_backend` and `wallpaper_command` are for Linux."""
        return [WindowsBackend()]

    # pystray draws the icon itself.
    tray_icon_factory = None
else:
    from src.os_integration.mpris import MprisWatcher as MediaWatcher
    from src.os_integration.hyprland_wallpaper import linux_backends as wallpaper_backends
    from src.os_integration.qt_tray import QtTrayIcon as tray_icon_factory

__all__ = ["MediaWatcher", "wallpaper_backends", "tray_icon_factory"]
