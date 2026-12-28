package io.github.arthur044.wallpaperchanger.theme

import android.util.Log
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.spotify.TransientNetworkException
import io.github.arthur044.wallpaperchanger.core.theme.PinnedTheme
import io.github.arthur044.wallpaperchanger.core.theme.PinnedThemeCapture
import io.github.arthur044.wallpaperchanger.core.theme.PinnedThemeStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What came of a pin request. */
sealed interface PinResult {
    data class Pinned(val theme: PinnedTheme) : PinResult

    /** No album, no cover URL, or a cover that is not an image: nothing to pin. */
    data object NotPinnable : PinResult

    /** The cover had to come from the CDN and could not be fetched now. */
    data object Offline : PinResult

    /** The theme was worked out but could not be saved. */
    data object NotSaved : PinResult
}

/**
 * The pinned theme for the whole process: [theme] is null until one is pinned,
 * and changes only through [pin] and [clear], never with the music. Read from
 * disk once at start; every change is saved before [theme] shows it.
 */
class PinnedThemeRepository(
    private val store: PinnedThemeStore,
    private val capture: PinnedThemeCapture,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val state = MutableStateFlow<PinnedTheme?>(null)
    val theme: StateFlow<PinnedTheme?> = state.asStateFlow()

    // One change at a time, and the initial load before any of them.
    private val lock = Mutex()

    init {
        scope.launch {
            lock.withLock { state.value = withContext(io) { store.load() } }
        }
    }

    suspend fun pin(track: NowPlaying): PinResult = lock.withLock {
        val theme = try {
            capture.capture(track)
        } catch (e: TransientNetworkException) {
            Log.w(TAG, "Could not download the cover for album ${track.albumId}", e)
            return@withLock PinResult.Offline
        } ?: return@withLock PinResult.NotPinnable
        if (!withContext(io) { store.save(theme) }) {
            Log.w(TAG, "Could not save the pinned theme for album ${theme.albumId}")
            // A failed save may have broken the old pair: show what disk holds now.
            state.value = withContext(io) { store.load() }
            return@withLock PinResult.NotSaved
        }
        state.value = theme
        PinResult.Pinned(theme)
    }

    suspend fun clear() = lock.withLock {
        withContext(io) { store.clear() }
        state.value = null
    }

    private companion object {
        const val TAG = "PinnedTheme"
    }
}
