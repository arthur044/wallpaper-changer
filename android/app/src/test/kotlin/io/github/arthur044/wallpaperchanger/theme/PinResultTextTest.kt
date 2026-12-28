package io.github.arthur044.wallpaperchanger.theme

import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import io.github.arthur044.wallpaperchanger.core.theme.PinnedTheme
import org.junit.Assert.assertEquals
import org.junit.Test

class PinResultTextTest {
    private val theme = PinnedTheme(
        albumId = "a1", trackId = null, trackName = null, artistName = null, albumName = null,
        artUrl = "https://i.scdn.co/image/a1", dominant = Rgb(0, 0, 0), accents = emptyList(),
        pinnedAtMs = 0, art = byteArrayOf(1),
    )

    @Test
    fun `each outcome has its own line`() {
        assertEquals(R.string.theme_pinned, PinResult.Pinned(theme).message())
        assertEquals(R.string.theme_not_pinnable, PinResult.NotPinnable.message())
        assertEquals(R.string.theme_offline, PinResult.Offline.message())
        assertEquals(R.string.theme_not_saved, PinResult.NotSaved.message())
        assertEquals(R.string.theme_failed, PinResult.Failed.message())
    }

    @Test
    fun `a clear that failed says so instead of claiming the theme is gone`() {
        assertEquals(R.string.theme_cleared, clearMessage(cleared = true))
        assertEquals(R.string.theme_clear_failed, clearMessage(cleared = false))
    }
}
