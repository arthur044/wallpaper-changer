package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.cache.AlbumArtStore
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import io.github.arthur044.wallpaperchanger.core.spotify.ArtSource
import io.github.arthur044.wallpaperchanger.core.spotify.TransientNetworkException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PinnedThemeCaptureTest {
    @TempDir
    lateinit var dir: File

    private val track = NowPlaying(
        isPlaying = true,
        trackId = "t1",
        albumId = "a1",
        artUrl = "https://i.scdn.co/image/a1",
        trackName = "Song",
        artistName = "Artist",
    )
    private val cover = byteArrayOf(1, 2, 3, 4)
    private val red = Rgb(200, 28, 60)
    private val palette = listOf(Rgb(1, 2, 3), Rgb(4, 5, 6))

    private val downloads = mutableListOf<String>()
    private var downloadAnswer: () -> ByteArray = { cover }
    private val art = ArtSource { url -> downloads += url; downloadAnswer() }

    private var colorPasses = 0

    /** Like the renderer: cover bytes are images, anything else is not. */
    private fun capture(store: AlbumArtStore) = PinnedThemeCapture(
        artStore = store,
        art = art,
        colorsOf = { bytes, stored ->
            if (!bytes.contentEquals(cover)) {
                null
            } else {
                val dominant = stored.dominant { colorPasses++; red }!!
                ThemeColors(dominant, stored.accents { colorPasses++; palette })
            }
        },
        clock = { 99 },
        io = Dispatchers.Unconfined,
    )

    @Test
    fun `a cached cover is used as it is, with no download`() = runTest {
        val store = AlbumArtStore(dir)
        store.put("a1", cover)

        val theme = capture(store).capture(track)!!

        assertArrayEquals(cover, theme.art)
        assertEquals(red, theme.dominant)
        assertEquals(palette, theme.accents)
        assertEquals(99, theme.pinnedAtMs)
        assertEquals(emptyList<String>(), downloads)
    }

    @Test
    fun `colors already worked out for the album are reused, not computed again`() = runTest {
        val store = AlbumArtStore(dir)
        store.put("a1", cover)
        store.colors("a1").apply {
            dominant { red }
            accents { palette }
        }

        capture(store).capture(track)

        assertEquals(0, colorPasses)
    }

    @Test
    fun `colors worked out while pinning are kept for the wallpaper`() = runTest {
        val store = AlbumArtStore(dir)
        store.put("a1", cover)

        capture(store).capture(track)

        assertEquals(red, store.colors("a1").dominant { error("should be stored") })
    }

    @Test
    fun `a cover gone from the cache is downloaded again from its CDN url and kept`() = runTest {
        val store = AlbumArtStore(dir)

        val theme = capture(store).capture(track)!!

        assertEquals(listOf("https://i.scdn.co/image/a1"), downloads)
        assertArrayEquals(cover, theme.art)
        assertArrayEquals(cover, store.get("a1"))
    }

    @Test
    fun `a damaged cached cover is replaced by a fresh download`() = runTest {
        val store = AlbumArtStore(dir)
        store.put("a1", byteArrayOf(9, 9))

        val theme = capture(store).capture(track)!!

        assertEquals(1, downloads.size)
        assertArrayEquals(cover, theme.art)
        assertArrayEquals(cover, store.get("a1"))
    }

    @Test
    fun `a download that is no image gives no theme and is not kept`() = runTest {
        val store = AlbumArtStore(dir)
        downloadAnswer = { byteArrayOf(7) }

        assertNull(capture(store).capture(track))
        assertNull(store.get("a1"))
    }

    @Test
    fun `a failed download is reported to the caller`() = runTest {
        val store = AlbumArtStore(dir)
        downloadAnswer = { throw TransientNetworkException("offline") }

        assertThrows<TransientNetworkException> { capture(store).capture(track) }
    }

    @Test
    fun `a track without album or cover url is not pinned and nothing is fetched`() = runTest {
        val store = AlbumArtStore(dir)

        assertNull(capture(store).capture(track.copy(albumId = null)))
        assertNull(capture(store).capture(track.copy(artUrl = null)))
        assertEquals(emptyList<String>(), downloads)
    }
}
