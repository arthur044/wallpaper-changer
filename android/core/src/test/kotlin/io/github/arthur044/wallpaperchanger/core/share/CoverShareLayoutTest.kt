package io.github.arthur044.wallpaperchanger.core.share

import io.github.arthur044.wallpaperchanger.core.cache.baseCacheKey
import io.github.arthur044.wallpaperchanger.core.config.ArtFrame
import io.github.arthur044.wallpaperchanger.core.config.BackgroundStyle
import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.config.TextCard
import io.github.arthur044.wallpaperchanger.core.render.CanvasSpec
import io.github.arthur044.wallpaperchanger.core.render.PixelRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class CoverShareLayoutTest {

    // From the desktop (share_card.share_layout and renderer._font_sizes at
    // SHARE_TYPE_HEIGHT = 1920):
    //   story  ArtLayout(canvas_size=(1080, 1920), art_size=864, art_position=(108, 426))
    //   square ArtLayout(canvas_size=(1080, 1080), art_size=648, art_position=(216, 114))
    //   title 67, artist 46, gap above 67, between 23, text height 203, max width 864

    @Test
    fun `story matches the desktop`() {
        val layout = coverShareLayout(CoverFormat.STORY, Settings())

        assertEquals(1080, layout.canvasWidth)
        assertEquals(1920, layout.canvasHeight)
        assertEquals(PixelRect(108, 426, 108 + 864, 426 + 864), layout.art)
        val text = layout.text!!
        assertEquals(67f, text.titleSizePx)
        assertEquals(46f, text.artistSizePx)
        assertEquals(426 + 864 + 67, text.titleTop)
        assertEquals(text.titleTop + 67 + 23, text.artistTop)
        assertEquals(text.artistTop + 46, text.bottom)
        assertEquals(864, text.maxWidth)
        assertEquals(540, text.centerX)
    }

    @Test
    fun `square matches the desktop`() {
        val layout = coverShareLayout(CoverFormat.SQUARE, Settings())

        assertEquals(1080, layout.canvasWidth)
        assertEquals(1080, layout.canvasHeight)
        assertEquals(PixelRect(216, 114, 216 + 648, 114 + 648), layout.art)
        assertEquals(114 + 648 + 67, layout.text?.titleTop)
        assertEquals(864, layout.text?.maxWidth)
    }

    @Test
    fun `frame edges are the desktop's round(height over 540)`() {
        // _glass_frame_layer: 1920 / 540 = 3.56 -> 4 px; 1080 / 540 = 2 px.
        assertEquals(4f, coverShareLayout(CoverFormat.STORY, Settings()).frameEdgePx)
        assertEquals(2f, coverShareLayout(CoverFormat.SQUARE, Settings()).frameEdgePx)
    }

    @Test
    fun `art and text are centered top to bottom`() {
        for (format in CoverFormat.entries) {
            val layout = coverShareLayout(format, Settings())
            val above = layout.art.top
            val below = layout.canvasHeight - layout.text!!.bottom
            assertTrue(abs(above - below) <= 1, "$format: $above above, $below below")
        }
    }

    @Test
    fun `corner and shadow are the settings' pixels, as on the desktop`() {
        val layout = coverShareLayout(CoverFormat.STORY, Settings(cornerRadius = 30, shadowBlurRadius = 25))

        assertEquals(30f, layout.cornerRadiusPx)
        assertEquals(25f, layout.shadowBlurPx)
        assertEquals(12f, layout.shadowSpreadPx) // pad // 2
        assertEquals(8f, layout.shadowOffsetYPx)
    }

    @Test
    fun `the wallpaper style keeps the wallpaper look`() {
        val settings = Settings(backgroundStyle = BackgroundStyle.MESH, shareBackgroundStyle = BackgroundStyle.BLUR)

        assertSame(settings, coverShareSettings(settings, CoverStyle.WALLPAPER))
    }

    @Test
    fun `the custom style takes the share overrides`() {
        val settings = Settings(
            shareBackgroundStyle = BackgroundStyle.MESH,
            shareArtFrame = ArtFrame.SINGLE,
            shareArtGlow = false,
            shareTextCard = TextCard.GLASS,
            shareBlurStrength = 70,
            shareCornerRadius = 48,
        )

        val drawn = coverShareSettings(settings, CoverStyle.CUSTOM)

        assertEquals(BackgroundStyle.MESH, drawn.backgroundStyle)
        assertEquals(ArtFrame.SINGLE, drawn.artFrame)
        assertEquals(false, drawn.artGlow)
        assertEquals(TextCard.GLASS, drawn.textCard)
        assertEquals(70, drawn.blurStrength)
        assertEquals(48, drawn.cornerRadius)
    }

    @Test
    fun `share keys stay out of the base cache key`() {
        val phone = CanvasSpec(1080, 2400, PixelRect(0, 63, 1080, 2274), density = 2.625f)
        val shared = Settings(
            shareFormat = CoverFormat.SQUARE,
            shareStyle = CoverStyle.CUSTOM,
            shareBackgroundStyle = BackgroundStyle.MESH,
            shareCornerRadius = 90,
        )

        assertEquals(baseCacheKey("a1", phone, Settings()), baseCacheKey("a1", phone, shared))
    }
}
