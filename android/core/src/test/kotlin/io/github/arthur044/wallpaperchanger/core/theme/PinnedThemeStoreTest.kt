package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.render.Rgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PinnedThemeStoreTest {
    @TempDir
    lateinit var dir: File

    private val theme = PinnedTheme(
        albumId = "6DEjYFkNZh67HP7R9PSZvv",
        trackId = "4uLU6hMCjMI75M1A2tKUQC",
        trackName = "Canção",
        artistName = "Artista",
        albumName = null,
        artUrl = "https://i.scdn.co/image/abc",
        dominant = Rgb(200, 28, 60),
        accents = listOf(Rgb(1, 2, 3), Rgb(250, 251, 252)),
        pinnedAtMs = 1_700_000_000_000,
        art = ByteArray(300) { it.toByte() },
    )

    @Test
    fun `a saved theme is read back, also by a new run of the app`() {
        assertTrue(PinnedThemeStore(dir).save(theme))

        assertEquals(theme, PinnedThemeStore(dir).load())
    }

    @Test
    fun `nothing saved reads as no theme`() {
        assertNull(PinnedThemeStore(dir).load())
    }

    @Test
    fun `cleared theme is gone, files included`() {
        val store = PinnedThemeStore(dir)
        store.save(theme)

        assertTrue(store.clear())

        assertNull(store.load())
        assertFalse(File(dir, PinnedThemeStore.THEME_FILE).exists())
        assertFalse(File(dir, PinnedThemeStore.ART_FILE).exists())
    }

    @Test
    fun `clearing with nothing stored succeeds`() {
        assertTrue(PinnedThemeStore(dir).clear())
    }

    @Test
    fun `a clear that cannot delete says so and leaves the theme readable`() {
        val store = PinnedThemeStore(dir)
        store.save(theme)
        dir.setWritable(false)
        try {
            assertFalse(store.clear())
            assertEquals(theme, store.load())
        } finally {
            dir.setWritable(true)
        }
    }

    @Test
    fun `a newer pin replaces the older one`() {
        val store = PinnedThemeStore(dir)
        store.save(theme)
        val other = PinnedTheme(
            albumId = "other", trackId = null, trackName = null, artistName = null, albumName = null,
            artUrl = "https://i.scdn.co/image/def", dominant = Rgb(0, 0, 0), accents = emptyList(),
            pinnedAtMs = 2, art = byteArrayOf(9),
        )

        store.save(other)

        assertEquals(other, store.load())
    }

    @Test
    fun `art that does not match the theme file reads as no theme`() {
        val store = PinnedThemeStore(dir)
        store.save(theme)

        File(dir, PinnedThemeStore.ART_FILE).writeBytes(byteArrayOf(7, 7, 7))

        assertNull(store.load())
    }

    @Test
    fun `missing art reads as no theme`() {
        val store = PinnedThemeStore(dir)
        store.save(theme)

        File(dir, PinnedThemeStore.ART_FILE).delete()

        assertNull(store.load())
    }

    @Test
    fun `a damaged, unknown-version or out-of-range theme file reads as no theme`() {
        val store = PinnedThemeStore(dir)
        store.save(theme)
        val file = File(dir, PinnedThemeStore.THEME_FILE)
        val good = file.readText()

        file.writeText("{not json")
        assertNull(store.load())

        file.writeText(good.replace("\"version\":1", "\"version\":2"))
        assertNull(store.load())

        file.writeText(good.replace("[200,28,60]", "[300,28,60]"))
        assertNull(store.load())

        file.writeText(good)
        assertEquals(theme, store.load())
    }

    @Test
    fun `unknown keys from a later version are ignored`() {
        val store = PinnedThemeStore(dir)
        store.save(theme)
        val file = File(dir, PinnedThemeStore.THEME_FILE)

        file.writeText(file.readText().replaceFirst("{", "{\"extra\":true,"))

        assertEquals(theme, store.load())
    }
}
