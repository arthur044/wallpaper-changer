package io.github.arthur044.wallpaperchanger.core.lyrics

import io.github.arthur044.wallpaperchanger.core.sync.PlaybackTimeline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LyricsBubbleModelTest {
    private val playing = PlaybackTimeline("radiohead::airbag", positionMs = 0, updatedAtMs = 0, speed = 1f, isPlaying = true)
    private val paused = playing.copy(isPlaying = false)
    private fun lines(current: String?, next: String? = "Next") = LyricsWidgetFrame(LyricsWidgetView.Lines(current, next), 1_000)

    @Test
    fun `while playing it shows only the current line`() {
        assertEquals(LyricsBubbleLine("One"), lyricsBubbleLine(lines("One"), playing))
    }

    @Test
    fun `before the first line and on a break it shows no words`() {
        assertEquals(LyricsBubbleLine(null), lyricsBubbleLine(lines(null), playing))
        assertEquals(LyricsBubbleLine(null), lyricsBubbleLine(lines(""), playing))
    }

    @Test
    fun `paused or with no timeline it hides`() {
        assertNull(lyricsBubbleLine(lines("One"), paused))
        assertNull(lyricsBubbleLine(lines("One"), null))
    }

    @Test
    fun `anything but lines hides it`() {
        val others = listOf(
            LyricsWidgetView.Empty,
            LyricsWidgetView.NoAccess,
            LyricsWidgetView.Loading,
            LyricsWidgetView.NoSyncedLyrics,
            LyricsWidgetView.Unavailable,
        )
        for (view in others) assertNull(lyricsBubbleLine(LyricsWidgetFrame(view), playing), view.toString())
    }

    @Test
    fun `it is allowed only when on, syncing, permitted, someone is looking and the app is not on screen`() {
        fun allowed(
            enabled: Boolean = true,
            syncEnabled: Boolean = true,
            canDrawOverlays: Boolean = true,
            interactive: Boolean = true,
            appInForeground: Boolean = false,
        ) = lyricsBubbleAllowed(enabled, syncEnabled, canDrawOverlays, interactive, appInForeground)
        assertTrue(allowed())
        assertFalse(allowed(enabled = false))
        assertFalse(allowed(syncEnabled = false))
        assertFalse(allowed(canDrawOverlays = false))
        assertFalse(allowed(interactive = false))
        // Over the app itself it would cover the switches (the bubble's own included).
        assertFalse(allowed(appInForeground = true))
    }

    @Test
    fun `with no line, a bubble on screen waits before going, one not shown does not`() {
        assertEquals(HIDE_GRACE_MS, bubbleHideDelayMs(shown = true))
        assertEquals(0L, bubbleHideDelayMs(shown = false))
    }

    @Test
    fun `hidden for one track, it comes back on the next`() {
        assertEquals("a::one", bubbleHiddenFor("a::one", "a::one"))
        assertNull(bubbleHiddenFor("a::one", "a::two"))
        assertNull(bubbleHiddenFor("a::one", null))
        assertNull(bubbleHiddenFor(null, "a::one"))
    }

    @Test
    fun `a larger size fits more of the line`() {
        val sizes = LyricsBubbleSize.entries
        for ((smaller, larger) in sizes.zipWithNext()) {
            assertTrue(larger.widthDp > smaller.widthDp, "$larger wider than $smaller")
            assertTrue(larger.maxLines > smaller.maxLines, "$larger more lines than $smaller")
        }
    }

    @Test
    fun `let go it snaps to the nearer side by its centre`() {
        assertEquals(BubbleSide.LEFT, snapBubble(x = 100, y = 0, width = 200, height = 80, areaWidth = 1000, areaHeight = 2000).side)
        assertEquals(BubbleSide.RIGHT, snapBubble(x = 450, y = 0, width = 200, height = 80, areaWidth = 1000, areaHeight = 2000).side)
    }

    @Test
    fun `its height is kept as a fraction of the room, clamped`() {
        assertEquals(0.5f, snapBubble(0, 960, 200, 80, 1000, 2000).yFraction)
        assertEquals(0f, snapBubble(0, -50, 200, 80, 1000, 2000).yFraction)
        assertEquals(1f, snapBubble(0, 5000, 200, 80, 1000, 2000).yFraction)
        assertEquals(0f, snapBubble(0, 10, 200, 3000, 1000, 2000).yFraction)
    }

    @Test
    fun `placed against its side, at its fraction of the room`() {
        assertEquals(BubblePoint(16, 960), placeBubble(BubblePosition(BubbleSide.LEFT, 0.5f), 200, 80, 1000, 2000, margin = 16))
        assertEquals(BubblePoint(784, 0), placeBubble(BubblePosition(BubbleSide.RIGHT, 0f), 200, 80, 1000, 2000, margin = 16))
    }

    @Test
    fun `after a rotation it lands at the same side and relative height`() {
        // Portrait 1080x2000: room 1920, top at 1440 = 0.75 of it, centre right of the middle.
        val position = snapBubble(x = 800, y = 1440, width = 200, height = 80, areaWidth = 1080, areaHeight = 2000)
        assertEquals(BubblePosition(BubbleSide.RIGHT, 0.75f), position)
        // Landscape 2000x1080: room 1000, so 750; against the right side.
        assertEquals(BubblePoint(2000 - 200 - 16, 750), placeBubble(position, 200, 80, areaWidth = 2000, areaHeight = 1080, margin = 16))
    }

    @Test
    fun `it is over the close target within the radius only`() {
        assertTrue(overCloseTarget(100f, 100f, 100f, 130f, radius = 40f))
        assertFalse(overCloseTarget(100f, 100f, 100f, 150f, radius = 40f))
    }
}
