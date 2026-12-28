package io.github.arthur044.wallpaperchanger.core.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Stored under the desktop's config.json values, so either config reads the
// other. An unknown value falls back to the field's default on read
// (SettingsSerializer's coerceInputValues) instead of failing the whole file.

/** What fills the canvas around the art. */
@Serializable
enum class BackgroundStyle {
    /** The art's dominant color: the original look. */
    @SerialName("solid") SOLID,

    /** A soft gradient of 2-4 of the art's colors. */
    @SerialName("mesh") MESH,

    /** The art itself covering the screen, blurred and darkened toward the edges. */
    @SerialName("blur") BLUR,
}

/** Glass rims around the art, which shrinks to fit them. */
@Serializable
enum class ArtFrame {
    @SerialName("none") NONE,

    @SerialName("single") SINGLE,

    @SerialName("double") DOUBLE,
}

/** What sits behind the track text. */
@Serializable
enum class TextCard {
    @SerialName("none") NONE,

    /** A frosted-glass card over the background. */
    @SerialName("glass") GLASS,
}

/** The "share cover" image's shape (desktop share_format). */
@Serializable
enum class CoverFormat {
    /** 1080x1920, Instagram Stories' frame. */
    @SerialName("story") STORY,

    /** 1080x1080. */
    @SerialName("square") SQUARE,
}

/** The "share cover" image's look (desktop share_style). */
@Serializable
enum class CoverStyle {
    /** The wallpaper's own look. */
    @SerialName("wallpaper") WALLPAPER,

    /** The share_* overrides. */
    @SerialName("custom") CUSTOM,
}

/** The pinned theme widget's background (Android only, theme_widget_background). */
@Serializable
enum class WidgetBackground {
    /** The theme's background color. */
    @SerialName("solid") SOLID,

    /** From the background color to the theme's first accent. */
    @SerialName("gradient") GRADIENT,
}

/** How the pinned theme tints the sync notification (Android only, notification_tint). */
@Serializable
enum class NotificationTint {
    /** The system's own look, as before the pinned theme. */
    @SerialName("off") OFF,

    /** The theme's background color as the notification's accent (setColor). */
    @SerialName("color") COLOR,

    /** The whole notification in that color (setColorized). */
    @SerialName("colorized") COLORIZED,
}
