package io.github.arthur044.wallpaperchanger.sync

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import io.github.arthur044.wallpaperchanger.MainActivity

/** Opens the app from a Quick Settings tile and collapses the panel. */
internal fun TileService.openApp() {
    val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    } else {
        // The PendingIntent overload only exists from Android 14; below it this is the only way.
        @Suppress("DEPRECATION")
        @SuppressLint("StartActivityAndCollapseDeprecated")
        startActivityAndCollapse(intent)
    }
}
