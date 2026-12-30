package io.github.arthur044.wallpaperchanger.core.lyrics

import io.github.arthur044.wallpaperchanger.core.sync.PlaybackTimeline
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LyricsWidgetModelTest {
    private val key = "radiohead::airbag"
    private val lines = listOf(TimedLine(5_000, "One"), TimedLine(10_000, ""), TimedLine(12_000, "Three"))
    private val found = SyncedLyricsState.Found(lines)
    private fun playing(positionMs: Long, speed: Float = 1f) = PlaybackTimeline(key, positionMs, updatedAtMs = 0, speed = speed, isPlaying = true)

    private fun frame(timeline: PlaybackTimeline?, lyrics: SyncedLyricsState? = found, nowMs: Long = 0, access: Boolean = true, sameTrack: Boolean = true) =
        lyricsWidgetFrame(access, sameTrack, timeline, lyrics, nowMs)

    @Test
    fun `before the first line it shows the first as next, due when it starts`() {
        assertEquals(LyricsWidgetFrame(LyricsWidgetView.Lines(null, "One"), 3_000), frame(playing(2_000)))
    }

    @Test
    fun `mid-song it shows the current and next lines, due at the next one`() {
        assertEquals(LyricsWidgetFrame(LyricsWidgetView.Lines("One", ""), 4_000), frame(playing(5_000), nowMs = 1_000))
        assertEquals(LyricsWidgetFrame(LyricsWidgetView.Lines("", "Three"), 1_500), frame(playing(10_500)))
    }

    @Test
    fun `after the last line nothing more is due`() {
        assertEquals(LyricsWidgetFrame(LyricsWidgetView.Lines("Three", null), null), frame(playing(60_000)))
    }

    @Test
    fun `a next line stamped at or past the track's end is never scheduled, one before it still is`() {
        // The position stops at the length: without this the delay would stay at the floor until the end.
        val ending = playing(11_000).copy(durationMs = 11_500)
        assertEquals(LyricsWidgetFrame(LyricsWidgetView.Lines("", "Three"), null), frame(ending))
        assertEquals(null, frame(playing(11_000).copy(durationMs = 12_000)).nextUpdateInMs)
        assertEquals(null, frame(playing(9_000).copy(durationMs = 9_000), nowMs = 5_000).nextUpdateInMs)
        // Positive control: a next line before the end is still scheduled when the length is known.
        assertEquals(1_000L, frame(playing(11_000).copy(durationMs = 200_000)).nextUpdateInMs)
    }

    @Test
    fun `paused it keeps the line and schedules nothing`() {
        val paused = playing(6_000).copy(isPlaying = false, speed = 0f)

        assertEquals(LyricsWidgetFrame(LyricsWidgetView.Lines("One", ""), null), frame(paused, nowMs = 99_000))
    }

    @Test
    fun `the delay follows the playback speed and has a floor`() {
        assertEquals(2_000L, frame(playing(6_000, speed = 2f)).nextUpdateInMs)
        assertEquals(MIN_UPDATE_DELAY_MS, frame(playing(9_990)).nextUpdateInMs)
    }

    @Test
    fun `another track's position, no position or no track show nothing playing`() {
        assertEquals(LyricsWidgetView.Empty, frame(playing(6_000), sameTrack = false).view)
        assertEquals(LyricsWidgetView.Empty, frame(null).view)
    }

    @Test
    fun `no access, loading, none and failure each have their own state`() {
        assertEquals(LyricsWidgetView.NoAccess, frame(playing(6_000), access = false).view)
        assertEquals(LyricsWidgetView.Loading, frame(playing(6_000), lyrics = null).view)
        assertEquals(LyricsWidgetView.Loading, frame(playing(6_000), lyrics = SyncedLyricsState.Loading).view)
        assertEquals(LyricsWidgetView.NoSyncedLyrics, frame(playing(6_000), lyrics = SyncedLyricsState.None).view)
        assertEquals(LyricsWidgetView.Unavailable, frame(playing(6_000), lyrics = SyncedLyricsState.Failed).view)
    }

    // --- cache ----------------------------------------------------------------

    private val query = LyricsQuery("Radiohead", "Airbag", null, null)

    @Test
    fun `each track is looked up once, found or not`() = runTest {
        var calls = 0
        val cache = SyncedLyricsCache({ calls++; if (it.title == "Airbag") lines else null }, backgroundScope)

        assertEquals(found, cache.load(key, query))
        assertEquals(found, cache.load(key, query))
        assertEquals(SyncedLyricsState.None, cache.load("rush::yyz", LyricsQuery("Rush", "YYZ", null, null)))
        assertEquals(SyncedLyricsState.None, cache.load("rush::yyz", LyricsQuery("Rush", "YYZ", null, null)))
        assertEquals(2, calls)
    }

    @Test
    fun `a failure is not retried for the same track until another track or the screen comes back`() = runTest {
        var calls = 0
        var fail = true
        val cache = SyncedLyricsCache({ calls++; if (fail) throw LyricsUnavailableException("offline") else lines }, backgroundScope)

        assertEquals(SyncedLyricsState.Failed, cache.load(key, query))
        assertEquals(SyncedLyricsState.Failed, cache.load(key, query))
        assertEquals(1, calls)

        cache.load("rush::yyz", query) // another track: its own try
        assertEquals(2, calls)
        fail = false
        assertEquals(found, cache.load(key, query)) // back to the first: tried again
        assertEquals(3, calls)

        // The failure is still remembered for the other track; turning the screen on allows one more try.
        assertEquals(SyncedLyricsState.Failed, cache.load("rush::yyz", query))
        assertEquals(3, calls)
        cache.allowRetry()
        assertEquals(found, cache.load("rush::yyz", query))
        assertEquals(4, calls)
    }

    @Test
    fun `two callers for the same track share one lookup`() = runTest {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val cache = SyncedLyricsCache({ calls++; gate.await(); lines }, backgroundScope)

        val first = async { cache.load(key, query) }
        val second = async { cache.load(key, query) }
        runCurrent()
        gate.complete(Unit)

        assertEquals(found, first.await())
        assertEquals(found, second.await())
        assertEquals(1, calls)
    }

    @Test
    fun `a caller cancelled midway leaves the lookup running for the next one`() = runTest {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val cache = SyncedLyricsCache({ calls++; gate.await(); lines }, backgroundScope)

        val cancelled = launch { cache.load(key, query) }
        runCurrent()
        cancelled.cancel() // a seek: collectLatest starts over
        val next = async { cache.load(key, query) }
        runCurrent()
        gate.complete(Unit)

        assertEquals(found, next.await())
        assertEquals(1, calls)
    }

    @Test
    fun `an unexpected error is a failure, not a crash`() = runTest {
        val cache = SyncedLyricsCache({ error("bug") }, backgroundScope)

        assertEquals(SyncedLyricsState.Failed, cache.load(key, query))
    }

    @Test
    fun `a track with nothing to ask about is none, with no lookup`() = runTest {
        var calls = 0
        val cache = SyncedLyricsCache({ calls++; lines }, backgroundScope)

        assertEquals(SyncedLyricsState.None, cache.load(key, null))
        assertEquals(0, calls)
    }

    @Test
    fun `only the most recent tracks are kept`() = runTest {
        var calls = 0
        val cache = SyncedLyricsCache({ calls++; lines }, backgroundScope, capacity = 2)
        cache.load("a", query)
        cache.load("b", query)
        cache.load("c", query)

        cache.load("a", query)

        assertEquals(4, calls)
    }
}
