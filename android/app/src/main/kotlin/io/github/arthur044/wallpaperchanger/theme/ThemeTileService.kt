package io.github.arthur044.wallpaperchanger.theme

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.WallpaperApp
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.lyrics.shareTarget
import io.github.arthur044.wallpaperchanger.core.theme.PinnedTheme
import io.github.arthur044.wallpaperchanger.core.theme.ThemeTileAction
import io.github.arthur044.wallpaperchanger.core.theme.ThemeTileState
import io.github.arthur044.wallpaperchanger.core.theme.themeTileAction
import io.github.arthur044.wallpaperchanger.core.theme.themeTileState
import io.github.arthur044.wallpaperchanger.sync.openApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Quick Settings tile for the pinned theme (Android only): pins the track on
 * the wallpaper, or clears the pinned theme. Every change goes through
 * PinnedThemeRepository, as from the main screen.
 */
class ThemeTileService : TileService() {
    private val container get() = (application as WallpaperApp).container
    private var listening: Job? = null

    override fun onStartListening() {
        listening = container.appScope.launch(Dispatchers.Main) {
            combine(container.pinnedTheme.theme, container.syncEngine.status, container.syncEngine.onScreen) { theme, status, onScreen ->
                theme to shareTarget(status, onScreen)
            }.collect { (theme, target) -> show(theme, target) }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
    }

    override fun onClick() {
        // A locked phone asks for the unlock first: the theme is the user's own choice.
        if (isLocked) unlockAndRun(::act) else act()
    }

    private fun act() {
        val target = shareTarget(container.syncEngine.status.value, container.syncEngine.onScreen.value)
        when (val action = themeTileAction(container.pinnedTheme.theme.value, target)) {
            ThemeTileAction.Clear -> container.appScope.launch { container.pinnedTheme.clear() }
            is ThemeTileAction.Pin -> container.appScope.launch {
                val result = container.pinnedTheme.pin(action.track)
                if (result !is PinResult.Pinned) Log.w(TAG, "Pin from the tile: $result")
            }
            // Status still Starting (the process was born for this tap): the app knows more.
            ThemeTileAction.OpenApp -> openApp()
        }
    }

    private fun show(theme: PinnedTheme?, target: NowPlaying?) {
        val tile = qsTile ?: return
        tile.state = when (themeTileState(theme, target)) {
            ThemeTileState.ACTIVE -> Tile.STATE_ACTIVE
            ThemeTileState.INACTIVE -> Tile.STATE_INACTIVE
            ThemeTileState.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = theme?.trackName ?: getString(R.string.theme_tile_none)
        }
        tile.updateTile()
    }

    private companion object {
        const val TAG = "ThemeTileService"
    }
}
