package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.config.WidgetBackground
import io.github.arthur044.wallpaperchanger.core.render.DARK_TEXT
import io.github.arthur044.wallpaperchanger.core.render.LIGHT_TEXT
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ThemeWidgetTest {
    private val red = Rgb(200, 28, 60)
    private val blue = Rgb(20, 40, 200)

    private fun theme(trackId: String? = "4uLU6hMCjMI75M1A2tKUQC", dominant: Rgb = red, accents: List<Rgb> = listOf(blue)) =
        PinnedTheme(
            albumId = "a1", trackId = trackId, trackName = "Song", artistName = "Artist", albumName = null,
            artUrl = "https://i.scdn.co/image/a1", dominant = dominant, accents = accents,
            pinnedAtMs = 0, art = byteArrayOf(1),
        )

    @Test
    fun `a tap opens the track, then Spotify, then this app`() {
        assertEquals(
            listOf(
                WidgetTap.SpotifyTrack("spotify:track:4uLU6hMCjMI75M1A2tKUQC"),
                WidgetTap.SpotifyApp,
                WidgetTap.OpenApp,
            ),
            widgetTapTargets(theme()),
        )
    }

    @Test
    fun `without a track id a tap opens Spotify, then this app`() {
        assertEquals(listOf(WidgetTap.SpotifyApp, WidgetTap.OpenApp), widgetTapTargets(theme(trackId = null)))
    }

    @Test
    fun `a stored id that is not a Spotify id never goes into the URI`() {
        assertEquals(listOf(WidgetTap.SpotifyApp, WidgetTap.OpenApp), widgetTapTargets(theme(trackId = "x?y=1")))
        assertEquals(listOf(WidgetTap.SpotifyApp, WidgetTap.OpenApp), widgetTapTargets(theme(trackId = "short")))
    }

    @Test
    fun `the targets carried in the widget's tap are the theme's own`() {
        assertEquals(widgetTapTargets(theme()), widgetTapTargets(hasTheme = true, trackId = "4uLU6hMCjMI75M1A2tKUQC"))
        assertEquals(widgetTapTargets(theme(trackId = null)), widgetTapTargets(hasTheme = true, trackId = null))
        assertEquals(listOf(WidgetTap.OpenApp), widgetTapTargets(hasTheme = false, trackId = "4uLU6hMCjMI75M1A2tKUQC"))
    }

    @Test
    fun `without a theme a tap opens this app`() {
        assertEquals(listOf(WidgetTap.OpenApp), widgetTapTargets(null))
    }

    @Test
    fun `solid uses the background color on both ends, gradient runs to the first accent`() {
        assertEquals(WidgetColors(red, red, LIGHT_TEXT), widgetColors(theme(), WidgetBackground.SOLID))
        assertEquals(WidgetColors(red, blue, LIGHT_TEXT), widgetColors(theme(), WidgetBackground.GRADIENT))
    }

    @Test
    fun `a gradient with no accents is solid, and light backgrounds get dark text`() {
        val light = Rgb(240, 235, 220)

        assertEquals(WidgetColors(light, light, DARK_TEXT), widgetColors(theme(dominant = light, accents = emptyList()), WidgetBackground.GRADIENT))
    }

    @Test
    fun `covers are subsampled to no less than the widget size`() {
        assertEquals(1, widgetArtSampleSize(300, 300))
        assertEquals(1, widgetArtSampleSize(599, 599))
        assertEquals(2, widgetArtSampleSize(640, 640))
        assertEquals(4, widgetArtSampleSize(1280, 1200))
        assertEquals(1, widgetArtSampleSize(64, 64))
    }
}
