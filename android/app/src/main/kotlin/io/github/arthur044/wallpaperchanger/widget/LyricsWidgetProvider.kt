package io.github.arthur044.wallpaperchanger.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import io.github.arthur044.wallpaperchanger.WallpaperApp

/**
 * The launcher asks for the lyrics widget (added, restored). updatePeriodMillis
 * is 0: LyricsWidgets.follow redraws it on each line change.
 */
class LyricsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        (context.applicationContext as WallpaperApp).container.lyricsWidgets.requestRefresh()
    }
}
