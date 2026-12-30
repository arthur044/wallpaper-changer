package io.github.arthur044.wallpaperchanger.core.config

import androidx.datastore.core.CorruptionException
import io.github.arthur044.wallpaperchanger.core.lyrics.BubblePosition
import io.github.arthur044.wallpaperchanger.core.lyrics.BubbleSide
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsBubbleSize
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class SettingsSerializerTest {
    private suspend fun decode(json: String): Settings =
        SettingsSerializer.readFrom(ByteArrayInputStream(json.toByteArray()))

    private suspend fun encode(settings: Settings): String =
        ByteArrayOutputStream().also { SettingsSerializer.writeTo(settings, it) }.toString(Charsets.UTF_8)

    @Test
    fun `round-trips every field`() = runTest {
        val s = Settings(
            clientId = "0123456789abcdef0123456789abcdef",
            webApiPollIntervalSeconds = 30.0,
            artSizePct = 0.5,
            cornerRadius = 8,
            shadowBlurRadius = 12,
            showTrackInfo = false,
            syncLockScreen = true,
            artOffsetYPct = 0.1,
            useMediaSession = true,
            paused = true,
            backgroundStyle = BackgroundStyle.MESH,
            artGlow = true,
            textCard = TextCard.GLASS,
            smoothTransition = true,
            artFrame = ArtFrame.DOUBLE,
            blurStrength = 60,
            themeWidgetBackground = WidgetBackground.GRADIENT,
            notificationTint = NotificationTint.COLORIZED,
        )
        assertEquals(s, decode(encode(s)))
    }

    @Test
    fun `the notification tint is stored under its own key, off by default and for unknown values`() = runTest {
        assertTrue("\"notification_tint\": \"color\"" in encode(Settings(notificationTint = NotificationTint.COLOR)))
        assertEquals(NotificationTint.COLORIZED, decode("""{"notification_tint": "colorized"}""").notificationTint)
        assertEquals(NotificationTint.OFF, decode("""{"notification_tint": "neon"}""").notificationTint)
        assertEquals(NotificationTint.OFF, decode("{}").notificationTint)
    }

    @Test
    fun `the theme widget background is stored under its own key and an unknown value falls back to solid`() = runTest {
        assertTrue("\"theme_widget_background\": \"gradient\"" in encode(Settings(themeWidgetBackground = WidgetBackground.GRADIENT)))
        assertEquals(WidgetBackground.GRADIENT, decode("""{"theme_widget_background": "gradient"}""").themeWidgetBackground)
        assertEquals(WidgetBackground.SOLID, decode("""{"theme_widget_background": "plasma"}""").themeWidgetBackground)
        assertEquals(WidgetBackground.SOLID, decode("{}").themeWidgetBackground)
    }

    @Test
    fun `the lyrics bubble keys are stored under their own names, off and medium by default`() = runTest {
        val encoded = encode(Settings(lyricsBubble = true, lyricsBubbleSize = LyricsBubbleSize.LARGE, lyricsBubbleSide = BubbleSide.LEFT, lyricsBubbleY = 0.75))
        assertTrue("\"lyrics_bubble\": true" in encoded)
        assertTrue("\"lyrics_bubble_size\": \"large\"" in encoded)
        assertTrue("\"lyrics_bubble_side\": \"left\"" in encoded)
        assertTrue("\"lyrics_bubble_y\": 0.75" in encoded)
        val defaults = decode("{}")
        assertEquals(false, defaults.lyricsBubble)
        assertEquals(BubblePosition(BubbleSide.RIGHT, 0.3f), defaults.lyricsBubblePosition)
        assertEquals(LyricsBubbleSize.MEDIUM, defaults.lyricsBubbleSize)
    }

    @Test
    fun `an unknown bubble size or side falls back, and its height is clamped`() = runTest {
        val s = decode("""{"lyrics_bubble_size": "huge", "lyrics_bubble_side": "top", "lyrics_bubble_y": 7.5}""")
        assertEquals(LyricsBubbleSize.MEDIUM, s.lyricsBubbleSize)
        assertEquals(BubbleSide.RIGHT, s.lyricsBubbleSide)
        assertEquals(1.0, s.lyricsBubbleY)
    }

    @Test
    fun `writes the desktop config_json key names`() = runTest {
        val json = encode(Settings())
        assertTrue("\"client_id\"" in json, json)
        assertTrue("\"fallback_poll_interval_seconds\"" in json, json)
        assertTrue("\"sync_lock_screen\"" in json, json)
        assertTrue("\"background_style\": \"solid\"" in json, json)
        assertTrue("\"art_glow\"" in json, json)
        assertTrue("\"text_card\": \"none\"" in json, json)
    }

    @Test
    fun `reads the desktop's background style, glow, card, blurred background and frame values`() = runTest {
        val s = decode("""{"background_style": "mesh", "art_glow": true, "text_card": "glass"}""")
        assertEquals(BackgroundStyle.MESH, s.backgroundStyle)
        assertTrue(s.artGlow)
        assertEquals(TextCard.GLASS, s.textCard)

        val blurred = decode("""{"background_style": "blur", "art_frame": "single"}""")
        assertEquals(BackgroundStyle.BLUR, blurred.backgroundStyle)
        assertEquals(ArtFrame.SINGLE, blurred.artFrame)
    }

    @Test
    fun `an unknown style value falls back to its default, not to corruption`() = runTest {
        val s = decode("""{"background_style": "plasma", "text_card": "neon", "corner_radius": 40}""")
        assertEquals(BackgroundStyle.SOLID, s.backgroundStyle)
        assertEquals(TextCard.NONE, s.textCard)
        assertEquals(40, s.cornerRadius)
    }

    @Test
    fun `missing keys fall back to defaults`() = runTest {
        assertEquals(Settings(clientId = "abc"), decode("""{"client_id": "abc"}"""))
    }

    @Test
    fun `null values fall back to defaults`() = runTest {
        assertEquals(Settings(), decode("""{"art_size_pct": null}"""))
    }

    @Test
    fun `accepts a desktop config_json, ignoring keys android has no use for`() = runTest {
        val desktop = """
            {
              "client_id": "0123456789abcdef0123456789abcdef",
              "redirect_uri": "http://127.0.0.1:8888/callback",
              "scope": "user-read-currently-playing user-read-playback-state",
              "poll_interval_seconds": 4.0,
              "use_smtc": true,
              "fallback_poll_interval_seconds": 25.0,
              "art_size_pct": 0.68,
              "corner_radius": 16,
              "shadow_blur_radius": 24,
              "show_track_info": true,
              "fallback_resolution": [1920, 1080],
              "log_level": "INFO",
              "sync_lock_screen": true
            }
        """.trimIndent()

        assertEquals(
            Settings(clientId = "0123456789abcdef0123456789abcdef", syncLockScreen = true),
            decode(desktop),
        )
    }

    @Test
    fun `out-of-range values are clamped on read`() = runTest {
        assertEquals(Settings.ART_SIZE_PCT_RANGE.endInclusive, decode("""{"art_size_pct": 5.0}""").artSizePct)
    }

    @Test
    fun `a wrongly typed value is reported as corruption`() = runTest {
        assertThrows<CorruptionException> { decode("""{"art_size_pct": "big"}""") }
    }

    @Test
    fun `malformed or empty content is reported as corruption`() = runTest {
        assertThrows<CorruptionException> { decode("""{"client_id": """) }
        assertThrows<CorruptionException> { decode("") }
    }

    @Test
    fun `share keys default to the desktop's`() {
        val s = Settings()
        assertEquals(CoverFormat.STORY, s.shareFormat)
        assertEquals(CoverStyle.WALLPAPER, s.shareStyle)
        assertEquals(BackgroundStyle.BLUR, s.shareBackgroundStyle)
        assertEquals(ArtFrame.NONE, s.shareArtFrame)
        assertEquals(true, s.shareArtGlow)
        assertEquals(TextCard.NONE, s.shareTextCard)
        assertEquals(40, s.shareBlurStrength)
        assertEquals(24, s.shareCornerRadius)
    }

    @Test
    fun `reads the desktop's share keys`() = runTest {
        val s = decode(
            """{"share_format": "square", "share_style": "custom", "share_background_style": "mesh",
               "share_art_frame": "double", "share_art_glow": false, "share_text_card": "glass",
               "share_blur_strength": 80, "share_corner_radius": 0}""",
        )
        assertEquals(CoverFormat.SQUARE, s.shareFormat)
        assertEquals(CoverStyle.CUSTOM, s.shareStyle)
        assertEquals(BackgroundStyle.MESH, s.shareBackgroundStyle)
        assertEquals(ArtFrame.DOUBLE, s.shareArtFrame)
        assertEquals(false, s.shareArtGlow)
        assertEquals(TextCard.GLASS, s.shareTextCard)
        assertEquals(80, s.shareBlurStrength)
        assertEquals(0, s.shareCornerRadius)
    }

    @Test
    fun `unknown share choices fall back and share numbers are clamped`() = runTest {
        val s = decode(
            """{"share_format": "landscape", "share_style": "mine", "share_background_style": "plasma",
               "share_blur_strength": 500, "share_corner_radius": 999}""",
        )
        assertEquals(CoverFormat.STORY, s.shareFormat)
        assertEquals(CoverStyle.WALLPAPER, s.shareStyle)
        assertEquals(BackgroundStyle.BLUR, s.shareBackgroundStyle)
        assertEquals(100, s.shareBlurStrength)
        assertEquals(120, s.shareCornerRadius)
        assertEquals(0, decode("""{"share_corner_radius": -5}""").shareCornerRadius)
    }

    @Test
    fun `writes the share keys under the desktop names`() = runTest {
        val json = encode(Settings(shareFormat = CoverFormat.SQUARE, shareStyle = CoverStyle.CUSTOM))
        assertTrue(json.contains("\"share_format\": \"square\""), json)
        assertTrue(json.contains("\"share_style\": \"custom\""), json)
        assertTrue(json.contains("\"share_corner_radius\": 24"), json)
    }
}
