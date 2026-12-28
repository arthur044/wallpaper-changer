package io.github.arthur044.wallpaperchanger.core.lyrics

/**
 * One LRC line (desktop TimedLine): when it starts, in ms from the start of
 * the track, and its words. Empty words are an instrumental break.
 */
data class TimedLine(val timeMs: Long, val text: String)

private val STAMP = Regex("""^\[(\d+):(\d+)(?:[.:](\d+))?]""")

/**
 * The lines of LRC-synced lyrics in time order (desktop parse_lrc). A line may
 * open with several stamps when the same words repeat; tags such as `[ar:...]`
 * or `[offset:...]` carry no time and are skipped, as are lines with no stamp
 * (the desktop applies no offset either). The fraction is read to the
 * millisecond: `.5` is 500 ms, `.05` 50 ms, `.0059` 5 ms. Lines stamped at the
 * same time keep their file order.
 *
 * Unlike the desktop, a stamp too large for a Long ends that line's stamps
 * instead of failing the whole file.
 */
fun parseLrc(lrc: String): List<TimedLine> {
    val timed = mutableListOf<TimedLine>()
    for (raw in lrc.lines()) {
        var rest = raw.trimStart()
        val times = mutableListOf<Long>()
        while (true) {
            val stamp = STAMP.find(rest) ?: break
            val (minutes, seconds, fraction) = stamp.destructured
            val fractionMs = if (fraction.isEmpty()) 0L else fraction.take(3).padEnd(3, '0').toLong()
            val time = stampMs(minutes, seconds, fractionMs) ?: break
            times += time
            rest = rest.substring(stamp.value.length)
        }
        val body = rest.trim()
        times.forEach { timed += TimedLine(it, body) }
    }
    return timed.sortedBy { it.timeMs } // stable: same-time lines keep their order
}

private fun stampMs(minutes: String, seconds: String, fractionMs: Long): Long? {
    val m = minutes.toLongOrNull() ?: return null
    val s = seconds.toLongOrNull() ?: return null
    if (m > MAX_MINUTES || s > MAX_MINUTES * 60) return null
    return m * 60_000 + s * 1_000 + fractionMs
}

// Far beyond any track, and far below Long overflow.
private const val MAX_MINUTES = 1_000_000_000L

/**
 * The last line that has started by [positionMs] (desktop current_line, a
 * bisect_right): with lines stamped at the same time, the last of them.
 * Null before the first line, or with no lines.
 */
fun currentLine(lines: List<TimedLine>, positionMs: Long): Int? {
    var low = 0
    var high = lines.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (lines[mid].timeMs <= positionMs) low = mid + 1 else high = mid
    }
    return if (low > 0) low - 1 else null
}
