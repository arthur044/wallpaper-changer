package io.github.arthur044.wallpaperchanger.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.config.WidgetBackground
import io.github.arthur044.wallpaperchanger.core.theme.PinnedTheme
import io.github.arthur044.wallpaperchanger.core.theme.WIDGET_ART_MAX_SIDE
import io.github.arthur044.wallpaperchanger.core.theme.widgetArtSampleSize
import io.github.arthur044.wallpaperchanger.core.theme.widgetColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The pinned theme home screen widgets (Android only), drawn as RemoteViews.
 * They change when the theme or its background option changes ([follow]),
 * never on a timer, and when the launcher asks ([update]).
 */
class ThemeWidgets(
    private val context: Context,
    private val theme: StateFlow<PinnedTheme?>,
    private val settings: Flow<Settings>,
) {
    /** Redraws every widget whenever the theme or the background option changes. Never returns. */
    suspend fun follow() {
        combine(theme, settings.map { it.themeWidgetBackground }.distinctUntilChanged()) { t, bg -> t to bg }
            .distinctUntilChanged()
            .collect { (t, bg) -> draw(ids(), t, bg) }
    }

    /** Redraws [ids] (all of them if null) with the current theme. */
    suspend fun update(ids: IntArray? = null) {
        draw(ids ?: ids(), theme.value, settings.first().themeWidgetBackground)
    }

    private fun ids(): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, ThemeWidgetProvider::class.java))

    private suspend fun draw(ids: IntArray, theme: PinnedTheme?, background: WidgetBackground) {
        if (ids.isEmpty()) return
        val views = withContext(Dispatchers.Default) {
            if (theme == null) emptyViews() else themeViews(theme, background)
        }
        try {
            AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
        } catch (e: RuntimeException) { // the launcher may refuse (too large, gone)
            Log.w(TAG, "Could not update the theme widget", e)
        }
    }

    private fun themeViews(theme: PinnedTheme, background: WidgetBackground): RemoteViews {
        val colors = widgetColors(theme, background)
        return RemoteViews(context.packageName, R.layout.widget_theme).apply {
            setViewVisibility(R.id.widget_content, View.VISIBLE)
            setViewVisibility(R.id.widget_empty, View.GONE)
            setImageViewBitmap(R.id.widget_background, gradient(colors.start.argb, colors.end.argb))
            val art = coverBitmap(theme.art)
            if (art != null) setImageViewBitmap(R.id.widget_art, art)
            setViewVisibility(R.id.widget_art, if (art != null) View.VISIBLE else View.GONE)
            setTextViewText(R.id.widget_track, theme.trackName.orEmpty())
            setTextViewText(R.id.widget_artist, theme.artistName.orEmpty())
            setTextColor(R.id.widget_track, colors.text.argb)
            setTextColor(R.id.widget_artist, colors.text.argb)
            setOnClickPendingIntent(R.id.widget_root, tapIntent(theme))
        }
    }

    private fun emptyViews(): RemoteViews = RemoteViews(context.packageName, R.layout.widget_theme).apply {
        setViewVisibility(R.id.widget_content, View.GONE)
        setViewVisibility(R.id.widget_empty, View.VISIBLE)
        setImageViewBitmap(R.id.widget_background, gradient(EMPTY_BACKGROUND, EMPTY_BACKGROUND))
        setOnClickPendingIntent(R.id.widget_root, tapIntent(null))
    }

    // Every tap goes through WidgetTapActivity, which falls back if a target
    // can't open. The tap carries the theme the widget shows: a tap that
    // starts the process comes before the theme is read back from disk.
    private fun tapIntent(theme: PinnedTheme?): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        WidgetTapActivity.intent(context, theme),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The cover at most WIDGET_ART_MAX_SIDE on its longer side, with rounded corners; null if not an image. */
    private fun coverBitmap(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = widgetArtSampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val scale = minOf(1f, WIDGET_ART_MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
        val width = (decoded.width * scale).roundToInt().coerceAtLeast(1)
        val height = (decoded.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = decoded.scale(width, height)
        if (scaled !== decoded) decoded.recycle()
        // RemoteViews can't clip an ImageView before Android 12: round the pixels instead.
        val rounded = createBitmap(width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val radius = minOf(width, height) * ART_CORNER_FRACTION
        Canvas(rounded).drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radius, radius, paint)
        scaled.recycle()
        return rounded
    }

    // A small strip, stretched by the ImageView (fitXY): a smooth gradient at any widget size.
    private fun gradient(start: Int, end: Int): Bitmap {
        val bitmap = createBitmap(GRADIENT_WIDTH, GRADIENT_HEIGHT)
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, GRADIENT_WIDTH.toFloat(), 0f, start, end, Shader.TileMode.CLAMP)
        }
        Canvas(bitmap).drawRect(0f, 0f, GRADIENT_WIDTH.toFloat(), GRADIENT_HEIGHT.toFloat(), paint)
        return bitmap
    }

    private companion object {
        const val TAG = "ThemeWidgets"
        const val GRADIENT_WIDTH = 128
        const val GRADIENT_HEIGHT = 8
        const val ART_CORNER_FRACTION = 0.12f
        const val EMPTY_BACKGROUND = 0xFF303030.toInt()
    }
}
