class WallpaperUnavailable(OSError):
    """This system can't take a wallpaper from us (e.g. Linux without Omarchy,
    or Windows refusing the change). The art and the drawing were fine, so the
    poller must neither forget the song nor draw it again every cycle: it logs
    once and keeps going. An OSError, so callers that catch OSError still do."""
