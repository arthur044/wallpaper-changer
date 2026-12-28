package io.github.arthur044.wallpaperchanger.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.util.Log
import io.github.arthur044.wallpaperchanger.WallpaperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The launcher asks for the pinned theme widget (added, restored, resized
 * launcher state). updatePeriodMillis is 0: theme changes reach the widget
 * through ThemeWidgets.follow, not through this.
 */
class ThemeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val container = (context.applicationContext as WallpaperApp).container
        val pending = goAsync()
        container.appScope.launch {
            try {
                container.themeWidgets.update(appWidgetIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not draw the theme widget", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "ThemeWidgetProvider"
    }
}
