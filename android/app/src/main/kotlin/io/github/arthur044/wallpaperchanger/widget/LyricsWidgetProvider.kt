package io.github.arthur044.wallpaperchanger.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.util.Log
import io.github.arthur044.wallpaperchanger.WallpaperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The launcher asks for the lyrics widget (added, restored). updatePeriodMillis
 * is 0: LyricsWidgets.follow redraws it on each line change. goAsync keeps the
 * process up until follow has drawn it (at most a few seconds), as
 * ThemeWidgetProvider does.
 */
class LyricsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val container = (context.applicationContext as WallpaperApp).container
        val pending = goAsync()
        container.appScope.launch {
            try {
                container.lyricsWidgets.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not refresh the lyrics widget", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "LyricsWidgetProvider"
    }
}
