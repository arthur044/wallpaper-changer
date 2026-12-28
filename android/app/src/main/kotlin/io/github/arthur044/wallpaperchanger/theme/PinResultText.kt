package io.github.arthur044.wallpaperchanger.theme

import androidx.annotation.StringRes
import io.github.arthur044.wallpaperchanger.R

/** The short line the main screen shows after a pin request. */
@StringRes
fun PinResult.message(): Int = when (this) {
    is PinResult.Pinned -> R.string.theme_pinned
    PinResult.NotPinnable -> R.string.theme_not_pinnable
    PinResult.Offline -> R.string.theme_offline
    PinResult.NotSaved -> R.string.theme_not_saved
    PinResult.Failed -> R.string.theme_failed
}
