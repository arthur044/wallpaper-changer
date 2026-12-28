package io.github.arthur044.wallpaperchanger.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.core.config.NotificationTint
import io.github.arthur044.wallpaperchanger.core.config.WidgetBackground
import io.github.arthur044.wallpaperchanger.core.render.Rgb

/** What the main screen shows of the pinned theme. */
data class PinnedThemeUi(
    val art: ImageBitmap?,
    val trackName: String?,
    val artistName: String?,
    val dominant: Rgb,
    val accents: List<Rgb>,
)

/**
 * The pinned theme: its preview, "use this song" (only for a track with
 * Spotify art on the wallpaper) and "clear". Android only.
 */
@Composable
internal fun PinnedThemeSection(state: MainUiState, callbacks: MainCallbacks) {
    Section(stringResource(R.string.theme_section)) {
        val theme = state.pinnedTheme
        if (theme != null) {
            ThemePreview(theme)
        } else {
            Text(
                stringResource(R.string.theme_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.canPinTheme) {
            FilledTonalButton(
                onClick = callbacks.onPinTheme,
                enabled = !state.pinningTheme,
                modifier = Modifier.fillMaxWidth().testTag(TAG_PIN_THEME),
            ) { Text(stringResource(if (state.pinningTheme) R.string.theme_pinning else R.string.theme_pin_button)) }
        }
        if (theme != null) {
            OutlinedButton(
                onClick = callbacks.onClearTheme,
                enabled = !state.pinningTheme,
                modifier = Modifier.fillMaxWidth().testTag(TAG_CLEAR_THEME),
            ) { Text(stringResource(R.string.theme_clear_button)) }
        }
        if (theme != null) {
            ChoiceRow(
                label = stringResource(R.string.theme_widget_background),
                options = listOf(
                    WidgetBackground.SOLID to stringResource(R.string.theme_widget_solid),
                    WidgetBackground.GRADIENT to stringResource(R.string.theme_widget_gradient),
                ),
                selected = state.settings.themeWidgetBackground,
                // Only the widget changes: the wallpaper is not redrawn.
                onSelect = { bg -> callbacks.onSettingsChange { it.copy(themeWidgetBackground = bg) } },
                tagPrefix = TAG_THEME_WIDGET_BACKGROUND,
            )
        }
        if (theme != null) {
            ChoiceRow(
                label = stringResource(R.string.theme_notification),
                options = listOf(
                    NotificationTint.OFF to stringResource(R.string.theme_notification_off),
                    NotificationTint.COLOR to stringResource(R.string.theme_notification_color),
                    NotificationTint.COLORIZED to stringResource(R.string.theme_notification_colorized),
                ),
                selected = state.settings.notificationTint,
                onSelect = { tint -> callbacks.onSettingsChange { it.copy(notificationTint = tint) } },
                tagPrefix = TAG_THEME_NOTIFICATION,
            )
            // Local mode runs without the foreground service, so there is no notification to tint.
            if (state.settings.useMediaSession && state.settings.localOnly) {
                Text(
                    stringResource(R.string.theme_notification_local_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(TAG_THEME_NOTIFICATION_LOCAL),
                )
            }
        }
        state.themeMessage?.let { ThemeMessage(it) }
    }
}

@Composable
private fun ThemePreview(theme: PinnedThemeUi) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.testTag(TAG_THEME_PREVIEW),
    ) {
        val description = stringResource(R.string.theme_art_description)
        if (theme.art != null) {
            Image(theme.art, description, contentScale = ContentScale.Crop, modifier = Modifier.size(THEME_ART_SIZE).clip(shape))
        } else {
            Box(Modifier.size(THEME_ART_SIZE).clip(shape).background(Color(theme.dominant.argb)))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
            theme.trackName?.let {
                Text(it, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            theme.artistName?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val swatches = stringResource(R.string.theme_colors_description)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.semantics { contentDescription = swatches },
            ) {
                (listOf(theme.dominant) + theme.accents.take(MAX_SWATCHES - 1)).forEach { color ->
                    Box(Modifier.size(SWATCH_SIZE).clip(CircleShape).background(Color(color.argb)))
                }
            }
        }
    }
}

@Composable
private fun ThemeMessage(@StringRes text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(TAG_THEME_MESSAGE),
    )
}

private val THEME_ART_SIZE = 64.dp
private val SWATCH_SIZE = 20.dp
private const val MAX_SWATCHES = 6

internal const val TAG_PIN_THEME = "pinTheme"
internal const val TAG_CLEAR_THEME = "clearTheme"
internal const val TAG_THEME_PREVIEW = "themePreview"
internal const val TAG_THEME_MESSAGE = "themeMessage"
internal const val TAG_THEME_WIDGET_BACKGROUND = "themeWidgetBackground"
internal const val TAG_THEME_NOTIFICATION = "themeNotification"
internal const val TAG_THEME_NOTIFICATION_LOCAL = "themeNotificationLocal"
