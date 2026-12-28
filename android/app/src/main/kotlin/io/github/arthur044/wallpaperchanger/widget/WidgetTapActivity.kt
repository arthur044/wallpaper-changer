package io.github.arthur044.wallpaperchanger.widget

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.net.toUri
import io.github.arthur044.wallpaperchanger.MainActivity
import io.github.arthur044.wallpaperchanger.WallpaperApp
import io.github.arthur044.wallpaperchanger.core.theme.WidgetTap
import io.github.arthur044.wallpaperchanger.core.theme.widgetTapTargets
import io.github.arthur044.wallpaperchanger.media.SPOTIFY_PACKAGE

/**
 * A widget tap, invisible: opens the pinned track in Spotify, else Spotify,
 * else this app (widgetTapTargets), each tried only if the one before can't
 * be opened, then finishes.
 */
class WidgetTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val theme = (application as WallpaperApp).container.pinnedTheme.theme.value
        for (target in widgetTapTargets(theme)) {
            try {
                startActivity(intentFor(target))
                break
            } catch (e: ActivityNotFoundException) {
                Log.i(TAG, "Nothing opens $target, trying the next one")
            }
        }
        finish()
    }

    private fun intentFor(target: WidgetTap): Intent = when (target) {
        is WidgetTap.SpotifyTrack -> Intent(Intent.ACTION_VIEW, target.uri.toUri())
        WidgetTap.SpotifyApp -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(SPOTIFY_PACKAGE)
        WidgetTap.OpenApp -> Intent(this, MainActivity::class.java)
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private companion object {
        const val TAG = "WidgetTap"
    }
}
