package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.config.NotificationTint
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NotificationLookTest {
    private val red = Rgb(200, 28, 60)
    private val theme = PinnedTheme(
        albumId = "a1", trackId = null, trackName = null, artistName = null, albumName = null,
        artUrl = "https://i.scdn.co/image/a1", dominant = red, accents = listOf(Rgb(1, 2, 3)),
        pinnedAtMs = 0, art = byteArrayOf(1),
    )

    @Test
    fun `off or no theme leaves the notification as it was`() {
        assertEquals(NotificationLook.PLAIN, notificationLook(theme, NotificationTint.OFF))
        NotificationTint.entries.forEach { assertEquals(NotificationLook.PLAIN, notificationLook(null, it)) }
    }

    @Test
    fun `color tints with the theme's background color, colorized fills with it`() {
        assertEquals(NotificationLook(red, colorized = false), notificationLook(theme, NotificationTint.COLOR))
        assertEquals(NotificationLook(red, colorized = true), notificationLook(theme, NotificationTint.COLORIZED))
    }
}
