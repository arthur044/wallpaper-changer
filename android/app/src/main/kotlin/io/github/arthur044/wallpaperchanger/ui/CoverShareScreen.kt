package io.github.arthur044.wallpaperchanger.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.core.config.ArtFrame
import io.github.arthur044.wallpaperchanger.core.config.BackgroundStyle
import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.config.TextCard
import io.github.arthur044.wallpaperchanger.share.CoverUiState
import kotlin.math.roundToInt

class CoverShareCallbacks(
    val onBack: () -> Unit = {},
    val onChoose: (CoverFormat, CoverStyle) -> Unit = { _, _ -> },
    /** A custom-look change, as a settings transform. */
    val onLookChange: ((Settings) -> Settings) -> Unit = {},
    val onShare: () -> Unit = {},
)

/** "Share cover": a preview, the format and the look, and Share. Stateless like [MainContent]. */
@Composable
fun CoverShareScreen(state: CoverUiState, settings: Settings, callbacks: CoverShareCallbacks, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = callbacks.onBack) { Text(stringResource(R.string.share_back)) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.cover_title), style = MaterialTheme.typography.titleLarge)
                    val playing = state.nowPlaying
                    if (playing != null) {
                        Text(
                            listOfNotNull(playing.trackName, playing.artistName).joinToString(" — "),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // Side by side on a phone on its side, as on the lyrics screen.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth > maxHeight) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Preview(state, Modifier.weight(1f).fillMaxHeight())
                        Controls(state, settings, callbacks, Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    val previewHeight = min(PREVIEW_MAX_HEIGHT, maxHeight * PREVIEW_SHARE_OF_HEIGHT)
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Preview(state, Modifier.fillMaxWidth().heightIn(max = previewHeight))
                        Controls(state, settings, callbacks, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Preview(state: CoverUiState, modifier: Modifier) {
    val preview = state.preview
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            state.failed -> Text(
                stringResource(R.string.cover_failed),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag(TAG_COVER_MESSAGE),
            )
            preview != null -> {
                val image = remember(preview) { preview.asImageBitmap() }
                Image(
                    image,
                    stringResource(R.string.share_preview_description),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().testTag(TAG_COVER_PREVIEW),
                )
            }
            else -> CircularProgressIndicator(Modifier.testTag(TAG_COVER_LOADING))
        }
        if (preview != null && state.drawing) CircularProgressIndicator()
    }
}

// Scrolls, so the button below stays reachable on a short screen.
@Composable
private fun Controls(state: CoverUiState, settings: Settings, callbacks: CoverShareCallbacks, modifier: Modifier) {
    val onLook = callbacks.onLookChange
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            ChoiceRow(
                label = stringResource(R.string.cover_format),
                options = listOf(
                    CoverFormat.STORY to stringResource(R.string.cover_format_story),
                    CoverFormat.SQUARE to stringResource(R.string.cover_format_square),
                ),
                selected = state.format,
                onSelect = { callbacks.onChoose(it, state.style) },
                tagPrefix = TAG_COVER_FORMAT,
            )
            ChoiceRow(
                label = stringResource(R.string.cover_style),
                options = listOf(
                    CoverStyle.WALLPAPER to stringResource(R.string.cover_style_wallpaper),
                    CoverStyle.CUSTOM to stringResource(R.string.cover_style_custom),
                ),
                selected = state.style,
                onSelect = { callbacks.onChoose(state.format, it) },
                tagPrefix = TAG_COVER_STYLE,
            )
            if (state.style == CoverStyle.CUSTOM) CustomLook(settings, onLook)
        }
        if (state.saveFailed) Text(stringResource(R.string.share_save_failed), color = MaterialTheme.colorScheme.error)
        if (state.shareSheetFailed) Text(stringResource(R.string.share_sheet_failed), color = MaterialTheme.colorScheme.error)
        Button(
            onClick = callbacks.onShare,
            enabled = state.canShare,
            modifier = Modifier.fillMaxWidth().testTag(TAG_COVER_SHARE),
        ) { Text(stringResource(R.string.share_action)) }
    }
}

// The share_* keys, with the wallpaper's own controls and labels.
@Composable
private fun CustomLook(settings: Settings, onLook: ((Settings) -> Settings) -> Unit) {
    ChoiceRow(
        label = stringResource(R.string.main_background),
        options = listOf(
            BackgroundStyle.SOLID to stringResource(R.string.main_background_solid),
            BackgroundStyle.MESH to stringResource(R.string.main_background_mesh),
            BackgroundStyle.BLUR to stringResource(R.string.main_background_blur),
        ),
        selected = settings.shareBackgroundStyle,
        onSelect = { style -> onLook { it.copy(shareBackgroundStyle = style) } },
        tagPrefix = TAG_COVER_BACKGROUND,
    )
    if (settings.shareBackgroundStyle == BackgroundStyle.BLUR) {
        SettingSlider(
            label = stringResource(R.string.main_blur_strength),
            value = settings.shareBlurStrength.toFloat(),
            range = Settings.BLUR_STRENGTH_RANGE.let { it.first.toFloat()..it.last.toFloat() },
            display = { stringResource(R.string.value_number, it.roundToInt()) },
            onCommit = { v -> onLook { it.copy(shareBlurStrength = v.roundToInt()) } },
            tag = TAG_COVER_BLUR,
        )
    }
    ChoiceRow(
        label = stringResource(R.string.main_frame),
        options = listOf(
            ArtFrame.NONE to stringResource(R.string.main_frame_none),
            ArtFrame.SINGLE to stringResource(R.string.main_frame_single),
            ArtFrame.DOUBLE to stringResource(R.string.main_frame_double),
        ),
        selected = settings.shareArtFrame,
        onSelect = { frame -> onLook { it.copy(shareArtFrame = frame) } },
        tagPrefix = TAG_COVER_FRAME,
    )
    SwitchRow(
        label = stringResource(R.string.main_art_glow),
        checked = settings.shareArtGlow,
        onCheckedChange = { on -> onLook { it.copy(shareArtGlow = on) } },
        modifier = Modifier.testTag(TAG_COVER_GLOW),
    )
    SwitchRow(
        label = stringResource(R.string.main_glass_card),
        checked = settings.shareTextCard == TextCard.GLASS,
        onCheckedChange = { on -> onLook { it.copy(shareTextCard = if (on) TextCard.GLASS else TextCard.NONE) } },
        modifier = Modifier.testTag(TAG_COVER_GLASS),
    )
    SettingSlider(
        label = stringResource(R.string.main_corner_radius),
        value = settings.shareCornerRadius.toFloat(),
        range = Settings.SHARE_CORNER_RADIUS_RANGE.let { it.first.toFloat()..it.last.toFloat() },
        display = { stringResource(R.string.value_number, it.roundToInt()) },
        onCommit = { r -> onLook { it.copy(shareCornerRadius = r.roundToInt()) } },
        tag = TAG_COVER_CORNERS,
    )
}

private val PREVIEW_MAX_HEIGHT = 360.dp
private const val PREVIEW_SHARE_OF_HEIGHT = 0.45f
const val TAG_COVER_LOADING = "cover_loading"
const val TAG_COVER_MESSAGE = "cover_message"
const val TAG_COVER_PREVIEW = "cover_preview"
const val TAG_COVER_SHARE = "cover_share"
const val TAG_COVER_FORMAT = "cover_format"
const val TAG_COVER_STYLE = "cover_style"
const val TAG_COVER_BACKGROUND = "cover_background"
const val TAG_COVER_BLUR = "cover_blur"
const val TAG_COVER_FRAME = "cover_frame"
const val TAG_COVER_GLOW = "cover_glow"
const val TAG_COVER_GLASS = "cover_glass"
const val TAG_COVER_CORNERS = "cover_corners"
