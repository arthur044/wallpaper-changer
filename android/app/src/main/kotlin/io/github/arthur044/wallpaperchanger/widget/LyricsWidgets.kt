package io.github.arthur044.wallpaperchanger.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import io.github.arthur044.wallpaperchanger.MainActivity
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsQuery
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsWidgetView
import io.github.arthur044.wallpaperchanger.core.lyrics.SyncedLyricsCache
import io.github.arthur044.wallpaperchanger.core.lyrics.SyncedLyricsState
import io.github.arthur044.wallpaperchanger.core.lyrics.lyricsWidgetFrame
import io.github.arthur044.wallpaperchanger.core.lyrics.sameTrack
import io.github.arthur044.wallpaperchanger.core.render.LIGHT_TEXT
import io.github.arthur044.wallpaperchanger.core.render.textColorFor
import io.github.arthur044.wallpaperchanger.core.sync.PlaybackTimeline
import io.github.arthur044.wallpaperchanger.core.theme.PinnedTheme
import io.github.arthur044.wallpaperchanger.core.trackKey
import io.github.arthur044.wallpaperchanger.media.notificationAccessGranted
import io.github.arthur044.wallpaperchanger.sync.screenOnFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The synced lyrics home screen widget (Android only): the line being sung
 * and the next one, for the track on the wallpaper, on the pinned theme's
 * colors. It redraws when the line changes, timed from the playback timeline,
 * never on a fixed tick; with the screen off, the sync stopped, no widget on
 * the home screen, or the music paused, nothing is scheduled. Lyrics are
 * looked up outside the SyncEngine, once per track (SyncedLyricsCache).
 */
class LyricsWidgets(
    private val context: Context,
    private val onScreen: StateFlow<NowPlaying?>,
    private val playback: StateFlow<PlaybackTimeline?>,
    private val settings: Flow<Settings>,
    private val theme: StateFlow<PinnedTheme?>,
    private val cache: SyncedLyricsCache,
) {
    private val refresh = MutableStateFlow(0)

    // The last refresh request follow() has handled (drawn, or found nothing to draw).
    private val handled = MutableStateFlow(0)

    /**
     * A widget was added or the launcher asked again: draw now, and wait (at
     * most [timeoutMs]) until follow() has handled it, so a receiver's goAsync
     * keeps the process up until then. Does not wait for a lyrics lookup.
     */
    suspend fun refresh(timeoutMs: Long = REFRESH_TIMEOUT_MS) {
        val request = refresh.updateAndGet { it + 1 }
        withTimeoutOrNull(timeoutMs) { handled.first { it >= request } }
    }

    private data class Inputs(
        val screenOn: Boolean,
        val syncEnabled: Boolean,
        val useMediaSession: Boolean,
        val track: NowPlaying?,
        val timeline: PlaybackTimeline?,
        val theme: PinnedTheme?,
        val request: Int,
    )

    /** Follows the inputs for as long as the process lives. Never returns. */
    suspend fun follow() {
        var screenWasOn = false
        val looks = combine(settings.map { it.syncEnabled to it.useMediaSession }.distinctUntilChanged(), theme) { s, t -> s to t }
        combine(context.screenOnFlow(), looks, onScreen, playback, refresh) { screenOn, (sync, t), track, timeline, request ->
            Inputs(screenOn, sync.first, sync.second, track, timeline, t, request)
        }.collectLatest { inputs ->
            if (inputs.screenOn && !screenWasOn) cache.allowRetry()
            screenWasOn = inputs.screenOn
            val ids = if (inputs.screenOn) ids() else IntArray(0)
            when {
                // Screen off, or no widget: nothing drawn, no lookup either.
                ids.isEmpty() -> handled.value = inputs.request
                !inputs.syncEnabled -> {
                    draw(ids, LyricsWidgetView.Empty, inputs.theme)
                    handled.value = inputs.request
                }
                else -> show(ids, inputs)
            }
        }
    }

    private suspend fun show(ids: IntArray, inputs: Inputs) {
        val access = inputs.useMediaSession && context.notificationAccessGranted()
        val track = inputs.track
        val key = track?.let { trackKey(it.artistName, it.trackName) }
        // The session names collaborations its own way: matched by title and first artist.
        val same = track != null && inputs.timeline?.let { sameTrack(track.artistName, track.trackName, it.trackKey) } == true
        // Looked up only for the track whose position is known: that is the one playing here.
        var lyrics = key?.let(cache::state)
        if (access && key != null && same && lyrics == null) {
            draw(ids, LyricsWidgetView.Loading, inputs.theme)
            handled.value = inputs.request
            lyrics = cache.load(key, LyricsQuery.of(track))
        }
        while (true) {
            val frame = lyricsWidgetFrame(access, same, inputs.timeline, lyrics ?: SyncedLyricsState.Loading, SystemClock.elapsedRealtime())
            draw(ids, frame.view, inputs.theme)
            handled.value = inputs.request
            delay(frame.nextUpdateInMs ?: return)
        }
    }

    private fun ids(): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, LyricsWidgetProvider::class.java))

    private fun draw(ids: IntArray, view: LyricsWidgetView, theme: PinnedTheme?) {
        val background = theme?.dominant?.argb ?: NEUTRAL_BACKGROUND
        val text = theme?.dominant?.let(::textColorFor)?.argb ?: LIGHT_TEXT.argb
        val views = RemoteViews(context.packageName, R.layout.widget_lyrics).apply {
            setInt(R.id.lyrics_background, "setBackgroundColor", background)
            setOnClickPendingIntent(R.id.lyrics_root, openApp())
            when (view) {
                is LyricsWidgetView.Lines -> {
                    setViewVisibility(R.id.lyrics_lines, View.VISIBLE)
                    setViewVisibility(R.id.lyrics_message, View.GONE)
                    setTextViewText(R.id.lyrics_current, view.current.asLine())
                    setTextViewText(R.id.lyrics_next, view.next?.asLine().orEmpty())
                    setTextColor(R.id.lyrics_current, text)
                    setTextColor(R.id.lyrics_next, text)
                }
                else -> {
                    setViewVisibility(R.id.lyrics_lines, View.GONE)
                    setViewVisibility(R.id.lyrics_message, View.VISIBLE)
                    setTextViewText(R.id.lyrics_message, context.getString(messageFor(view)))
                    setTextColor(R.id.lyrics_message, text)
                }
            }
        }
        try {
            AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
        } catch (e: RuntimeException) { // the launcher may refuse
            Log.w(TAG, "Could not update the lyrics widget", e)
        }
    }

    // Before the first line and on breaks there are no words to show.
    private fun String?.asLine(): String = if (isNullOrEmpty()) context.getString(R.string.lyrics_widget_break) else this

    private fun messageFor(view: LyricsWidgetView): Int = when (view) {
        LyricsWidgetView.NoAccess -> R.string.lyrics_widget_no_access
        LyricsWidgetView.Loading -> R.string.lyrics_widget_loading
        LyricsWidgetView.NoSyncedLyrics -> R.string.lyrics_widget_no_synced
        LyricsWidgetView.Unavailable -> R.string.lyrics_widget_unavailable
        LyricsWidgetView.Empty, is LyricsWidgetView.Lines -> R.string.lyrics_widget_empty
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN_APP,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        const val TAG = "LyricsWidgets"
        const val NEUTRAL_BACKGROUND = 0xFF303030.toInt()
        const val REQUEST_OPEN_APP = 1

        // Within a receiver's goAsync budget (about 10 s).
        const val REFRESH_TIMEOUT_MS = 5_000L
    }
}
