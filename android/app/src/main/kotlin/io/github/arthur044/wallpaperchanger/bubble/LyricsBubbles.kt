package io.github.arthur044.wallpaperchanger.bubble

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import io.github.arthur044.wallpaperchanger.MainActivity
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.lyrics.BubblePosition
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsBubbleLine
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsQuery
import io.github.arthur044.wallpaperchanger.core.lyrics.SyncedLyricsCache
import io.github.arthur044.wallpaperchanger.core.lyrics.SyncedLyricsState
import io.github.arthur044.wallpaperchanger.core.lyrics.bubbleHiddenFor
import io.github.arthur044.wallpaperchanger.core.lyrics.bubbleHideDelayMs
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
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The floating lyrics bubble (Android only, lyrics_bubble): the line being
 * sung, over any app, while the music plays and someone is using the phone.
 * It follows the same inputs as the lyrics widget and shares its lyrics
 * cache, so a track is looked up on LRCLIB once for both; it never calls the
 * Spotify Web API.
 *
 * It lives in the container, not in SyncService (stopped in local mode) nor
 * in SyncController: it only reacts to whether syncing is on. Hidden by the
 * user (close target, or "Hide" in a notification), it stays hidden until the
 * next track. It also steps aside while this app is on screen: it would
 * cover the app's own switches.
 */
class LyricsBubbles(
    private val context: Context,
    private val onScreen: StateFlow<NowPlaying?>,
    private val playback: StateFlow<PlaybackTimeline?>,
    private val settings: Flow<Settings>,
    private val theme: StateFlow<PinnedTheme?>,
    private val appInForeground: StateFlow<Boolean>,
    private val cache: SyncedLyricsCache,
    private val savePosition: suspend (BubblePosition) -> Unit,
    private val scope: CoroutineScope,
) {
    private val canDrawOverlays = MutableStateFlow(SystemSettings.canDrawOverlays(context))

    // The track the user hid the bubble for; null when not hidden.
    private val hiddenFor = MutableStateFlow<String?>(null)

    private val _shown = MutableStateFlow(false)

    /** Whether the bubble is on screen now: the sync notification offers "Hide" only then. */
    val shown: StateFlow<Boolean> = _shown.asStateFlow()

    private val notification = LyricsBubbleNotification(context)

    private val bubble by lazy {
        LyricsBubble(
            context,
            onTap = ::openApp,
            onClose = ::hideUntilNextTrack,
            onMoved = { position -> scope.launch { savePosition(position) } },
        )
    }

    /** The overlay permission can be granted or revoked while the app runs: read it again (on resume). */
    fun recheckPermission() {
        canDrawOverlays.value = SystemSettings.canDrawOverlays(context)
    }

    /** Hides the bubble until another track is on screen. */
    fun hideUntilNextTrack() {
        hiddenFor.value = onScreen.value?.let { trackKey(it.artistName, it.trackName) }
    }

    private data class Look(val settings: Settings, val theme: PinnedTheme?)

    private data class Gate(val interactive: Boolean, val canDraw: Boolean, val hiddenFor: String?, val appInForeground: Boolean)

    private data class Inputs(
        val interactive: Boolean,
        val appInForeground: Boolean,
        val canDraw: Boolean,
        val hiddenFor: String?,
        val look: Look,
        val track: NowPlaying?,
        val timeline: PlaybackTimeline?,
    ) {
        val settings get() = look.settings
    }

    /** Follows the inputs for as long as the process lives. Never returns. */
    suspend fun follow() {
        var wasInteractive = false
        val bubbleSettings = settings.map {
            // Only what the bubble reads: a change elsewhere does not redraw it.
            Settings(
                syncEnabled = it.syncEnabled,
                useMediaSession = it.useMediaSession,
                localOnly = it.localOnly,
                lyricsBubble = it.lyricsBubble,
                lyricsBubbleSize = it.lyricsBubbleSize,
                lyricsBubbleSide = it.lyricsBubbleSide,
                lyricsBubbleY = it.lyricsBubbleY,
            )
        }.distinctUntilChanged()
        val look = combine(bubbleSettings, theme, ::Look)
        val gate = combine(context.unlockedFlow(), canDrawOverlays, hiddenFor, appInForeground, ::Gate)
        combine(gate, look, onScreen, playback) { g, l, track, timeline ->
            Inputs(g.interactive, g.appInForeground, g.canDraw, g.hiddenFor, l, track, timeline)
        }.collectLatest { inputs ->
            // The permission may have changed while the phone was locked.
            if (inputs.interactive && !wasInteractive) {
                recheckPermission()
                cache.allowRetry()
            }
            wasInteractive = inputs.interactive
            val key = inputs.track?.let { trackKey(it.artistName, it.trackName) }
            // Hidden until the next track: another track clears it (and comes back through here).
            val hidden = bubbleHiddenFor(inputs.hiddenFor, key)
            if (hidden != inputs.hiddenFor) hiddenFor.value = hidden
            val s = inputs.settings
            if (hidden != null || !lyricsBubbleAllowed(s.lyricsBubble, s.syncEnabled, inputs.canDraw, inputs.interactive, inputs.appInForeground)) {
                draw(null, inputs)
                return@collectLatest
            }
            show(inputs, key)
        }
    }

    private suspend fun show(inputs: Inputs, key: String?) {
        val access = inputs.settings.useMediaSession && context.notificationAccessGranted()
        val track = inputs.track
        val timeline = inputs.timeline
        val same = track != null && timeline?.let { sameTrack(track.artistName, track.trackName, it.trackKey) } == true
        var lyrics = key?.let(cache::state)
        // Paused, the bubble is hidden anyway: no lookup until the music plays.
        if (access && key != null && same && lyrics == null && timeline?.isPlaying == true) {
            draw(null, inputs)
            lyrics = cache.load(key, LyricsQuery.of(track))
        }
        while (true) {
            val frame = lyricsWidgetFrame(access, same, timeline, lyrics ?: SyncedLyricsState.Loading, SystemClock.elapsedRealtime())
            val line = lyricsBubbleLine(frame, timeline)
            if (line == null) {
                // Seeks and track changes pass through PAUSED/BUFFERING: if PLAYING comes
                // back within the grace, collectLatest cancels this and the bubble never leaves.
                delay(bubbleHideDelayMs(_shown.value))
                draw(null, inputs)
                return
            }
            draw(line, inputs)
            delay(frame.nextUpdateInMs ?: return)
        }
    }

    /** Shows [line], or hides the bubble when it is null. */
    private suspend fun draw(line: LyricsBubbleLine?, inputs: Inputs) = withContext(Dispatchers.Main.immediate) {
        if (line == null) {
            bubble.hide()
        } else {
            val background = inputs.look.theme?.dominant?.argb ?: NEUTRAL_BACKGROUND
            val text = inputs.look.theme?.dominant?.let(::textColorFor)?.argb ?: LIGHT_TEXT.argb
            // Read from the settings when it comes up; once up, it keeps where the finger left it.
            if (!bubble.isShown) bubble.position = inputs.settings.lyricsBubblePosition
            // Refused (permission revoked): stop trying until it is granted again.
            if (!bubble.show(line.text, inputs.settings.lyricsBubbleSize, background, text)) canDrawOverlays.value = false
        }
        _shown.value = bubble.isShown
        // With the sync service, its notification carries "Hide"; in local mode there is none, so the bubble posts its own.
        notification.update(bubble.isShown && inputs.settings.localOnly)
    }

    private fun openApp() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private companion object {
        const val NEUTRAL_BACKGROUND = 0xFF303030.toInt()
    }
}
