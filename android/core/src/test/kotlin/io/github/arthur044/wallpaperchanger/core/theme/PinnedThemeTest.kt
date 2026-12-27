package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PinnedThemeTest {
    private val track = NowPlaying(
        isPlaying = true,
        trackId = "4uLU6hMCjMI75M1A2tKUQC",
        albumId = "6DEjYFkNZh67HP7R9PSZvv",
        artUrl = "https://i.scdn.co/image/abc",
        trackName = "Song",
        artistName = "Artist",
        albumName = "Album",
    )
    private val art = byteArrayOf(1, 2, 3)
    private val red = Rgb(200, 28, 60)

    @Test
    fun `a track with album and cover becomes a theme with its colors`() {
        val theme = pinnedThemeFrom(track, art, red, listOf(Rgb(1, 2, 3)), nowMs = 42)

        assertNotNull(theme)
        theme!!
        assertEquals("6DEjYFkNZh67HP7R9PSZvv", theme.albumId)
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", theme.trackId)
        assertEquals("Song", theme.trackName)
        assertEquals("Artist", theme.artistName)
        assertEquals("Album", theme.albumName)
        assertEquals("https://i.scdn.co/image/abc", theme.artUrl)
        assertEquals(red, theme.dominant)
        assertEquals(listOf(Rgb(1, 2, 3)), theme.accents)
        assertEquals(42, theme.pinnedAtMs)
        assertArrayEquals(art, theme.art)
    }

    @Test
    fun `the local artist-title key is not kept as a Spotify track id`() {
        val local = track.copy(trackId = "artist::title")

        assertNull(pinnedThemeFrom(local, art, red, emptyList(), 0)!!.trackId)
    }

    @Test
    fun `without album, cover url, art or colors there is no theme`() {
        assertNull(pinnedThemeFrom(track.copy(albumId = null), art, red, emptyList(), 0))
        assertNull(pinnedThemeFrom(track.copy(artUrl = null), art, red, emptyList(), 0))
        assertNull(pinnedThemeFrom(track, ByteArray(0), red, emptyList(), 0))
        assertNull(pinnedThemeFrom(track, art, null, emptyList(), 0))
    }

    @Test
    fun `pinning is offered only with an album and its cover url`() {
        assertTrue(canPinTheme(track))
        assertFalse(canPinTheme(null))
        assertFalse(canPinTheme(track.copy(albumId = null)))
        assertFalse(canPinTheme(track.copy(artUrl = null)))
    }
}
