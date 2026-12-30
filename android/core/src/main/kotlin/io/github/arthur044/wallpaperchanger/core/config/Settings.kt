package io.github.arthur044.wallpaperchanger.core.config

import io.github.arthur044.wallpaperchanger.core.lyrics.BubblePosition
import io.github.arthur044.wallpaperchanger.core.lyrics.BubbleSide
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsBubbleSize
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * User configuration, the Android counterpart of the desktop `config.json`.
 * Keys keep the desktop names so a desktop config can be read as-is; desktop
 * keys with no Android meaning (redirect_uri, scope, fallback_resolution,
 * log_level, ...) are simply ignored on read.
 *
 * A new setting that changes the drawing must also go into baseCacheKey (if
 * it changes the base) and frameContent, or stale images will be reused.
 */
@Serializable
data class Settings(
    @SerialName("client_id") val clientId: String = "",
    // How often the Web API is polled for what's playing. This is the call that
    // can trip Spotify's rate limit (429), hence the floor in POLL_INTERVAL_SECONDS_RANGE.
    @SerialName("fallback_poll_interval_seconds") val webApiPollIntervalSeconds: Double = 25.0,
    @SerialName("art_size_pct") val artSizePct: Double = 0.68,
    @SerialName("corner_radius") val cornerRadius: Int = 16,
    @SerialName("shadow_blur_radius") val shadowBlurRadius: Int = 24,
    @SerialName("show_track_info") val showTrackInfo: Boolean = true,
    @SerialName("sync_lock_screen") val syncLockScreen: Boolean = false,
    // Vertical nudge of the art, as a fraction of screen height (negative = up),
    // so it can clear the lock screen clock.
    @SerialName("art_offset_y_pct") val artOffsetYPct: Double = 0.0,
    // Android's use_smtc: react to the local Spotify MediaSession instead of
    // polling. Off by default because it needs notification access (opt-in).
    @SerialName("use_media_session") val useMediaSession: Boolean = false,
    @SerialName("paused") val paused: Boolean = false,
    // Android only: the user turned syncing on, so it is brought back after a
    // reboot or an app update. Stays on when the session expires, so a new
    // login resumes it.
    @SerialName("sync_enabled") val syncEnabled: Boolean = false,
    // Android only: the first-run guide was finished (optional steps may have
    // been skipped), so it isn't shown again on every launch.
    @SerialName("onboarding_done") val onboardingDone: Boolean = false,
    // Android only: with useMediaSession on, run from the notification listener
    // alone - no foreground service, no ongoing notification, and no polling
    // when nothing plays on this phone.
    @SerialName("local_only") val localOnly: Boolean = false,
    @SerialName("background_style") val backgroundStyle: BackgroundStyle = BackgroundStyle.SOLID,
    // The art's shadow in its most vivid color instead of black.
    @SerialName("art_glow") val artGlow: Boolean = false,
    @SerialName("text_card") val textCard: TextCard = TextCard.NONE,
    @SerialName("art_frame") val artFrame: ArtFrame = ArtFrame.NONE,
    // How much the "blur" background is blurred: 0 nearly sharp, 100 a cloud of
    // color; 26 is the original look. The edge darkening stays fixed.
    @SerialName("blur_strength") val blurStrength: Int = DEFAULT_BLUR_STRENGTH,
    // Android only: show the wallpaper through the app's own live wallpaper,
    // which fades between images; a static wallpaper blinks black on every change.
    @SerialName("smooth_transition") val smoothTransition: Boolean = false,
    // "Share cover": the track on the wallpaper as an image to post. The last
    // format picked on its screen, and the look: the wallpaper's own, or the
    // share_* overrides below (same values as the wallpaper's keys). None of
    // these is in baseCacheKey: the share image is never cached.
    @SerialName("share_format") val shareFormat: CoverFormat = CoverFormat.STORY,
    @SerialName("share_style") val shareStyle: CoverStyle = CoverStyle.WALLPAPER,
    @SerialName("share_background_style") val shareBackgroundStyle: BackgroundStyle = BackgroundStyle.BLUR,
    @SerialName("share_art_frame") val shareArtFrame: ArtFrame = ArtFrame.NONE,
    @SerialName("share_art_glow") val shareArtGlow: Boolean = true,
    @SerialName("share_text_card") val shareTextCard: TextCard = TextCard.NONE,
    @SerialName("share_blur_strength") val shareBlurStrength: Int = DEFAULT_SHARE_BLUR_STRENGTH,
    // Pixels of the 1080-wide share image, as on the desktop (not scaled like corner_radius).
    @SerialName("share_corner_radius") val shareCornerRadius: Int = DEFAULT_SHARE_CORNER_RADIUS,
    // Android only: the pinned theme widget's background. The widget is not the
    // wallpaper, so this stays out of baseCacheKey and frameContent.
    @SerialName("theme_widget_background") val themeWidgetBackground: WidgetBackground = WidgetBackground.SOLID,
    // Android only: whether the pinned theme tints the sync notification. Off
    // keeps the notification as it was; not a drawing setting.
    @SerialName("notification_tint") val notificationTint: NotificationTint = NotificationTint.OFF,
    // Android only: the floating lyrics bubble over other apps (needs "Display
    // over other apps"), the Android counterpart of the desktop's floating
    // lyrics widget. Its size, and where it was left: the side and its top as
    // a fraction (0..1) of the height it can move in, so it lands in the same
    // place after a rotation. Not drawing settings.
    @SerialName("lyrics_bubble") val lyricsBubble: Boolean = false,
    @SerialName("lyrics_bubble_size") val lyricsBubbleSize: LyricsBubbleSize = LyricsBubbleSize.MEDIUM,
    @SerialName("lyrics_bubble_side") val lyricsBubbleSide: BubbleSide = BubbleSide.RIGHT,
    @SerialName("lyrics_bubble_y") val lyricsBubbleY: Double = DEFAULT_LYRICS_BUBBLE_Y,
) {
    val lyricsBubblePosition: BubblePosition get() = BubblePosition(lyricsBubbleSide, lyricsBubbleY.toFloat())

    val webApiPollInterval: Duration get() = webApiPollIntervalSeconds.seconds

    /** Clamps each out-of-range value on its own, keeping the rest intact. */
    fun sanitized(): Settings = copy(
        clientId = clientId.trim(),
        webApiPollIntervalSeconds = webApiPollIntervalSeconds.clampOr(POLL_INTERVAL_SECONDS_RANGE, DEFAULTS.webApiPollIntervalSeconds),
        artSizePct = artSizePct.clampOr(ART_SIZE_PCT_RANGE, DEFAULTS.artSizePct),
        cornerRadius = cornerRadius.coerceIn(CORNER_RADIUS_RANGE),
        shadowBlurRadius = shadowBlurRadius.coerceIn(BLUR_RADIUS_RANGE),
        artOffsetYPct = artOffsetYPct.clampOr(ART_OFFSET_Y_PCT_RANGE, DEFAULTS.artOffsetYPct),
        blurStrength = blurStrength.coerceIn(BLUR_STRENGTH_RANGE),
        shareBlurStrength = shareBlurStrength.coerceIn(BLUR_STRENGTH_RANGE),
        shareCornerRadius = shareCornerRadius.coerceIn(SHARE_CORNER_RADIUS_RANGE),
        lyricsBubbleY = lyricsBubbleY.clampOr(0.0..1.0, DEFAULTS.lyricsBubbleY),
    )

    companion object {
        val POLL_INTERVAL_SECONDS_RANGE = 10.0..300.0
        val ART_SIZE_PCT_RANGE = 0.2..0.95
        val CORNER_RADIUS_RANGE = 0..200
        val BLUR_RADIUS_RANGE = 0..200
        val ART_OFFSET_Y_PCT_RANGE = -0.4..0.4
        val BLUR_STRENGTH_RANGE = 0..100
        const val DEFAULT_BLUR_STRENGTH = 26
        // The desktop's SHARE_CORNER_RADIUS_RANGE and share defaults.
        val SHARE_CORNER_RADIUS_RANGE = 0..120
        const val DEFAULT_SHARE_BLUR_STRENGTH = 40
        const val DEFAULT_SHARE_CORNER_RADIUS = 24
        const val DEFAULT_LYRICS_BUBBLE_Y = 0.3

        private val DEFAULTS = Settings()
    }
}

// coerceIn passes NaN straight through, so NaN falls back to the default instead.
private fun Double.clampOr(range: ClosedFloatingPointRange<Double>, default: Double): Double =
    if (isNaN()) default else coerceIn(range)
