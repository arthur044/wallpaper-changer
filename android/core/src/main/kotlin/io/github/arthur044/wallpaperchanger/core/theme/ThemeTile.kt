package io.github.arthur044.wallpaperchanger.core.theme

import io.github.arthur044.wallpaperchanger.core.NowPlaying

/** How the pinned theme Quick Settings tile shows. */
enum class ThemeTileState {
    /** A theme is pinned. */
    ACTIVE,

    /** No theme, but the track on the wallpaper can be pinned. */
    INACTIVE,

    /** No theme and nothing to pin. */
    UNAVAILABLE,
}

/** What a tap on the tile does. */
sealed interface ThemeTileAction {
    data class Pin(val track: NowPlaying) : ThemeTileAction

    data object Clear : ThemeTileAction

    /** Nothing to pin known yet (the process may have just started for the tap): the app. */
    data object OpenApp : ThemeTileAction
}

/** The tile for [theme] and [target], the track on the wallpaper (shareTarget). */
fun themeTileState(theme: PinnedTheme?, target: NowPlaying?): ThemeTileState = when {
    theme != null -> ThemeTileState.ACTIVE
    canPinTheme(target) -> ThemeTileState.INACTIVE
    else -> ThemeTileState.UNAVAILABLE
}

/**
 * A tap is a toggle: it clears a pinned theme, else pins [target]. It never
 * swaps one theme for another: a tap that silently replaces the pinned look
 * is easy to make by mistake, and the app shows the new one before it is
 * applied.
 */
fun themeTileAction(theme: PinnedTheme?, target: NowPlaying?): ThemeTileAction = when {
    theme != null -> ThemeTileAction.Clear
    target != null && canPinTheme(target) -> ThemeTileAction.Pin(target)
    else -> ThemeTileAction.OpenApp
}
