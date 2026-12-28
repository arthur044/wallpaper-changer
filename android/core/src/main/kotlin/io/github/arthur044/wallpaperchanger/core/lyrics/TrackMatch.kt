package io.github.arthur044.wallpaperchanger.core.lyrics

/**
 * Whether [artist] / [title] (the track on the wallpaper, as the Web API
 * names it) and [timelineKey] (trackKey of Spotify's session) are the same
 * track. The two name collaborations differently ("A, B", "A & B", "A feat.
 * B"), so the artists match when equal or when their first artists are.
 * Titles must match, compared after cleanTitle and normalize.
 */
fun sameTrack(artist: String?, title: String?, timelineKey: String): Boolean {
    if (title.isNullOrBlank() || artist.isNullOrBlank()) return false
    val keyArtist = timelineKey.substringBefore(KEY_SEPARATOR)
    val keyTitle = timelineKey.substringAfter(KEY_SEPARATOR, missingDelimiterValue = "")
    if (comparableTitle(title) != comparableTitle(keyTitle)) return false
    if (normalize(artist) == normalize(keyArtist)) return true
    val first = firstArtist(artist)
    return first.isNotEmpty() && first == firstArtist(keyArtist)
}

private fun comparableTitle(title: String): String = normalize(cleanTitle(title))

/** The first of several artists, featuring dropped (cleanArtist), normalized. */
private fun firstArtist(artist: String): String =
    normalize(cleanArtist(artist).split(", ", " & ").first())

private const val KEY_SEPARATOR = "::"
