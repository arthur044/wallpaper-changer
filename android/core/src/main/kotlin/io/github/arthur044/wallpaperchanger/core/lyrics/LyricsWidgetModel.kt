package io.github.arthur044.wallpaperchanger.core.lyrics

import io.github.arthur044.wallpaperchanger.core.sync.PlaybackTimeline
import kotlin.math.ceil

/** What the synced lyrics widget shows (Android only). */
sealed interface LyricsWidgetView {
    /** Nothing known to be playing. */
    data object Empty : LyricsWidgetView

    /** No notification access, so no position to follow. */
    data object NoAccess : LyricsWidgetView

    data object Loading : LyricsWidgetView

    /** The track has no synced lyrics (instrumental, words only, nobody has it). */
    data object NoSyncedLyrics : LyricsWidgetView

    /** LRCLIB could not be asked; tried again on the next track or screen-on. */
    data object Unavailable : LyricsWidgetView

    /** [current] is null before the first line; an empty one is a break. [next] is null after the last. */
    data class Lines(val current: String?, val next: String?) : LyricsWidgetView
}

/** The widget's content now, and when it changes next if nothing else does (null: not until an input changes). */
data class LyricsWidgetFrame(val view: LyricsWidgetView, val nextUpdateInMs: Long? = null)

/** The synced lyrics of one track, as far as the lookup got. */
sealed interface SyncedLyricsState {
    data object Loading : SyncedLyricsState

    data class Found(val lines: List<TimedLine>) : SyncedLyricsState

    data object None : SyncedLyricsState

    data object Failed : SyncedLyricsState
}

/**
 * The widget for the track on the wallpaper, at elapsedRealtime [nowMs].
 * [sameTrack] says whether [timeline] is that track's (false with no track or
 * no timeline); the position is used only then. While playing, the next update is due when the next line
 * starts, at the playback speed; paused, the line stays and nothing is due.
 */
fun lyricsWidgetFrame(
    access: Boolean,
    sameTrack: Boolean,
    timeline: PlaybackTimeline?,
    lyrics: SyncedLyricsState?,
    nowMs: Long,
): LyricsWidgetFrame {
    if (!access) return LyricsWidgetFrame(LyricsWidgetView.NoAccess)
    if (!sameTrack || timeline == null) return LyricsWidgetFrame(LyricsWidgetView.Empty)
    val lines = when (lyrics) {
        null, SyncedLyricsState.Loading -> return LyricsWidgetFrame(LyricsWidgetView.Loading)
        SyncedLyricsState.None -> return LyricsWidgetFrame(LyricsWidgetView.NoSyncedLyrics)
        SyncedLyricsState.Failed -> return LyricsWidgetFrame(LyricsWidgetView.Unavailable)
        is SyncedLyricsState.Found -> lyrics.lines
    }
    val position = timeline.positionAt(nowMs)
    val index = currentLine(lines, position)
    val next = lines.getOrNull(if (index == null) 0 else index + 1)
    val view = LyricsWidgetView.Lines(index?.let { lines[it].text }, next?.text)
    // The position stops at the track's length: a next line stamped at or past
    // it (a trailing empty line, or LRCLIB timing a longer cut) never comes.
    val end = timeline.durationMs
    val reachable = next?.takeUnless { end != null && (it.timeMs >= end || position >= end) }
    val due = reachable?.takeIf { timeline.isPlaying && timeline.speed > 0f }?.let {
        val wait = ceil((it.timeMs - position) / timeline.speed.toDouble()).toLong()
        wait.coerceAtLeast(MIN_UPDATE_DELAY_MS)
    }
    return LyricsWidgetFrame(view, due)
}

/** Never sooner than this: lines a few ms apart are not worth a launcher update each. */
const val MIN_UPDATE_DELAY_MS = 100L

/**
 * Synced lyrics in memory, one lookup per track: what was found (or that
 * nothing was) is kept for the [capacity] most recent tracks. A failure is
 * remembered for that track only, so it is not asked again until another
 * track comes, or [allowRetry] (screen turned on again).
 */
class SyncedLyricsCache(
    private val fetch: suspend (LyricsQuery) -> List<TimedLine>?,
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    private val known = object : LinkedHashMap<String, SyncedLyricsState>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SyncedLyricsState>) = size > capacity
    }
    private var failedKey: String? = null

    /** What is known for [key] without asking: null when it was never looked up. */
    fun state(key: String): SyncedLyricsState? =
        known[key] ?: if (key == failedKey) SyncedLyricsState.Failed else null

    /** [state], looking it up once if it is unknown. */
    suspend fun load(key: String, query: LyricsQuery?): SyncedLyricsState {
        state(key)?.let { return it }
        if (query == null) return SyncedLyricsState.None.also { known[key] = it }
        val found = try {
            fetch(query)
        } catch (e: LyricsUnavailableException) {
            failedKey = key
            return SyncedLyricsState.Failed
        }
        val state = found?.let(SyncedLyricsState::Found) ?: SyncedLyricsState.None
        known[key] = state
        if (failedKey == key) failedKey = null
        return state
    }

    /** The screen came back on: a failed lookup may be tried again. */
    fun allowRetry() {
        failedKey = null
    }

    companion object {
        const val DEFAULT_CAPACITY = 32
    }
}
