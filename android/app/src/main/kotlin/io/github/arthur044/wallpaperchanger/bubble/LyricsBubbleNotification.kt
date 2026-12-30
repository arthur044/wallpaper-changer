package io.github.arthur044.wallpaperchanger.bubble

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.arthur044.wallpaperchanger.MainActivity
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.WallpaperApp

/**
 * The lyrics bubble's own notification, posted only in local mode while the
 * bubble is up: there is no sync notification there to carry "Hide". Silent,
 * minimum importance. With the sync service running, its notification
 * carries the same action instead ([hideAction]).
 */
internal class LyricsBubbleNotification(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)
    private var posted = false

    /** Posts it when [show] is true, removes it otherwise. Main thread. */
    fun update(show: Boolean) {
        if (show == posted) return
        if (!show) {
            manager.cancel(ID)
            posted = false
            return
        }
        // Without the permission (Android 13+) the bubble still works; only the action is missing.
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_MIN)
                .setName(context.getString(R.string.lyrics_bubble_channel_name))
                .setDescription(context.getString(R.string.lyrics_bubble_channel_description))
                .setShowBadge(false)
                .build(),
        )
        val open = PendingIntent.getActivity(context, REQUEST_OPEN, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(context.getString(R.string.lyrics_bubble_notification_title))
            .setSilent(true)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.lyrics_bubble_action_hide), hideAction(context))
            .build()
        manager.notify(ID, notification)
        posted = true
    }

    companion object {
        private const val ID = 3 // after SyncNotifications' 1 and 2
        private const val CHANNEL_ID = "lyrics_bubble"
        private const val REQUEST_OPEN = 0
        private const val REQUEST_HIDE = 10

        /** "Hide": the bubble goes away until the next track. Shared with the sync notification. */
        fun hideAction(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_HIDE,
            Intent(context, LyricsBubbleHideReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** The "Hide" action of the bubble's notification and the sync notification. Not exported: only our PendingIntent reaches it. */
class LyricsBubbleHideReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as WallpaperApp).container.lyricsBubbles.hideUntilNextTrack()
    }
}
