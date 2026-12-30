package io.github.arthur044.wallpaperchanger.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.core.config.ArtFrame
import io.github.arthur044.wallpaperchanger.core.config.BackgroundStyle
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.core.config.TextCard
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsBubbleSize
import io.github.arthur044.wallpaperchanger.core.sync.SyncStatus
import io.github.arthur044.wallpaperchanger.core.update.UpdateState
import io.github.arthur044.wallpaperchanger.sync.describe
import kotlin.math.roundToInt

data class MainUiState(
    val syncEnabled: Boolean,
    val status: SyncStatus,
    val signedIn: Boolean,
    val settings: Settings,
    val art: ImageBitmap? = null,
    /** Whether the user granted notification access, which "react instantly" needs. */
    val notificationAccess: Boolean = false,
    /** Whether "Display over other apps" is granted, which the lyrics bubble needs. */
    val overlayPermission: Boolean = false,
    /** Whether the home screen shows this app's live wallpaper, which the smooth transition needs. */
    val liveWallpaperActive: Boolean = false,
    /** Debug builds only: the link to the debug and spike screens. */
    val showDebugTools: Boolean = false,
    /** The update section; null hides it (previews, tests). */
    val update: UpdateState? = null,
    /** The installer's confirmation screen can be reopened. */
    val updateConfirmationPending: Boolean = false,
    /** A track is on the wallpaper, so its lyrics can be shared. */
    val canShareLyrics: Boolean = false,
    /** A track with Spotify art is on the wallpaper (the same track the lyrics share uses). */
    val canShareCover: Boolean = false,
    /** The same track has an album and Spotify art, so it can become the pinned theme. */
    val canPinTheme: Boolean = false,
    /** The pinned theme, or null when none is pinned. */
    val pinnedTheme: PinnedThemeUi? = null,
    /** A pin or clear is under way. */
    val pinningTheme: Boolean = false,
    /** The outcome of the last pin or clear, as a string resource. */
    @StringRes val themeMessage: Int? = null,
)

class MainCallbacks(
    val onSyncEnabledChange: (Boolean) -> Unit = {},
    val onSyncNow: () -> Unit = {},
    /** A change that alters the picture: saved, then the wallpaper is redrawn. */
    val onLookChange: ((Settings) -> Settings) -> Unit = {},
    /** A change that doesn't alter the picture: just saved. */
    val onSettingsChange: ((Settings) -> Settings) -> Unit = {},
    val onInstantChange: (Boolean) -> Unit = {},
    val onLocalOnlyChange: (Boolean) -> Unit = {},
    val onGrantNotificationAccess: () -> Unit = {},
    /** Turning it on without "Display over other apps" opens that system page first. */
    val onLyricsBubbleChange: (Boolean) -> Unit = {},
    /** Saved and redrawn like a look change; turning it on also opens the live wallpaper picker. */
    val onSmoothTransitionChange: (Boolean) -> Unit = {},
    val onPickLiveWallpaper: () -> Unit = {},
    val onConnect: () -> Unit = {},
    val onOpenDebug: () -> Unit = {},
    val onShareLyrics: () -> Unit = {},
    val onShareCover: () -> Unit = {},
    val onPinTheme: () -> Unit = {},
    val onClearTheme: () -> Unit = {},
    val update: UpdateCallbacks = UpdateCallbacks(),
)

/** The main screen, stateless: everything comes in through [state] and goes out through [callbacks]. */
@Composable
fun MainContent(state: MainUiState, callbacks: MainCallbacks, modifier: Modifier = Modifier) {
    // Phones use the full width; tablets and unfolded foldables get a readable column.
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .widthIn(max = MAX_CONTENT_WIDTH)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
            if (!state.signedIn) SignedOutCard(callbacks.onConnect)
            StatusCard(state, callbacks)
            PinnedThemeSection(state, callbacks)
            LookSection(state, callbacks)
            InstantSection(state, callbacks)
            LyricsBubbleSection(state, callbacks)
            AdvancedSection(state.settings, callbacks.onSettingsChange)
            state.update?.let { UpdateSection(it, callbacks.update, state.updateConfirmationPending) }
            // Kept in the code, but only reachable from a debug build.
            if (state.showDebugTools) {
                TextButton(onClick = callbacks.onOpenDebug, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.main_debug_tools))
                }
            }
        }
    }
}

@Composable
private fun SignedOutCard(onConnect: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Text(
                stringResource(R.string.main_signed_out_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onConnect) { Text(stringResource(R.string.main_signed_out_action)) }
        }
    }
}

@Composable
private fun StatusCard(state: MainUiState, callbacks: MainCallbacks) {
    val statusText = if (state.syncEnabled) state.status.describe(LocalContext.current) else stringResource(R.string.sync_status_off)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AlbumArt(state.art)
                Text(statusText, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag(TAG_STATUS))
            }
            SwitchRow(
                label = stringResource(R.string.main_sync_switch),
                checked = state.syncEnabled,
                onCheckedChange = callbacks.onSyncEnabledChange,
                modifier = Modifier.testTag(TAG_SYNC_SWITCH),
            )
            FilledTonalButton(
                onClick = callbacks.onSyncNow,
                enabled = state.syncEnabled,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.main_sync_now)) }
            if (state.canShareLyrics) {
                OutlinedButton(
                    onClick = callbacks.onShareLyrics,
                    modifier = Modifier.fillMaxWidth().testTag(TAG_SHARE_LYRICS),
                ) { Text(stringResource(R.string.share_lyrics_button)) }
            }
            if (state.canShareCover) {
                OutlinedButton(
                    onClick = callbacks.onShareCover,
                    modifier = Modifier.fillMaxWidth().testTag(TAG_SHARE_COVER),
                ) { Text(stringResource(R.string.cover_button)) }
            }
        }
    }
}

@Composable
private fun AlbumArt(art: ImageBitmap?) {
    val shape = RoundedCornerShape(12.dp)
    val description = stringResource(R.string.main_art_description)
    if (art != null) {
        Image(art, description, contentScale = ContentScale.Crop, modifier = Modifier.size(ART_SIZE).clip(shape))
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(ART_SIZE).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Icon(painterResource(R.drawable.ic_stat_sync), description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LookSection(state: MainUiState, callbacks: MainCallbacks) {
    val settings = state.settings
    val onLookChange = callbacks.onLookChange
    Section(stringResource(R.string.main_section_look)) {
        SettingSlider(
            label = stringResource(R.string.main_art_size),
            value = (settings.artSizePct * 100).toFloat(),
            range = Settings.ART_SIZE_PCT_RANGE.toPercentRange(),
            display = { stringResource(R.string.value_percent, it.roundToInt()) },
            onCommit = { pct -> onLookChange { it.copy(artSizePct = pct.roundToInt() / 100.0) } },
            tag = TAG_ART_SIZE,
        )
        SettingSlider(
            label = stringResource(R.string.main_corner_radius),
            value = settings.cornerRadius.toFloat(),
            range = Settings.CORNER_RADIUS_RANGE.toFloatRange(),
            display = { stringResource(R.string.value_number, it.roundToInt()) },
            onCommit = { r -> onLookChange { it.copy(cornerRadius = r.roundToInt()) } },
            tag = TAG_CORNERS,
        )
        SettingSlider(
            label = stringResource(R.string.main_shadow),
            value = settings.shadowBlurRadius.toFloat(),
            range = Settings.BLUR_RADIUS_RANGE.toFloatRange(),
            display = { stringResource(R.string.value_number, it.roundToInt()) },
            onCommit = { b -> onLookChange { it.copy(shadowBlurRadius = b.roundToInt()) } },
            tag = TAG_SHADOW,
        )
        ChoiceRow(
            label = stringResource(R.string.main_background),
            options = listOf(
                BackgroundStyle.SOLID to stringResource(R.string.main_background_solid),
                BackgroundStyle.MESH to stringResource(R.string.main_background_mesh),
                BackgroundStyle.BLUR to stringResource(R.string.main_background_blur),
            ),
            selected = settings.backgroundStyle,
            onSelect = { style -> onLookChange { it.copy(backgroundStyle = style) } },
            tagPrefix = TAG_BACKGROUND,
        )
        if (settings.backgroundStyle == BackgroundStyle.BLUR) {
            SettingSlider(
                label = stringResource(R.string.main_blur_strength),
                value = settings.blurStrength.toFloat(),
                range = Settings.BLUR_STRENGTH_RANGE.toFloatRange(),
                display = { stringResource(R.string.value_number, it.roundToInt()) },
                onCommit = { v -> onLookChange { it.copy(blurStrength = v.roundToInt()) } },
                tag = TAG_BLUR_STRENGTH,
            )
        }
        ChoiceRow(
            label = stringResource(R.string.main_frame),
            options = listOf(
                ArtFrame.NONE to stringResource(R.string.main_frame_none),
                ArtFrame.SINGLE to stringResource(R.string.main_frame_single),
                ArtFrame.DOUBLE to stringResource(R.string.main_frame_double),
            ),
            selected = settings.artFrame,
            onSelect = { frame -> onLookChange { it.copy(artFrame = frame) } },
            tagPrefix = TAG_FRAME,
        )
        SwitchRow(
            label = stringResource(R.string.main_art_glow),
            checked = settings.artGlow,
            onCheckedChange = { on -> onLookChange { it.copy(artGlow = on) } },
            modifier = Modifier.testTag(TAG_GLOW),
        )
        SwitchRow(
            label = stringResource(R.string.main_glass_card),
            checked = settings.textCard == TextCard.GLASS,
            onCheckedChange = { on -> onLookChange { it.copy(textCard = if (on) TextCard.GLASS else TextCard.NONE) } },
            // The card wraps the song and artist: without them there is nothing to put on it.
            enabled = settings.showTrackInfo,
            modifier = Modifier.testTag(TAG_GLASS),
        )
        SwitchRow(
            label = stringResource(R.string.main_smooth_transition),
            checked = settings.smoothTransition,
            onCheckedChange = callbacks.onSmoothTransitionChange,
            modifier = Modifier.testTag(TAG_SMOOTH),
        )
        if (settings.smoothTransition && !state.liveWallpaperActive) {
            // Until it is picked, the wallpaper still changes the old way.
            Text(
                stringResource(R.string.main_smooth_transition_pick_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = callbacks.onPickLiveWallpaper, modifier = Modifier.testTag(TAG_PICK_LIVE)) {
                Text(stringResource(R.string.main_pick_live_wallpaper))
            }
        }
        SettingSlider(
            label = stringResource(R.string.main_offset),
            value = (settings.artOffsetYPct * 100).toFloat(),
            range = Settings.ART_OFFSET_Y_PCT_RANGE.toPercentRange(),
            display = { stringResource(R.string.value_signed_percent, it.roundToInt()) },
            onCommit = { pct -> onLookChange { it.copy(artOffsetYPct = pct.roundToInt() / 100.0) } },
            tag = TAG_OFFSET,
        )
        SwitchRow(
            label = stringResource(R.string.main_show_track_info),
            checked = settings.showTrackInfo,
            onCheckedChange = { on -> onLookChange { it.copy(showTrackInfo = on) } },
            modifier = Modifier.testTag(TAG_TRACK_INFO),
        )
        SwitchRow(
            label = stringResource(R.string.main_sync_lock_screen),
            checked = settings.syncLockScreen,
            onCheckedChange = { on -> onLookChange { it.copy(syncLockScreen = on) } },
            modifier = Modifier.testTag(TAG_LOCK_SCREEN),
        )
    }
}

@Composable
private fun AdvancedSection(settings: Settings, onSettingsChange: ((Settings) -> Settings) -> Unit) {
    Section(stringResource(R.string.main_section_advanced)) {
        SettingSlider(
            label = stringResource(R.string.main_poll_interval),
            value = settings.webApiPollIntervalSeconds.toFloat(),
            range = Settings.POLL_INTERVAL_SECONDS_RANGE.let { it.start.toFloat()..it.endInclusive.toFloat() },
            display = { stringResource(R.string.value_seconds, it.roundToInt()) },
            onCommit = { s -> onSettingsChange { it.copy(webApiPollIntervalSeconds = s.roundToInt().toDouble()) } },
            tag = TAG_POLL,
        )
        Text(
            stringResource(R.string.main_poll_interval_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InstantSection(state: MainUiState, callbacks: MainCallbacks) {
    Section(stringResource(R.string.main_media_session)) {
        SwitchRow(
            label = stringResource(R.string.main_media_session),
            checked = state.settings.useMediaSession && state.notificationAccess,
            onCheckedChange = { on ->
                if (on && !state.notificationAccess) callbacks.onGrantNotificationAccess() else callbacks.onInstantChange(on)
            },
            modifier = Modifier.testTag(TAG_MEDIA_SESSION),
        )
        Text(
            stringResource(R.string.main_media_session_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.settings.useMediaSession && !state.notificationAccess) {
            TextButton(onClick = callbacks.onGrantNotificationAccess, modifier = Modifier.testTag(TAG_GRANT_ACCESS)) {
                Text(stringResource(R.string.main_media_session_grant))
            }
        }
        // Only offered once the instant path is actually working: it is what carries the sync.
        if (state.settings.useMediaSession && state.notificationAccess) {
            SwitchRow(
                label = stringResource(R.string.main_local_only),
                checked = state.settings.localOnly,
                onCheckedChange = callbacks.onLocalOnlyChange,
                modifier = Modifier.testTag(TAG_LOCAL_ONLY),
            )
            Text(
                stringResource(R.string.main_local_only_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LyricsBubbleSection(state: MainUiState, callbacks: MainCallbacks) {
    val on = state.settings.lyricsBubble && state.overlayPermission
    Section(stringResource(R.string.main_lyrics_bubble)) {
        SwitchRow(
            label = stringResource(R.string.main_lyrics_bubble),
            checked = on,
            onCheckedChange = callbacks.onLyricsBubbleChange,
            modifier = Modifier.testTag(TAG_LYRICS_BUBBLE),
        )
        Text(
            stringResource(R.string.main_lyrics_bubble_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // It follows the line through the phone's own Spotify session.
        if (on && !(state.settings.useMediaSession && state.notificationAccess)) {
            Text(
                stringResource(R.string.main_lyrics_bubble_needs_instant),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(TAG_LYRICS_BUBBLE_NEEDS_INSTANT),
            )
        }
        if (on) {
            ChoiceRow(
                label = stringResource(R.string.main_lyrics_bubble_size),
                options = listOf(
                    LyricsBubbleSize.SMALL to stringResource(R.string.main_lyrics_bubble_small),
                    LyricsBubbleSize.MEDIUM to stringResource(R.string.main_lyrics_bubble_medium),
                    LyricsBubbleSize.LARGE to stringResource(R.string.main_lyrics_bubble_large),
                ),
                selected = state.settings.lyricsBubbleSize,
                onSelect = { size -> callbacks.onSettingsChange { it.copy(lyricsBubbleSize = size) } },
                tagPrefix = TAG_LYRICS_BUBBLE_SIZE,
            )
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

private fun ClosedFloatingPointRange<Double>.toPercentRange() = (start * 100).toFloat()..(endInclusive * 100).toFloat()

private fun IntRange.toFloatRange() = first.toFloat()..last.toFloat()

internal val MAX_CONTENT_WIDTH = 600.dp
private val ART_SIZE = 88.dp

internal const val TAG_STATUS = "status"
internal const val TAG_SYNC_SWITCH = "syncSwitch"
internal const val TAG_SHARE_LYRICS = "shareLyrics"
internal const val TAG_SHARE_COVER = "shareCover"
internal const val TAG_ART_SIZE = "artSize"
internal const val TAG_CORNERS = "corners"
internal const val TAG_SHADOW = "shadow"
internal const val TAG_OFFSET = "offset"
internal const val TAG_BACKGROUND = "background"
internal const val TAG_FRAME = "frame"
internal const val TAG_BLUR_STRENGTH = "blurStrength"
internal const val TAG_GLOW = "artGlow"
internal const val TAG_GLASS = "glassCard"
internal const val TAG_SMOOTH = "smoothTransition"
internal const val TAG_PICK_LIVE = "pickLiveWallpaper"
internal const val TAG_TRACK_INFO = "trackInfo"
internal const val TAG_LOCK_SCREEN = "lockScreen"
internal const val TAG_POLL = "pollInterval"
internal const val TAG_MEDIA_SESSION = "mediaSession"
internal const val TAG_GRANT_ACCESS = "grantAccess"
internal const val TAG_LOCAL_ONLY = "localOnly"
internal const val TAG_LYRICS_BUBBLE = "lyricsBubble"
internal const val TAG_LYRICS_BUBBLE_SIZE = "lyricsBubbleSize"
internal const val TAG_LYRICS_BUBBLE_NEEDS_INSTANT = "lyricsBubbleNeedsInstant"
