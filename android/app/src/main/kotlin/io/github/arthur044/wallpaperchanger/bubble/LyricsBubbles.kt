package io.github.arthur044.wallpaperchanger.bubble

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import io.github.arthur044.wallpaperchanger.MainActivity
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsBubbleLine
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsBubbleSize
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsQuery
import io.github.arthur044.wallpaperchanger.core.lyrics.SyncedLyricsCache
import io.github.arthur044.wallpaperchanger.core.lyrics.SyncedLyricsState
import io.github.arthur044.wallpaperchanger.core.lyrics.lyricsBubbleAllowed
import io.github.arthur044.wallpaperchanger.core.lyrics.lyricsBubbleLine
import io.github.arthur044.wallpaperchanger.core.lyrics.lyricsWidgetFrame
import io.github.arthur044.wallpaperchanger.core.lyrics.sameTrack
import io.github.arthur044.wallpaperchanger.core.render.LIGHT_TEXT
import io.github.arthur044.wallpaperchanger.core.render.textColorFor
import io.github.arthur044.wallpaperchanger.core.sync.PlaybackTimeline
import io.github.arthur044.wallpaperchanger.core.theme.PinnedTheme
import io.github.arthur044.wallpaperchanger.core.trackKey
import io.github.arthur044.wallpaperchanger.media.notificationAccessGranted
import io.github.arthur044.wallpaperchanger.sync.unlockedFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The floating lyrics bubble (Android only): the line being sung, over any
 * app, while the music plays and someone is using the phone. It follows the
 * same inputs as the lyrics widget and shares its lyrics cache, so a track is
 * looked up on LRCLIB once for both; it never calls the Spotify Web API.
 *
 * It lives in the container, not in SyncService (stopped in local mode) nor
 * in SyncController: it only reacts to whether syncing is on.
 */
class LyricsBubbles(
    private val context: Context,
    private val onScreen: StateFlow<NowPlaying?>,
    private val playback: StateFlow<PlaybackTimeline?>,
    private val settings: Flow<Settings>,
    private val theme: StateFlow<PinnedTheme?>,
    private val cache: SyncedLyricsCache,
) {
    // Internal switch until the setting exists (turned on from the debug screen).
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val canDrawOverlays = MutableStateFlow(SystemSettings.canDrawOverlays(context))

    // Read again on every change; no setting holds it yet.
    private val size = MutableStateFlow(LyricsBubbleSize.DEFAULT)

    private val bubble by lazy {
        LyricsBubble(
            context,
            onTap = ::openApp,
            onClose = { _enabled.value = false },
            onMoved = {},
        )
    }

    fun setEnabled(on: Boolean) {
        recheckPermission()
        _enabled.value = on
    }

    fun setSize(value: LyricsBubbleSize) {
        size.value = value
    }

    /** The overlay permission can be granted or revoked while the app runs: read it again (on resume). */
    fun recheckPermission() {
        canDrawOverlays.value = SystemSettings.canDrawOverlays(context)
    }

    private data class Inputs(
        val interactive: Boolean,
        val enabled: Boolean,
        val canDraw: Boolean,
        val syncEnabled: Boolean,
        val useMediaSession: Boolean,
        val track: NowPlaying?,
        val timeline: PlaybackTimeline?,
        val theme: PinnedTheme?,
        val size: LyricsBubbleSize,
    )

    /** Follows the inputs for as long as the process lives. Never returns. */
    suspend fun follow() {
        var wasInteractive = false
        val sync = settings.map { it.syncEnabled to it.useMediaSession }.distinctUntilChanged()
        val gate = combine(context.unlockedFlow(), _enabled, canDrawOverlays, sync) { interactive, on, canDraw, s ->
            listOf(interactive, on, canDraw, s.first, s.second)
        }
        val look = combine(theme, size) { t, s -> t to s }
        combine(gate, onScreen, playback, look) { g, track, timeline, (t, s) ->
            Inputs(g[0], g[1], g[2], g[3], g[4], track, timeline, t, s)
        }.collectLatest { inputs ->
            // The permission may have changed while the phone was locked.
            if (inputs.interactive && !wasInteractive) {
                recheckPermission()
                cache.allowRetry()
            }
            wasInteractive = inputs.interactive
            if (!lyricsBubbleAllowed(inputs.enabled, inputs.syncEnabled, inputs.canDraw, inputs.interactive)) {
                draw(null, inputs)
                return@collectLatest
            }
            show(inputs)
        }
    }

    private suspend fun show(inputs: Inputs) {
        val access = inputs.useMediaSession && context.notificationAccessGranted()
        val track = inputs.track
        val timeline = inputs.timeline
        val key = track?.let { trackKey(it.artistName, it.trackName) }
        val same = track != null && timeline?.let { sameTrack(track.artistName, track.trackName, it.trackKey) } == true
        var lyrics = key?.let(cache::state)
        // Paused, the bubble is hidden anyway: no lookup until the music plays.
        if (access && key != null && same && lyrics == null && timeline?.isPlaying == true) {
            draw(null, inputs)
            lyrics = cache.load(key, LyricsQuery.of(track))
        }
        while (true) {
            val frame = lyricsWidgetFrame(access, same, timeline, lyrics ?: SyncedLyricsState.Loading, SystemClock.elapsedRealtime())
            draw(lyricsBubbleLine(frame, timeline), inputs)
            delay(frame.nextUpdateInMs ?: return)
        }
    }

    /** Shows [line], or hides the bubble when it is null. */
    private suspend fun draw(line: LyricsBubbleLine?, inputs: Inputs) = withContext(Dispatchers.Main.immediate) {
        if (line == null) {
            bubble.hide()
            return@withContext
        }
        val background = inputs.theme?.dominant?.argb ?: NEUTRAL_BACKGROUND
        val text = inputs.theme?.dominant?.let(::textColorFor)?.argb ?: LIGHT_TEXT.argb
        // Refused (permission revoked): stop trying until it is granted again.
        if (!bubble.show(line.text, inputs.size, background, text)) canDrawOverlays.value = false
    }

    private fun openApp() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private companion object {
        const val NEUTRAL_BACKGROUND = 0xFF303030.toInt()
    }
}
