package io.github.arthur044.wallpaperchanger.core.share

import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.render.PixelRect
import io.github.arthur044.wallpaperchanger.core.render.TextLayout
import io.github.arthur044.wallpaperchanger.core.render.WallpaperLayout
import kotlin.math.floor

/*
 * "Share cover": the track on the wallpaper as an image to post, story or
 * square, with the art, the track and the artist. Ported from the desktop's
 * share_card.py, not the wallpaper's layout: the image is seen on other
 * people's phones, so it has fixed pixel sizes instead of this screen's safe
 * area and dp floors. The numbers are the ones share_card.share_layout
 * produces (see CoverShareLayoutTest).
 */

/** Text sized as on a 1920-tall desktop canvas in both formats (SHARE_TYPE_HEIGHT). */
private const val TYPE_HEIGHT = 1920

// renderer._font_sizes and _layout_track_info, at TYPE_HEIGHT.
private const val TITLE_OF_HEIGHT = 0.035
private const val ARTIST_OF_HEIGHT = 0.024
private const val MIN_TITLE_PX = 24
private const val MIN_ARTIST_PX = 18
private const val GAP_ART_TO_TEXT_OF_HEIGHT = 0.035
private const val GAP_BETWEEN_LINES_OF_HEIGHT = 0.012
private const val TEXT_MAX_WIDTH_OF_WIDTH = 0.8
private const val SHADOW_OFFSET_PX = 8f
// _glass_frame_layer: max(1, round(canvas height / 540)).
private const val FRAME_EDGE_DIVISOR = 540.0

val CoverFormat.widthPx: Int get() = 1080
val CoverFormat.heightPx: Int get() = when (this) {
    CoverFormat.STORY -> 1920
    CoverFormat.SQUARE -> 1080
}

/** Art side as a fraction of the image width. */
private val CoverFormat.artOfWidth: Double get() = when (this) {
    CoverFormat.STORY -> 0.80
    CoverFormat.SQUARE -> 0.60
}

/** The settings to draw the image with: the wallpaper's look, or the share_* overrides. */
fun coverShareSettings(settings: Settings, style: CoverStyle): Settings = when (style) {
    CoverStyle.WALLPAPER -> settings
    CoverStyle.CUSTOM -> settings.copy(
        backgroundStyle = settings.shareBackgroundStyle,
        artFrame = settings.shareArtFrame,
        artGlow = settings.shareArtGlow,
        textCard = settings.shareTextCard,
        blurStrength = settings.shareBlurStrength,
        cornerRadius = settings.shareCornerRadius,
    )
}

/**
 * Art centered across, art plus text centered top to bottom. The line boxes
 * are the font sizes, so the block is the desktop's height to the pixel; the
 * renderer centers each line's glyphs in its box. Corner radius and shadow
 * are [settings]' pixels as they are, as on the desktop (the wallpaper's
 * layout scales them to its art instead).
 */
fun coverShareLayout(format: CoverFormat, settings: Settings): WallpaperLayout {
    val width = format.widthPx
    val height = format.heightPx
    val titleSize = maxOf(MIN_TITLE_PX, (TYPE_HEIGHT * TITLE_OF_HEIGHT).toInt())
    val artistSize = maxOf(MIN_ARTIST_PX, (TYPE_HEIGHT * ARTIST_OF_HEIGHT).toInt())
    val gapAbove = (TYPE_HEIGHT * GAP_ART_TO_TEXT_OF_HEIGHT).toInt()
    val gapBetween = (TYPE_HEIGHT * GAP_BETWEEN_LINES_OF_HEIGHT).toInt()
    val textHeight = gapAbove + titleSize + gapBetween + artistSize

    val art = floor(width * format.artOfWidth).toInt()
    val left = (width - art) / 2
    val top = maxOf(0, (height - art - textHeight) / 2)
    val artRect = PixelRect(left, top, left + art, top + art)
    val titleTop = artRect.bottom + gapAbove
    val artistTop = titleTop + titleSize + gapBetween
    val blur = settings.shadowBlurRadius.toFloat()
    return WallpaperLayout(
        canvasWidth = width,
        canvasHeight = height,
        art = artRect,
        cornerRadiusPx = settings.cornerRadius.toFloat().coerceAtMost(art / 2f),
        shadowBlurPx = blur,
        shadowSpreadPx = (settings.shadowBlurRadius / 2).toFloat(),
        shadowOffsetYPx = SHADOW_OFFSET_PX,
        text = TextLayout(
            titleSizePx = titleSize.toFloat(),
            artistSizePx = artistSize.toFloat(),
            titleTop = titleTop,
            artistTop = artistTop,
            bottom = artistTop + artistSize,
            maxWidth = (width * TEXT_MAX_WIDTH_OF_WIDTH).toInt(),
            centerX = left + art / 2,
        ),
        // Python's round() and rint() both round half to even.
        frameEdgePx = maxOf(1.0, Math.rint(height / FRAME_EDGE_DIVISOR)).toFloat(),
    )
}
