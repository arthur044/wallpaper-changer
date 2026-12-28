package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.config.WidgetBackground
import io.github.arthur044.wallpaperchanger.core.render.Rgb
import io.github.arthur044.wallpaperchanger.core.render.textColorFor

/** Where a tap on the pinned theme widget may go, most specific first. */
sealed interface WidgetTap {
    /** The pinned track in Spotify. */
    data class SpotifyTrack(val uri: String) : WidgetTap

    /** Spotify's own start screen. */
    data object SpotifyApp : WidgetTap

    /** This app. */
    data object OpenApp : WidgetTap
}

/**
 * What a widget tap tries, in order, each one only if the one before can't be
 * opened (Spotify not installed): the track, Spotify, this app. Without a
 * theme it opens this app, to pin one. The track id goes into the URI only
 * if it is a Spotify id (base62), never anything else that was stored.
 */
fun widgetTapTargets(theme: PinnedTheme?): List<WidgetTap> = widgetTapTargets(theme != null, theme?.trackId)

/**
 * [widgetTapTargets] from what the widget was drawn with: whether a theme was
 * pinned and its track id. The widget carries these in its tap, so a tap that
 * starts the process opens the right target before the theme is read from disk.
 */
fun widgetTapTargets(hasTheme: Boolean, trackId: String?): List<WidgetTap> {
    if (!hasTheme) return listOf(WidgetTap.OpenApp)
    val track = trackId?.takeIf { SPOTIFY_ID.matches(it) }
    return listOfNotNull(
        track?.let { WidgetTap.SpotifyTrack("spotify:track:$it") },
        WidgetTap.SpotifyApp,
        WidgetTap.OpenApp,
    )
}

/** The widget's background: [start] to [end], left to right (the same color twice when solid). */
data class WidgetColors(val start: Rgb, val end: Rgb, val text: Rgb)

/**
 * The widget's colors for [theme]: the background color, or a gradient from
 * it to the first accent. The text sits on the start side, so its color is
 * picked for that color, as the wallpaper picks its own.
 */
fun widgetColors(theme: PinnedTheme, background: WidgetBackground): WidgetColors {
    val end = when (background) {
        WidgetBackground.SOLID -> theme.dominant
        WidgetBackground.GRADIENT -> theme.accents.firstOrNull() ?: theme.dominant
    }
    return WidgetColors(theme.dominant, end, textColorFor(theme.dominant))
}

/**
 * The power-of-two decode subsampling that keeps a [width] x [height] image's
 * longer side at or above [maxSide], so it is then scaled down, not up.
 */
fun widgetArtSampleSize(width: Int, height: Int, maxSide: Int = WIDGET_ART_MAX_SIDE): Int {
    var sample = 1
    while (maxOf(width, height) / (sample * 2) >= maxSide) sample *= 2
    return sample
}

/**
 * The cover's longest side in the widget. A RemoteViews bitmap travels over
 * IPC to the launcher, so it is kept small: 300 x 300 ARGB is ~350 KB.
 */
const val WIDGET_ART_MAX_SIDE = 300

private val SPOTIFY_ID = Regex("[A-Za-z0-9]{22}")
