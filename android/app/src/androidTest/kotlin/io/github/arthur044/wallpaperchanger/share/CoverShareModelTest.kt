package io.github.arthur044.wallpaperchanger.share

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.arthur044.wallpaperchanger.core.NowPlaying
import io.github.arthur044.wallpaperchanger.core.config.CoverFormat
import io.github.arthur044.wallpaperchanger.core.config.CoverStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

// The "share cover" screen's logic with a fake drawing. The model works in
// backgroundScope: runCurrent() runs it (every delay here is 0).
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class CoverShareModelTest {
    private val airbag = NowPlaying(false, "t1", "a1", "https://i.scdn.co/image/a1", "Airbag", "Radiohead")
    private val draws = mutableListOf<Pair<CoverFormat, CoverStyle>>()
    private var failDraw = false
    private var failSave = false

    private fun TestScope.model() = CoverShareModel(
        scope = backgroundScope,
        draw = { _, format, style ->
            draws += format to style
            if (failDraw) throw IOException("no network")
            Bitmap.createBitmap(4, if (format == CoverFormat.STORY) 8 else 4, Bitmap.Config.ARGB_8888)
        },
        save = { if (failSave) throw IOException("disk full") else File("capa-1.jpg") },
        redrawDelayMs = 0,
    )

    @Test
    fun openingDrawsTheSavedChoices() = runTest {
        val model = model()
        model.open(airbag, CoverFormat.SQUARE, CoverStyle.CUSTOM)
        runCurrent()

        val state = model.state.value
        assertTrue(state.open)
        assertEquals(listOf(CoverFormat.SQUARE to CoverStyle.CUSTOM), draws)
        assertNotNull(state.preview)
        assertTrue(state.canShare)
    }

    @Test
    fun choosingAFormatDrawsItAgain() = runTest {
        val model = model()
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()

        model.choose(CoverFormat.SQUARE, CoverStyle.WALLPAPER)
        assertFalse("the old preview is not what Share would send", model.state.value.canShare)
        runCurrent()

        assertEquals(CoverFormat.SQUARE to CoverStyle.WALLPAPER, draws.last())
        assertEquals(4, model.state.value.preview!!.height)
        assertTrue(model.state.value.canShare)
    }

    @Test
    fun choosingTheSameThingDrawsNothing() = runTest {
        val model = model()
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()
        model.choose(CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()

        assertEquals(1, draws.size)
    }

    @Test
    fun changesInARowDrawOnce() = runTest {
        val model = model()
        model.open(airbag, CoverFormat.STORY, CoverStyle.CUSTOM)
        runCurrent()
        model.redraw()
        model.redraw()
        model.redraw()
        runCurrent()

        assertEquals(2, draws.size)
    }

    @Test
    fun aFailedDrawSaysSoAndCantBeShared() = runTest {
        failDraw = true
        val model = model()
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()

        assertTrue(model.state.value.failed)
        assertNull(model.state.value.preview)
        assertFalse(model.state.value.canShare)
        model.share()
        runCurrent()
        assertNull(model.state.value.shareFile)
    }

    @Test
    fun shareSavesThePreviewAndHandsItOverOnce() = runTest {
        val model = model()
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()
        model.share()
        runCurrent()

        assertEquals(File("capa-1.jpg"), model.state.value.shareFile)
        model.onShareSheetShown()
        assertNull(model.state.value.shareFile)
        assertEquals(1, draws.size) // the preview itself, not drawn again
    }

    @Test
    fun aFailedSaveSaysSo() = runTest {
        failSave = true
        val model = model()
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()
        model.share()
        runCurrent()

        assertTrue(model.state.value.saveFailed)
        assertFalse(model.state.value.saving)
    }

    @Test
    fun closingForgetsEverything() = runTest {
        val model = model()
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()
        model.close()

        assertEquals(CoverUiState(), model.state.value)
    }

    @Test
    fun aDrawOvertakenByANewChoiceNeverReplacesItsPreview() = runTest {
        val storyGate = CompletableDeferred<Unit>()
        val model = CoverShareModel(
            scope = backgroundScope,
            draw = { _, format, _ ->
                if (format == CoverFormat.STORY) storyGate.await()
                Bitmap.createBitmap(4, if (format == CoverFormat.STORY) 8 else 4, Bitmap.Config.ARGB_8888)
            },
            save = { File("capa-1.jpg") },
            redrawDelayMs = 0,
        )
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent() // the story draw is under way

        model.choose(CoverFormat.SQUARE, CoverStyle.WALLPAPER)
        runCurrent()
        storyGate.complete(Unit)
        runCurrent()

        assertEquals(4, model.state.value.preview!!.height)
        assertTrue(model.state.value.canShare)
    }

    @Test
    fun nothingCanBeSharedWhileAChangeWaitsToBeDrawn() = runTest {
        val model = CoverShareModel(
            scope = backgroundScope,
            draw = { _, _, _ -> Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) },
            save = { File("capa-1.jpg") },
            redrawDelayMs = 1_000,
        )
        model.open(airbag, CoverFormat.STORY, CoverStyle.WALLPAPER)
        runCurrent()
        assertTrue(model.state.value.canShare)

        model.choose(CoverFormat.SQUARE, CoverStyle.WALLPAPER)
        advanceTimeBy(500)
        runCurrent()
        assertFalse(model.state.value.canShare)
        model.share()
        runCurrent()
        assertNull(model.state.value.shareFile)

        advanceTimeBy(600)
        runCurrent()
        assertTrue(model.state.value.canShare)
    }
}
