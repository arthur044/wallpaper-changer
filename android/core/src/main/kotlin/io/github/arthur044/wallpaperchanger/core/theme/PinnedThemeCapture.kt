package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.cache.AlbumArtStore
import io.github.arthur044.wallpaperchanger.core.cache.AlbumColors
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import io.github.arthur044.wallpaperchanger.core.spotify.ArtSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An album's background color and accent palette, as the wallpaper works them out. */
data class ThemeColors(val dominant: Rgb, val accents: List<Rgb>)

/**
 * Takes the theme from a track: the official cover and its colors, frozen.
 *
 * The cover is the one the wallpaper keeps in [artStore]. If it is no longer
 * there (evicted, or damaged), it is downloaded again from Spotify's CDN by
 * [art], as a new album would be, and kept. The media session's thumbnail is
 * never used, and no Web API call is made.
 *
 * [colorsOf] is the wallpaper's own color pass, fed the album's stored colors
 * so ColorThief runs only for what is missing; it answers null for bytes that
 * are not an image.
 */
class PinnedThemeCapture(
    private val artStore: AlbumArtStore,
    private val art: ArtSource,
    private val colorsOf: suspend (art: ByteArray, stored: AlbumColors) -> ThemeColors?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * The theme for [track], or null when it has no album or cover URL, or its
     * cover is not an image.
     *
     * @throws io.github.arthur044.wallpaperchanger.core.spotify.TransientNetworkException
     *   if the cover had to be downloaded and the download failed.
     */
    suspend fun capture(track: NowPlaying): PinnedTheme? {
        if (!canPinTheme(track)) return null
        val albumId = track.albumId ?: return null
        val artUrl = track.artUrl ?: return null

        val stored = withContext(io) { artStore.get(albumId) }
        if (stored != null) {
            colorsFor(albumId, stored)?.let { return themeOf(track, stored, it) }
            // Stored bytes that are no image (damaged): once more from the CDN.
            withContext(io) { artStore.discard(albumId) }
        }

        val downloaded = art.download(artUrl)
        withContext(io) { artStore.put(albumId, downloaded) }
        val colors = colorsFor(albumId, downloaded)
        if (colors == null) {
            withContext(io) { artStore.discard(albumId) } // not an image: keep nothing
            return null
        }
        return themeOf(track, downloaded, colors)
    }

    private suspend fun colorsFor(albumId: String, bytes: ByteArray): ThemeColors? {
        val stored = withContext(io) { artStore.colors(albumId) }
        return colorsOf(bytes, stored)
    }

    private fun themeOf(track: NowPlaying, bytes: ByteArray, colors: ThemeColors): PinnedTheme? =
        pinnedThemeFrom(track, bytes, colors.dominant, colors.accents, clock())
}
