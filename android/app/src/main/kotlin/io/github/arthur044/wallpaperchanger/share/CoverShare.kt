package io.github.arthur044.wallpaperchanger.share

import android.graphics.Bitmap
import android.util.Log
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.share.coverShareLayout
import io.github.arthur044.wallpaperchanger.core.share.coverShareSettings
import io.github.arthur044.wallpaperchanger.render.WallpaperComposer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Share cover" images: the track on the wallpaper, story or square, drawn
 * whole on the desktop's share layout (coverShareLayout). Never from or into
 * the base cache, and no Web API call. Saved as the one share file, like the
 * lyrics image.
 */
class CoverShare(
    private val composer: WallpaperComposer,
    private val files: ShareFiles,
    private val settings: suspend () -> Settings,
    val format: ShareFormat = ShareFormat.JPEG,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * @throws io.github.arthur044.wallpaperchanger.core.sync.TrackNotDrawableException if it has no album or art.
     * @throws io.github.arthur044.wallpaperchanger.core.spotify.TransientNetworkException if the art download fails.
     */
    suspend fun draw(nowPlaying: NowPlaying, coverFormat: CoverFormat, style: CoverStyle): Bitmap {
        val started = System.nanoTime()
        val drawn = coverShareSettings(settings(), style)
        return composer.drawUncached(nowPlaying, coverShareLayout(coverFormat, drawn), drawn)
            .also { Log.d(TAG, "$coverFormat ($style) drawn in ${(System.nanoTime() - started) / 1_000_000} ms") }
    }

    suspend fun save(image: Bitmap): File = withContext(io) { files.write(image, format, ShareFiles.COVER_PREFIX) }

    private companion object {
        const val TAG = "CoverShare"
    }
}
