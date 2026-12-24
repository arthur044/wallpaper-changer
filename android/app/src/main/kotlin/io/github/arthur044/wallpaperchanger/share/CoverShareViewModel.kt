package io.github.arthur044.wallpaperchanger.share

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.arthur044.wallpaperchanger.WallpaperApp
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import io.github.arthur044.wallpaperchanger.core.config.Settings
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The "share cover" screen's state, per activity (rotation keeps the image).
 * The logic is [CoverShareModel]; this ties it to the app's settings, where
 * the format, the style and the custom look are kept.
 */
class CoverShareViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as WallpaperApp).container
    private val model = CoverShareModel(
        scope = viewModelScope,
        draw = container.coverShare::draw,
        save = container.coverShare::save,
    )

    val state: StateFlow<CoverUiState> = model.state

    fun open(nowPlaying: NowPlaying) {
        viewModelScope.launch {
            val settings = container.settings.settings.first()
            model.open(nowPlaying, settings.shareFormat, settings.shareStyle)
        }
    }

    fun choose(format: CoverFormat, style: CoverStyle) {
        model.choose(format, style)
        // The app scope: the write finishes even if the screen goes away.
        container.appScope.launch { container.settings.update { it.copy(shareFormat = format, shareStyle = style) } }
    }

    /** A custom-look change: saved first, then drawn with it. */
    fun changeLook(change: (Settings) -> Settings) {
        viewModelScope.launch {
            // Written in the app scope, so it finishes even if the screen goes away.
            container.appScope.launch { container.settings.update(change) }.join()
            model.redraw()
        }
    }

    fun share() = model.share()

    fun onShareSheetShown() = model.onShareSheetShown()

    fun onShareSheetFailed() = model.onShareSheetFailed()

    fun close() = model.close()
}
