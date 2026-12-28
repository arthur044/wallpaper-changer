package io.github.arthur044.wallpaperchanger.theme

import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.cache.AlbumArtStore
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import io.github.arthur044.wallpaperchanger.core.spotify.ArtSource
import io.github.arthur044.wallpaperchanger.core.spotify.TransientNetworkException
import io.github.arthur044.wallpaperchanger.core.theme.PinnedThemeCapture
import io.github.arthur044.wallpaperchanger.core.theme.PinnedThemeStore
import io.github.arthur044.wallpaperchanger.core.theme.ThemeColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinnedThemeRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val track = NowPlaying(true, "t1", "a1", "https://i.scdn.co/image/a1", "Airbag", "Radiohead")
    private val cover = byteArrayOf(1, 2, 3)
    private var download: () -> ByteArray = { cover }
    private var colors: () -> ThemeColors? = { ThemeColors(Rgb(200, 28, 60), emptyList()) }
    private val warnings = mutableListOf<String>()

    private fun repository(store: PinnedThemeStore = PinnedThemeStore(temp.newFolder())) = PinnedThemeRepository(
        store = store,
        capture = PinnedThemeCapture(
            artStore = AlbumArtStore(temp.newFolder()),
            art = ArtSource { download() },
            colorsOf = { _, _ -> colors() },
            io = Dispatchers.Unconfined,
        ),
        scope = CoroutineScope(Dispatchers.Unconfined),
        io = Dispatchers.Unconfined,
        warn = { message, _ -> warnings += message },
    )

    @Test
    fun `a pinned theme is saved and shown`() = runBlocking {
        val store = PinnedThemeStore(temp.newFolder())
        val repository = repository(store)

        val result = repository.pin(track)

        assertTrue(result is PinResult.Pinned)
        assertEquals("a1", repository.theme.value?.albumId)
        assertEquals(repository.theme.value, store.load())
    }

    @Test
    fun `no network is reported as offline`() = runBlocking {
        download = { throw TransientNetworkException("offline") }

        assertEquals(PinResult.Offline, repository().pin(track))
    }

    @Test
    fun `an unexpected failure is reported, not thrown, and keeps the pinned theme`() = runBlocking {
        val repository = repository()
        repository.pin(track)
        val before = repository.theme.value

        colors = { throw IllegalStateException("decoder broke") }
        val result = repository.pin(track.copy(albumId = "a2", artUrl = "https://i.scdn.co/image/a2"))

        assertEquals(PinResult.Failed, result)
        assertEquals(before, repository.theme.value)
        assertTrue(warnings.isNotEmpty())
    }

    @Test
    fun `clearing removes the theme`() = runBlocking {
        val store = PinnedThemeStore(temp.newFolder())
        val repository = repository(store)
        repository.pin(track)

        assertTrue(repository.clear())

        assertNull(repository.theme.value)
        assertNull(store.load())
    }

    @Test
    fun `a clear that cannot delete keeps showing the theme on disk`() = runBlocking {
        val dir = temp.newFolder()
        val store = PinnedThemeStore(dir)
        val repository = repository(store)
        repository.pin(track)
        dir.setWritable(false)
        try {
            assertFalse(repository.clear())
            assertEquals(store.load(), repository.theme.value)
            assertEquals("a1", repository.theme.value?.albumId)
        } finally {
            dir.setWritable(true)
        }
    }
}
