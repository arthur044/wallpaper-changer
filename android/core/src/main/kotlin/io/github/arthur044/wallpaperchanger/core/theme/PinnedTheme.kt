package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.render.Rgb

/**
 * A look the user took from one track and kept: it changes only when the user
 * pins another track or clears it, never with the music. Android only.
 *
 * [art] is the official Spotify cover (from the album art cache or its CDN),
 * never the media session's thumbnail. [trackId] is a Spotify track id, or null
 * when only the local `artist::title` key was known. [dominant] and [accents]
 * are the album's colors, worked out the same way the wallpaper does.
 */
class PinnedTheme(
    val albumId: String,
    val trackId: String?,
    val trackName: String?,
    val artistName: String?,
    val albumName: String?,
    val artUrl: String,
    val dominant: Rgb,
    val accents: List<Rgb>,
    val pinnedAtMs: Long,
    val art: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is PinnedTheme &&
        albumId == other.albumId && trackId == other.trackId && trackName == other.trackName &&
        artistName == other.artistName && albumName == other.albumName && artUrl == other.artUrl &&
        dominant == other.dominant && accents == other.accents && pinnedAtMs == other.pinnedAtMs &&
        art.contentEquals(other.art)

    override fun hashCode(): Int {
        var h = albumId.hashCode()
        h = 31 * h + (trackId?.hashCode() ?: 0)
        h = 31 * h + pinnedAtMs.hashCode()
        h = 31 * h + art.contentHashCode()
        return h
    }

    override fun toString(): String =
        "PinnedTheme(albumId=$albumId, trackId=$trackId, track=$trackName, artist=$artistName, " +
            "dominant=$dominant, accents=${accents.size}, art=${art.size} B)"
}

/**
 * The theme for [track], or null when it can't be pinned: no album or no cover
 * URL (the action is then not offered), no art bytes, or no colors.
 *
 * In local mode the track id is the `artist::title` key, not a Spotify id, so
 * it is left out rather than stored as one.
 */
fun pinnedThemeFrom(
    track: NowPlaying,
    art: ByteArray,
    dominant: Rgb?,
    accents: List<Rgb>,
    nowMs: Long,
): PinnedTheme? {
    val albumId = track.albumId ?: return null
    val artUrl = track.artUrl ?: return null
    if (art.isEmpty() || dominant == null) return null
    return PinnedTheme(
        albumId = albumId,
        trackId = track.trackId?.takeUnless { LOCAL_KEY_SEPARATOR in it || it.isBlank() },
        trackName = track.trackName,
        artistName = track.artistName,
        albumName = track.albumName,
        artUrl = artUrl,
        dominant = dominant,
        accents = accents,
        pinnedAtMs = nowMs,
        art = art,
    )
}

/** Whether [track] has what pinning needs: an album and its official cover URL. */
fun canPinTheme(track: NowPlaying?): Boolean = track?.albumId != null && track.artUrl != null

private const val LOCAL_KEY_SEPARATOR = "::"
