package io.github.arthur044.wallpaperchanger.sync

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the screen is on (interactive), starting with the current state. */
fun Context.screenOnFlow(): Flow<Boolean> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(intent.action == Intent.ACTION_SCREEN_ON)
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
    }
    // System broadcasts still arrive with NOT_EXPORTED; other apps can't fake them.
    ContextCompat.registerReceiver(this@screenOnFlow, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    // Read after registering, so a change in between is not lost.
    trySend(getSystemService(PowerManager::class.java).isInteractive)
    awaitClose { unregisterReceiver(receiver) }
}.distinctUntilChanged()

/**
 * Whether someone is using the phone: the screen on and the keyguard gone,
 * starting with the current state. The screen turns on over the lock screen
 * (screenOnFlow is true there); this waits for ACTION_USER_PRESENT.
 */
fun Context.unlockedFlow(): Flow<Boolean> = callbackFlow {
    val power = getSystemService(PowerManager::class.java)
    val keyguard = getSystemService(KeyguardManager::class.java)
    fun unlocked() = power.isInteractive && !keyguard.isKeyguardLocked
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> false
                    // Sent as the keyguard leaves: isKeyguardLocked can still be true at that
                    // moment (seen on One UI), so the broadcast itself is the answer.
                    Intent.ACTION_USER_PRESENT -> power.isInteractive
                    else -> unlocked() // screen on with no keyguard (none set, or a trusted device)
                },
            )
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_USER_PRESENT)
    }
    ContextCompat.registerReceiver(this@unlockedFlow, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    trySend(unlocked())
    awaitClose { unregisterReceiver(receiver) }
}.distinctUntilChanged()
