package io.github.arthur044.wallpaperchanger.core.lyrics

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Expected values were printed by the desktop's own src/lyrics/text.py
 * parse_lrc and src/lyrics_widget/view_model.py current_line (run with the
 * repo's .venv), then pasted here, so both platforms read LRC the same way.
 */
class TimedLyricsTest {
    private fun lines(vararg pairs: Pair<Long, String>) = pairs.map { (t, s) -> TimedLine(t, s) }

    private val multi = "[ar:Someone]\n[00:12.50]First\n[00:05]Early\n[01:00.1][02:00.123]Twice\n\nNo stamp\n"

    @Test
    fun `several stamps per line, tags and unstamped lines skipped, time order (from Python)`() {
        assertEquals(
            lines(5000L to "Early", 12500L to "First", 60100L to "Twice", 120123L to "Twice"),
            parseLrc(multi),
        )
    }

    @Test
    fun `fractions are read to the millisecond, dot or colon (from Python)`() {
        assertEquals(
            lines(1005L to "c", 1005L to "d", 1050L to "b", 1250L to "e", 1500L to "a"),
            parseLrc("[00:01.5]a\n[00:01.05]b\n[00:01.005]c\n[00:01.0059]d\n[00:01:25]e"),
        )
    }

    @Test
    fun `empty words are a break, text is trimmed, indented stamps count (from Python)`() {
        assertEquals(
            lines(10000L to "Verse", 15000L to "", 20000L to "Next", 25000L to "Indented"),
            parseLrc("[00:10.00]Verse\n[00:15.00]\n[00:20.00]  Next  \n   [00:25.00]Indented"),
        )
    }

    @Test
    fun `lines stamped at the same time keep their file order (from Python)`() {
        assertEquals(
            lines(1000L to "three", 5000L to "one", 5000L to "two", 5000L to "three"),
            parseLrc("[00:05.00]one\n[00:05.00]two\n[00:01.00][00:05.00]three"),
        )
    }

    @Test
    fun `CRLF and CR break lines too (from Python)`() {
        assertEquals(lines(1000L to "a", 2000L to "b", 3000L to "c"), parseLrc("[00:01.00]a\r\n[00:02.00]b\r[00:03.00]c"))
    }

    @Test
    fun `offset and length tags are ignored, as on the desktop (from Python)`() {
        assertEquals(
            lines(1000L to "a", 2000L to "b"),
            parseLrc("[offset:+500]\n[00:01.00]a\n[length:03:20]\n[00:02.00]b"),
        )
    }

    @Test
    fun `minutes past an hour are kept (from Python)`() {
        assertEquals(lines(0L to "start", 6_000_000L to "late"), parseLrc("[100:00.00]late\n[00:00.00]start"))
    }

    @Test
    fun `a stamp too large to hold drops that line instead of failing the file`() {
        assertEquals(lines(1000L to "ok"), parseLrc("[99999999999999999999:00.00]huge\n[00:01.00]ok"))
    }

    @Test
    fun `the current line is the last one started (from Python)`() {
        val timeline = parseLrc(multi)
        val expected = listOf(
            -1L to null, 0L to null, 4999L to null, 5000L to 0, 12499L to 0, 12500L to 1,
            59999L to 1, 60000L to 1, 60100L to 2, 119_999L to 2, 120_123L to 3, 1_000_000_000L to 3,
        )
        expected.forEach { (position, line) -> assertEquals(line, currentLine(timeline, position), "at $position ms") }
    }

    @Test
    fun `with lines at the same time the current one is the last of them (from Python)`() {
        val timeline = parseLrc("[00:05.00]one\n[00:05.00]two\n[00:01.00][00:05.00]three")
        val expected = listOf(999L to null, 1000L to 0, 4999L to 0, 5000L to 3, 5001L to 3)
        expected.forEach { (position, line) -> assertEquals(line, currentLine(timeline, position), "at $position ms") }
    }

    @Test
    fun `no lines, no current line (from Python)`() {
        assertNull(currentLine(emptyList(), 1000))
    }
}
