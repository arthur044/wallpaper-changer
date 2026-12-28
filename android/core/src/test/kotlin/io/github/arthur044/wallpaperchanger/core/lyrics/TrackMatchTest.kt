package io.github.arthur044.wallpaperchanger.core.lyrics

import io.github.arthur044.wallpaperchanger.core.trackKey
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackMatchTest {
    @Test
    fun `a single artist matches its session key, case and padding aside`() {
        assertTrue(sameTrack("Radiohead", "Airbag", trackKey(" RADIOHEAD ", "airbag")))
    }

    @Test
    fun `several artists match the session's first artist`() {
        assertTrue(sameTrack("Daft Punk, Pharrell Williams", "Get Lucky", trackKey("Daft Punk", "Get Lucky")))
        assertTrue(sameTrack("Daft Punk", "Get Lucky", trackKey("Daft Punk, Pharrell Williams", "Get Lucky")))
    }

    @Test
    fun `an ampersand and a comma list match on the first artist`() {
        assertTrue(sameTrack("Simon & Garfunkel", "The Boxer", trackKey("Simon, Garfunkel", "The Boxer")))
    }

    @Test
    fun `a featuring credit is dropped before comparing`() {
        assertTrue(sameTrack("Calvin Harris, Rihanna", "This Is What You Came For", trackKey("Calvin Harris feat. Rihanna", "This Is What You Came For")))
    }

    @Test
    fun `a different title or first artist is another track`() {
        assertFalse(sameTrack("Radiohead", "Airbag", trackKey("Radiohead", "Let Down")))
        assertFalse(sameTrack("Pharrell Williams, Daft Punk", "Get Lucky", trackKey("Daft Punk", "Get Lucky")))
        assertFalse(sameTrack(null, "Airbag", trackKey("Radiohead", "Airbag")))
        assertFalse(sameTrack("Radiohead", null, trackKey("Radiohead", "Airbag")))
    }
}
