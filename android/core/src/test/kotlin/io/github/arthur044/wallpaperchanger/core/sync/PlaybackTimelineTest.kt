package io.github.arthur044.wallpaperchanger.core.sync

import io.github.arthur044.wallpaperchanger.core.trackKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PlaybackTimelineTest {
    private val airbag = trackKey("Radiohead", "Airbag")
    private val playing = PlaybackTimeline(airbag, positionMs = 10_000, updatedAtMs = 1_000, speed = 1f, isPlaying = true)

    @Test
    fun `while playing the position moves with the clock`() {
        assertEquals(10_000, playing.positionAt(1_000))
        assertEquals(12_500, playing.positionAt(3_500))
    }

    @Test
    fun `while paused it stays where it was`() {
        val paused = playing.copy(isPlaying = false, speed = 0f)

        assertEquals(10_000, paused.positionAt(60_000))
    }

    @Test
    fun `it moves at the playback speed`() {
        assertEquals(13_000, playing.copy(speed = 1.5f).positionAt(3_000))
        assertEquals(11_000, playing.copy(speed = 0.5f).positionAt(3_000))
    }

    @Test
    fun `a seek is a new timeline, read from its own update`() {
        val seeked = playing.copy(positionMs = 90_000, updatedAtMs = 5_000)

        assertEquals(91_000, seeked.positionAt(6_000))
    }

    @Test
    fun `a clock behind the update does not move it back, and it never goes below 0`() {
        assertEquals(10_000, playing.positionAt(500))
        assertEquals(0, playing.copy(positionMs = -40).positionAt(1_000))
    }

    @Test
    fun `it stops at the end of the track when its length is known`() {
        assertEquals(200_000, playing.copy(durationMs = 200_000).positionAt(1_000_000))
    }

    @Test
    fun `another track's timeline gives no position`() {
        val other = trackKey("Rush", "YYZ")

        assertEquals(12_500, playing.positionAt(3_500, airbag))
        assertEquals(12_500, playing.positionAt(3_500, trackKey(" RADIOHEAD ", "airbag")))
        assertNull(playing.positionAt(3_500, other))
    }
}
