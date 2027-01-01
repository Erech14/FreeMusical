package com.example

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.Track
import com.example.ui.PlaybackTurntableDeck
import com.example.ui.theme.*
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi", sdk = [36])
class PlaybackAnimationTest {
    @get:Rule val rule = createComposeRule()
    private var track by mutableStateOf(Track("content://test/song", "Северное сияние", "Тихий океан",
        "Альбом", 218_000, "music.mp3"))
    private val position = MutableStateFlow(84_000L)
    private var cover by mutableStateOf<Bitmap?>(null)
    private var session by mutableIntStateOf(0)
    private var shuffle by mutableStateOf(false)
    private var playing by mutableStateOf(true)
    private var accessibility by mutableStateOf(GlassAccessibility())

    private fun solid(color: Int, side: Int = 80) =
        Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun render(dark: Boolean = true) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MyApplicationTheme(appTheme = if (dark) 0 else 1) {
                CompositionLocalProvider(LocalGlassAccessibility provides accessibility) {
                    key(session) {
                        PlaybackTurntableDeck(
                            track, playing, position, track.duration, shuffle, { playing = !playing }, {}, {},
                            cover, {}, "Russian", dark,
                            Modifier.fillMaxSize().background(glassPalette(dark).bgTop).padding(vertical = 20.dp)
                        )
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(ms: Long): Bitmap {
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(ms)
        val file = "build/outputs/roborazzi/playback_drops_${rule.mainClock.currentTime}.png"
        rule.onNodeWithTag("playback_drops").captureRoboImage(file,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return requireNotNull(BitmapFactory.decodeFile(file))
    }

    @Test
    fun switchingModesKeepsTheExactPhaseOfAnUninterruptedPlayer() {
        cover = solid(Color.CYAN)
        render()
        frame(64)
        // Два запуска в одном месте, чтобы тень обложки от источника света Android совпадала.
        session++
        shuffle = true
        val uninterrupted = List(3) { frame(480) }
        session++
        uninterrupted.forEachIndexed { index, expected ->
            shuffle = index == 1
            assertTrue(expected.sameAs(frame(480)))
        }
    }

    @Test fun changingQueueKeepsMotionAndPauseFreezesTheSameFrameInBothModes() {
        cover = solid(Color.RED)
        render()
        val initial = frame(96)
        rule.onNodeWithContentDescription("Обложка").assertIsDisplayed()
        rule.onNodeWithText("По порядку").assertIsDisplayed()
        assertFalse(initial.sameAs(frame(480)))
        shuffle = true
        val shuffled = frame(32)
        rule.onNodeWithText("Вразброс").assertIsDisplayed()
        assertFalse(shuffled.sameAs(frame(480)))

        rule.onNodeWithTag("pause_button").performClick()
        val paused = frame(64)
        shuffle = false
        assertTrue(paused.sameAs(frame(350)))
        rule.onNodeWithText("По порядку").assertIsDisplayed()
        rule.onNodeWithTag("play_button").performClick()
        assertFalse(paused.sameAs(frame(240)))
    }

    // Измеряем только поля вокруг обложки, сам квадрат при смене трека не учитываем.
    private fun redMinusBlue(frame: Bitmap): Float {
        var total = 0
        var count = 0
        for (y in 0 until frame.height step 8) for (x in 0 until frame.width step 8) {
            if (x in frame.width / 7..frame.width * 6 / 7) continue
            val color = frame.getPixel(x, y)
            total += Color.red(color) - Color.blue(color)
            count++
        }
        return total.toFloat() / count
    }

    @Test fun newCoverBlendsFromTheVisiblePaletteWithoutFlashingVinylColors() {
        cover = solid(Color.RED)
        render()
        assertTrue(redMinusBlue(frame(320)) > 15)
        track = track.copy(uriString = "content://test/next")
        cover = null
        val loading = frame(128)
        assertEquals(Color.RED, loading.getPixel(loading.width / 2, loading.height / 2))
        cover = solid(Color.BLUE)
        frame(48)
        val transitioning = frame(160)
        val center = transitioning.getPixel(transitioning.width / 2, transitioning.height / 2)
        assertTrue(Color.red(center) > 0 && Color.blue(center) > 0)
        assertTrue(Color.red(center) + Color.blue(center) >= 250)
        assertTrue(redMinusBlue(transitioning) > 15)
        assertTrue(redMinusBlue(frame(1_600)) < -15)
    }

    @Test
    fun detailedArtworkArrivingOneFrameAfterThumbnailKeepsTheTransitionOpaque() {
        cover = solid(Color.RED)
        render()
        frame(320)
        track = track.copy(uriString = "content://test/cached")
        cover = solid(Color.BLUE, side = 32)
        frame(16)
        cover = solid(Color.BLUE, side = 256)
        // Между двумя непрозрачными обложками в центре не должен проступать фон.
        for (step in listOf(16L, 16L, 16L, 48L, 96L, 160L, 160L)) {
            val image = frame(step)
            val center = image.getPixel(image.width / 2, image.height / 2)
            assertTrue("Цвет в центре: ${center.toUInt().toString(16)}", Color.red(center) + Color.blue(center) >= 250)
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun vinylRespectsReducedMotionAndTransparencyInLandscape() {
        shuffle = true
        accessibility = GlassAccessibility(reduceMotion = true)
        render(dark = false)
        assertTrue(frame(96).sameAs(frame(350)))
        accessibility = GlassAccessibility()
        assertFalse(frame(64).sameAs(frame(240)))
        rule.runOnIdle { accessibility = GlassAccessibility(reduceTransparency = true) }
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("playback_drops").assertDoesNotExist()
        rule.onNodeWithTag("pause_button").assertIsDisplayed()
    }
}
