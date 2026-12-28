package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ThemeTileTest {
    private val track = NowPlaying(true, "t1", "a1", "https://i.scdn.co/image/a1", "Airbag", "Radiohead")
    private val noArt = track.copy(artUrl = null)
    private val theme = PinnedTheme(
        albumId = "a0", trackId = null, trackName = "Old", artistName = null, albumName = null,
        artUrl = "https://i.scdn.co/image/a0", dominant = Rgb(1, 2, 3), accents = emptyList(),
        pinnedAtMs = 0, art = byteArrayOf(1),
    )

    @Test
    fun `active with a theme, inactive with something to pin, unavailable otherwise`() {
        assertEquals(ThemeTileState.ACTIVE, themeTileState(theme, null))
        assertEquals(ThemeTileState.ACTIVE, themeTileState(theme, track))
        assertEquals(ThemeTileState.INACTIVE, themeTileState(null, track))
        assertEquals(ThemeTileState.UNAVAILABLE, themeTileState(null, noArt))
        assertEquals(ThemeTileState.UNAVAILABLE, themeTileState(null, null))
    }

    @Test
    fun `a tap clears a pinned theme, even with another track playing`() {
        assertEquals(ThemeTileAction.Clear, themeTileAction(theme, track))
        assertEquals(ThemeTileAction.Clear, themeTileAction(theme, null))
    }

    @Test
    fun `with no theme a tap pins the track on the wallpaper`() {
        assertEquals(ThemeTileAction.Pin(track), themeTileAction(null, track))
    }

    @Test
    fun `with nothing to pin a tap opens the app`() {
        assertEquals(ThemeTileAction.OpenApp, themeTileAction(null, null))
        assertEquals(ThemeTileAction.OpenApp, themeTileAction(null, noArt))
    }
}
