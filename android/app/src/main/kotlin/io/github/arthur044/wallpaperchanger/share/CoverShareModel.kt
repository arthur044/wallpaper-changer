package io.github.arthur044.wallpaperchanger.share

import android.graphics.Bitmap
import android.util.Log
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class CoverUiState(
    val open: Boolean = false,
    val nowPlaying: NowPlaying? = null,
    val format: CoverFormat = CoverFormat.STORY,
    val style: CoverStyle = CoverStyle.WALLPAPER,
    val preview: Bitmap? = null,
    /** A preview for the current choices is being drawn. */
    val drawing: Boolean = false,
    /** The image could not be drawn (no art, no network, out of memory). */
    val failed: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val shareSheetFailed: Boolean = false,
    /** Saved and waiting for the share sheet; handed over once. */
    val shareFile: File? = null,
) {
    /** The preview on screen is for the current choices: it is what Share sends. */
    val canShare: Boolean get() = preview != null && !drawing && !saving
}

/**
 * The "share cover" screen's logic, bound to the track it was opened for.
 * [draw] makes the image for a format and style (reading the share_*
 * settings as they are then); [save] writes it as the share file.
 */
class CoverShareModel(
    private val scope: CoroutineScope,
    private val draw: suspend (NowPlaying, CoverFormat, CoverStyle) -> Bitmap,
    private val save: suspend (Bitmap) -> File,
    private val redrawDelayMs: Long = REDRAW_DEBOUNCE_MS,
) {
    private val mutableState = MutableStateFlow(CoverUiState())
    val state: StateFlow<CoverUiState> = mutableState.asStateFlow()

    private var drawJob: Job? = null
    private var saveJob: Job? = null

    fun open(nowPlaying: NowPlaying, format: CoverFormat, style: CoverStyle) {
        if (mutableState.value.open) return
        mutableState.value = CoverUiState(open = true, nowPlaying = nowPlaying, format = format, style = style)
        redraw(immediately = true)
    }

    /** A new format or style; the caller saves it in the settings. */
    fun choose(format: CoverFormat, style: CoverStyle) {
        val state = mutableState.value
        if (!state.open || (state.format == format && state.style == style)) return
        mutableState.update { it.copy(format = format, style = style) }
        redraw()
    }

    /** Draws again with the share_* settings as they are now (a custom control changed). */
    fun redraw(immediately: Boolean = false) {
        val state = mutableState.value
        val nowPlaying = state.nowPlaying ?: return
        drawJob?.cancel()
        mutableState.update { it.copy(drawing = true, failed = false, saveFailed = false, shareSheetFailed = false) }
        val format = state.format
        val style = state.style
        drawJob = scope.launch {
            if (!immediately) delay(redrawDelayMs) // changes in a row draw once
            val image = try {
                draw(nowPlaying, format, style)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
                return@launch
            } catch (e: OutOfMemoryError) {
                failed(e)
                return@launch
            }
            mutableState.update { it.copy(preview = image, drawing = false) }
        }
    }

    private fun failed(e: Throwable) {
        Log.w(TAG, "Could not draw the cover image", e)
        mutableState.update { it.copy(preview = null, drawing = false, failed = true) }
    }

    fun share() {
        val state = mutableState.value
        val image = state.preview ?: return
        if (!state.canShare) return
        mutableState.update { it.copy(saving = true, saveFailed = false, shareSheetFailed = false) }
        saveJob = scope.launch {
            try {
                val file = save(image)
                mutableState.update { it.copy(saving = false, shareFile = file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not save the cover image", e)
                mutableState.update { it.copy(saving = false, saveFailed = true) }
            }
        }
    }

    /** The share sheet has the file; don't hand it over again (rotation). */
    fun onShareSheetShown() = mutableState.update { it.copy(shareFile = null) }

    fun onShareSheetFailed() = mutableState.update { it.copy(shareFile = null, shareSheetFailed = true) }

    fun close() {
        drawJob?.cancel()
        saveJob?.cancel()
        mutableState.value = CoverUiState()
    }

    private companion object {
        const val TAG = "CoverShare"
        const val REDRAW_DEBOUNCE_MS = 150L
    }
}
