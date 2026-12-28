package io.github.arthur044.wallpaperchanger.core.sync

/**
 * Where Spotify's session says the track is (desktop TimelineSample): its
 * position at [updatedAtMs], on the elapsedRealtime clock (immune to wall-clock
 * changes), and how it moves from there. Spotify only reports it now and then
 * (on play, pause, seek, track change); in between it is extrapolated.
 *
 * [trackKey] is trackKey(artist, title), so a reader can tell a timeline
 * that belongs to another track and ignore it.
 */
data class PlaybackTimeline(
    val trackKey: String,
    val positionMs: Long,
    val updatedAtMs: Long,
    val speed: Float,
    val isPlaying: Boolean,
    val durationMs: Long? = null,
) {
    /**
     * The position at elapsedRealtime [nowMs] (desktop position_at): moving
     * at [speed] while playing, frozen while paused, never past the end of the
     * track when its length is known, never below 0.
     */
    fun positionAt(nowMs: Long): Long {
        var position = positionMs
        if (isPlaying) position += (maxOf(0L, nowMs - updatedAtMs) * speed.toDouble()).toLong()
        durationMs?.let { position = minOf(position, it) }
        return maxOf(0L, position)
    }

    /** [positionAt] for [key]'s track only: null when this timeline is another track's. */
    fun positionAt(nowMs: Long, key: String): Long? = if (key == trackKey) positionAt(nowMs) else null
}
