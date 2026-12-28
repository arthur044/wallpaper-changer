package io.github.arthur044.wallpaperchanger.core.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The latest playback timeline, written by whichever sync owner follows
 * Spotify's session. Clearing is per owner: an owner that stops clears only a
 * timeline it published itself, never one another owner published since.
 * Spotify reports the position only on play, pause, seek or track change, so
 * a wrongly cleared timeline would stay gone until then.
 */
class PlaybackSlot {
    private val state = MutableStateFlow<PlaybackTimeline?>(null)
    val timeline: StateFlow<PlaybackTimeline?> = state.asStateFlow()

    private var owner: Any? = null

    @Synchronized
    fun publish(owner: Any, timeline: PlaybackTimeline?) {
        this.owner = owner
        state.value = timeline
    }

    /** Clears the timeline only if [owner] was the last to publish. */
    @Synchronized
    fun clear(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        state.value = null
    }
}
