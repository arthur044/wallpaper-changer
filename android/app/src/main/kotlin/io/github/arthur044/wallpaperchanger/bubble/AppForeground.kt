package io.github.arthur044.wallpaperchanger.bubble

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.arthur044.wallpaperchanger.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether this app's own screen ([MainActivity]) is visible: between its
 * onStart and onStop. The lyrics bubble steps aside meanwhile, since it would
 * cover the app's switches. WidgetTapActivity (invisible, finishes at once)
 * does not count. A count, not a flag: a rotation starts the new activity
 * before it stops the old one.
 */
fun Application.appInForeground(): StateFlow<Boolean> {
    val visible = MutableStateFlow(false)
    var started = 0
    registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (activity is MainActivity) visible.value = ++started > 0
        }

        override fun onActivityStopped(activity: Activity) {
            if (activity is MainActivity) visible.value = --started > 0
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    })
    return visible.asStateFlow()
}
