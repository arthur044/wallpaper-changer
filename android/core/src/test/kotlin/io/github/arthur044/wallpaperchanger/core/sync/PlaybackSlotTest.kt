package io.github.arthur044.wallpaperchanger.core.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PlaybackSlotTest {
    private val service = Any()
    private val listener = Any()
    private val first = PlaybackTimeline("a::x", 1_000, 0, 1f, true)
    private val second = PlaybackTimeline("a::x", 2_000, 10, 1f, true)

    @Test
    fun `an owner that stops clears what it published`() {
        val slot = PlaybackSlot()
        slot.publish(service, first)

        slot.clear(service)

        assertNull(slot.timeline.value)
    }

    @Test
    fun `an owner that stops after another took over leaves the other's timeline`() {
        val slot = PlaybackSlot()
        slot.publish(service, first)
        slot.publish(listener, second) // the mode switched: the listener follows now

        slot.clear(service) // the service's collector ends afterwards

        assertEquals(second, slot.timeline.value)
    }

    @Test
    fun `clearing with nothing published, or twice, is harmless`() {
        val slot = PlaybackSlot()
        slot.clear(service)
        slot.publish(listener, second)
        slot.clear(listener)
        slot.clear(listener)

        assertNull(slot.timeline.value)
    }

    @Test
    fun `an owner may publish an unknown position, which still marks it as the last writer`() {
        val slot = PlaybackSlot()
        slot.publish(listener, first)
        slot.publish(service, null)

        slot.clear(listener)
        assertNull(slot.timeline.value)
        slot.publish(service, second)
        assertEquals(second, slot.timeline.value)
    }
}
