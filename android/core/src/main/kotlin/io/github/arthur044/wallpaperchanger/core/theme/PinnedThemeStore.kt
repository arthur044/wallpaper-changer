package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.render.Rgb
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The pinned theme on disk: `theme.json` (versioned) and `art.bin` in [dir].
 * It is app state, not a setting, so it stays out of `Settings`.
 *
 * Each file is written aside and renamed in, art first. `theme.json` carries
 * the art's SHA-256, so a crash between the two renames, or any damaged or
 * unknown file, reads as "no theme" rather than a theme with the wrong cover.
 * Blocking I/O: call from a background dispatcher.
 */
class PinnedThemeStore(private val dir: File) {
    @Synchronized
    fun load(): PinnedTheme? {
        val stored = try {
            json.decodeFromString(StoredTheme.serializer(), themeFile.readText())
        } catch (e: IOException) {
            return null
        } catch (e: IllegalArgumentException) { // includes kotlinx SerializationException
            return null
        }
        if (stored.version != VERSION) return null
        val art = try {
            artFile.readBytes()
        } catch (e: IOException) {
            return null
        }
        if (art.isEmpty() || sha256Hex(art) != stored.artSha256) return null
        val dominant = stored.dominant.toRgb() ?: return null
        val accents = stored.accents.map { it.toRgb() ?: return null }
        return PinnedTheme(
            albumId = stored.albumId,
            trackId = stored.trackId,
            trackName = stored.trackName,
            artistName = stored.artistName,
            albumName = stored.albumName,
            artUrl = stored.artUrl,
            dominant = dominant,
            accents = accents,
            pinnedAtMs = stored.pinnedAtMs,
            art = art,
        )
    }

    /** False when either file could not be written; the old theme may then be gone too. */
    @Synchronized
    fun save(theme: PinnedTheme): Boolean {
        val stored = StoredTheme(
            version = VERSION,
            albumId = theme.albumId,
            trackId = theme.trackId,
            trackName = theme.trackName,
            artistName = theme.artistName,
            albumName = theme.albumName,
            artUrl = theme.artUrl,
            dominant = theme.dominant.toList(),
            accents = theme.accents.map { it.toList() },
            pinnedAtMs = theme.pinnedAtMs,
            artSha256 = sha256Hex(theme.art),
        )
        return write(artFile, theme.art) &&
            write(themeFile, json.encodeToString(StoredTheme.serializer(), stored).encodeToByteArray())
    }

    /**
     * Removes the theme. False when a file could not be deleted: the theme
     * file goes first, so a theme may still be on disk only if that one failed.
     */
    @Synchronized
    fun clear(): Boolean {
        val themeGone = deleted(themeFile)
        val artGone = deleted(artFile)
        return themeGone && artGone
    }

    private fun deleted(file: File): Boolean = file.delete() || !file.exists()

    private val themeFile get() = File(dir, THEME_FILE)
    private val artFile get() = File(dir, ART_FILE)

    private fun write(target: File, bytes: ByteArray): Boolean {
        dir.mkdirs()
        val temp = File(dir, target.name + TEMP_EXTENSION)
        return try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) throw IOException("rename to ${target.name} failed")
            }
            true
        } catch (e: IOException) {
            temp.delete()
            false
        }
    }

    @Serializable
    private data class StoredTheme(
        val version: Int,
        @SerialName("album_id") val albumId: String,
        @SerialName("track_id") val trackId: String? = null,
        @SerialName("track_name") val trackName: String? = null,
        @SerialName("artist_name") val artistName: String? = null,
        @SerialName("album_name") val albumName: String? = null,
        @SerialName("art_url") val artUrl: String,
        val dominant: List<Int>,
        val accents: List<List<Int>> = emptyList(),
        @SerialName("pinned_at_ms") val pinnedAtMs: Long,
        @SerialName("art_sha256") val artSha256: String,
    )

    companion object {
        const val VERSION = 1
        const val THEME_FILE = "theme.json"
        const val ART_FILE = "art.bin"
        private const val TEMP_EXTENSION = ".tmp"
        private val json = Json { ignoreUnknownKeys = true }
    }
}

private fun Rgb.toList() = listOf(r, g, b)

private fun List<Int>.toRgb(): Rgb? =
    if (size == 3 && all { it in 0..255 }) Rgb(this[0], this[1], this[2]) else null

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
