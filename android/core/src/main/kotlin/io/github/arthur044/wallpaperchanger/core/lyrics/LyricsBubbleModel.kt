package io.github.arthur044.wallpaperchanger.core.lyrics

import io.github.arthur044.wallpaperchanger.core.sync.PlaybackTimeline
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * The floating lyrics bubble (Android only): a small window over any app with
 * the line being sung. Its pure rules live here; the window is the app's.
 */

/**
 * Preset bubble sizes, chosen in the app (lyrics_bubble_size): the larger, the
 * more of the current line fits. [widthDp] is the most it grows to; a short
 * line makes it narrower.
 */
@Serializable
enum class LyricsBubbleSize(val widthDp: Int, val maxLines: Int, val textSp: Float) {
    @SerialName("small") SMALL(widthDp = 160, maxLines = 1, textSp = 13f),
    @SerialName("medium") MEDIUM(widthDp = 220, maxLines = 2, textSp = 14f),
    @SerialName("large") LARGE(widthDp = 280, maxLines = 3, textSp = 15f),
    ;

    companion object {
        val DEFAULT = MEDIUM
    }
}

/** The line the bubble shows. [text] is null before the first line and on a break. */
data class LyricsBubbleLine(val text: String?)

/**
 * Whether the bubble may be up at all: turned on, the sync on, the overlay
 * permission granted, someone looking ([interactive]: screen on and
 * unlocked), and this app not on screen ([appInForeground]: the bubble would
 * cover its own switches, and the app shows the track itself). When false
 * nothing is drawn and no lyrics are looked up.
 */
fun lyricsBubbleAllowed(
    enabled: Boolean,
    syncEnabled: Boolean,
    canDrawOverlays: Boolean,
    interactive: Boolean,
    appInForeground: Boolean,
): Boolean = enabled && syncEnabled && canDrawOverlays && interactive && !appInForeground

/**
 * The track the bubble stays hidden for, now that [track] is on screen: the
 * user hid it (the close target, or "Hide" in the notification) for
 * [hiddenFor], until the next track. Null once another track (or none) comes.
 */
fun bubbleHiddenFor(hiddenFor: String?, track: String?): String? = hiddenFor?.takeIf { it == track }

/**
 * What the bubble shows for the widget's [frame]: only the current line, and
 * only while [timeline] is playing. Anything else (paused, no lyrics, no
 * access, loading) hides it: null.
 */
fun lyricsBubbleLine(frame: LyricsWidgetFrame, timeline: PlaybackTimeline?): LyricsBubbleLine? {
    val view = frame.view as? LyricsWidgetView.Lines ?: return null
    if (timeline?.isPlaying != true) return null
    return LyricsBubbleLine(view.current?.takeIf { it.isNotEmpty() })
}

/**
 * How long to wait before taking the bubble down because there is no line to
 * show (paused, no lyrics, a frame that is not lines). A seek, a track change
 * or buffering passes through PAUSED or BUFFERING for an instant: waiting
 * keeps the bubble from blinking, and a new emission cancels the wait. Not
 * [shown], there is nothing to take down: 0. The gates (locked, no
 * permission, sync off, hidden by the user) do not go through here; they
 * hide it at once.
 */
fun bubbleHideDelayMs(shown: Boolean): Long = if (shown) HIDE_GRACE_MS else 0L

/** About the length of a seek or a track change in the session. */
const val HIDE_GRACE_MS = 1_000L

@Serializable
enum class BubbleSide {
    @SerialName("left") LEFT,
    @SerialName("right") RIGHT,
}

/**
 * Where the bubble rests: against one side, its top at [yFraction] of the
 * room it has to move vertically (0 at the top, 1 at the bottom). Kept this
 * way, not in pixels, so it lands in the same place after a rotation or a
 * foldable opening.
 */
data class BubblePosition(val side: BubbleSide, val yFraction: Float) {
    companion object {
        val DEFAULT = BubblePosition(BubbleSide.RIGHT, 0.3f)
    }
}

/** A window's top-left corner, in pixels of the area it moves in. */
data class BubblePoint(val x: Int, val y: Int)

/**
 * The bubble was let go with its top-left at ([x], [y]): it snaps to the
 * nearer side (by its centre), keeping its height on screen.
 */
fun snapBubble(x: Int, y: Int, width: Int, height: Int, areaWidth: Int, areaHeight: Int): BubblePosition {
    val side = if (x + width / 2f < areaWidth / 2f) BubbleSide.LEFT else BubbleSide.RIGHT
    val room = areaHeight - height
    val fraction = if (room <= 0) 0f else (y.toFloat() / room).coerceIn(0f, 1f)
    return BubblePosition(side, fraction)
}

/** The top-left corner for [position] in an area, [margin] pixels off the side. */
fun placeBubble(position: BubblePosition, width: Int, height: Int, areaWidth: Int, areaHeight: Int, margin: Int): BubblePoint {
    val x = when (position.side) {
        BubbleSide.LEFT -> margin
        BubbleSide.RIGHT -> areaWidth - width - margin
    }.coerceAtLeast(0)
    val room = (areaHeight - height).coerceAtLeast(0)
    val y = (position.yFraction.coerceIn(0f, 1f) * room).roundToInt()
    return BubblePoint(x, y)
}

/** Whether a bubble centred at ([x], [y]) is over the close target centred at ([targetX], [targetY]). */
fun overCloseTarget(x: Float, y: Float, targetX: Float, targetY: Float, radius: Float): Boolean {
    val dx = x - targetX
    val dy = y - targetY
    return dx * dx + dy * dy <= radius * radius
}
