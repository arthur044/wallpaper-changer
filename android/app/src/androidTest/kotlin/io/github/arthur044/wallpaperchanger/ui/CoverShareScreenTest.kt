package io.github.arthur044.wallpaperchanger.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.BackgroundStyle
import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import io.github.arthur044.wallpaperchanger.core.config.Settings
import io.github.arthur044.wallpaperchanger.share.CoverUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CoverShareScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val airbag = NowPlaying(false, "t1", "a1", "https://i.scdn.co/image/a1", "Airbag", "Radiohead")
    private val image = Bitmap.createBitmap(9, 16, Bitmap.Config.ARGB_8888)

    private fun show(state: CoverUiState, settings: Settings = Settings(), callbacks: CoverShareCallbacks = CoverShareCallbacks()) {
        rule.setContent { AppTheme { CoverShareScreen(state, settings, callbacks) } }
    }

    @Test
    fun aDrawnPreviewCanBeShared() {
        var shared = false
        show(CoverUiState(open = true, nowPlaying = airbag, preview = image), callbacks = CoverShareCallbacks(onShare = { shared = true }))

        rule.onNodeWithTag(TAG_COVER_PREVIEW).assertExists()
        rule.onNodeWithTag(TAG_COVER_SHARE).assertIsEnabled().performClick()
        assertTrue(shared)
    }

    @Test
    fun whileDrawingNothingCanBeShared() {
        show(CoverUiState(open = true, nowPlaying = airbag, drawing = true))

        rule.onNodeWithTag(TAG_COVER_LOADING).assertExists()
        rule.onNodeWithTag(TAG_COVER_SHARE).assertIsNotEnabled()
    }

    @Test
    fun aFailedImageSaysSo() {
        show(CoverUiState(open = true, nowPlaying = airbag, failed = true))

        rule.onNodeWithTag(TAG_COVER_MESSAGE).assertExists()
        rule.onNodeWithTag(TAG_COVER_SHARE).assertIsNotEnabled()
    }

    @Test
    fun pickingSquareAsksForIt() {
        var chosen: Pair<CoverFormat, CoverStyle>? = null
        show(
            CoverUiState(open = true, nowPlaying = airbag, preview = image),
            callbacks = CoverShareCallbacks(onChoose = { f, s -> chosen = f to s }),
        )

        rule.onNodeWithTag("${TAG_COVER_FORMAT}_1").performClick()

        assertEquals(CoverFormat.SQUARE to CoverStyle.WALLPAPER, chosen)
    }

    @Test
    fun theCustomLookShowsOnlyInTheCustomStyle() {
        show(CoverUiState(open = true, nowPlaying = airbag, preview = image))
        rule.onNodeWithTag(TAG_COVER_GLOW).assertDoesNotExist()
    }

    @Test
    fun customControlsChangeTheShareKeysOnly() {
        var changed: Settings? = null
        show(
            CoverUiState(open = true, nowPlaying = airbag, preview = image, style = CoverStyle.CUSTOM),
            callbacks = CoverShareCallbacks(onLookChange = { changed = it(Settings()) }),
        )

        rule.onNodeWithTag("${TAG_COVER_BACKGROUND}_1").performScrollTo().performClick()

        assertEquals(BackgroundStyle.MESH, changed!!.shareBackgroundStyle)
        assertEquals(BackgroundStyle.SOLID, changed!!.backgroundStyle)
    }
}
