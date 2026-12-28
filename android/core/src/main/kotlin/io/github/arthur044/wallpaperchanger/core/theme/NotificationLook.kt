package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.config.NotificationTint
import io.github.arthur044.wallpaperchanger.core.render.Rgb

/** The sync notification's tint: [color] for setColor (null: none), [colorized] for setColorized. */
data class NotificationLook(val color: Rgb?, val colorized: Boolean) {
    companion object {
        /** The notification as it was before the pinned theme. */
        val PLAIN = NotificationLook(null, false)
    }
}

/** The notification's tint for [theme] and the user's [tint]; plain without a theme or with the option off. */
fun notificationLook(theme: PinnedTheme?, tint: NotificationTint): NotificationLook = when {
    theme == null -> NotificationLook.PLAIN
    tint == NotificationTint.OFF -> NotificationLook.PLAIN
    tint == NotificationTint.COLOR -> NotificationLook(theme.dominant, colorized = false)
    else -> NotificationLook(theme.dominant, colorized = true)
}
