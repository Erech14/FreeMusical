package com.example

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.Track
import com.example.player.BeatWindow
import com.example.player.analyzeBeats
import com.example.ui.components.AiListeningScreen
import com.example.ui.components.ListeningModeTransition
import com.example.ui.theme.*
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.math.PI
import kotlin.math.sin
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
class AiListeningScreenTest {
    @get:Rule val rule = createComposeRule()
    private val track = Track("content://test/song", "Северное сияние", "Тихий океан",
        "Альбом", 218_000, "music.mp3")
    private val elapsed = MutableStateFlow(84_000L)
    private val beats = MutableStateFlow(BeatWindow(0L, floatArrayOf()))
    private var active by mutableStateOf(true)
    private var playing by mutableStateOf(true)
    private var skipped by mutableIntStateOf(0)
    private var light by mutableStateOf(false)
    private var fontScale by mutableFloatStateOf(1f)

    private fun render(reducedMotion: Boolean = false) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cover = BitmapFactory.decodeResource(context.resources, R.drawable.ic_app_logo)
        rule.setContent {
            MyApplicationTheme(appTheme = if (light) 1 else 0) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale),
                    LocalGlassAccessibility provides GlassAccessibility(reduceMotion = reducedMotion)
                ) {
                    val glass = glassPalette(!light)
                    ListeningModeTransition(active, glass, aiPlayer = { motion ->
                        AiListeningScreen(
                            track = track, artwork = if (skipped > 0) cover else null,
                            isPlaying = playing, position = elapsed, duration = track.duration, hasTracks = true,
                            fallback = if (skipped > 0) "ИИ-подбор недоступен · По порядку" else null,
                            error = null, glass = glass, language = "Russian",
                            onPlayPause = { playing = !playing }, onNext = { skipped++ },
                            onCollapse = { active = false }, artMotion = motion, beats = beats
                        )
                    }) {
                        Button(onClick = { active = true }) { Text("Библиотека") }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun waveFrame(ms: Long): android.graphics.Bitmap {
        rule.mainClock.advanceTimeBy(ms)
        val file = "build/outputs/roborazzi/ai_waves_${rule.mainClock.currentTime}.png"
        rule.onNodeWithTag("ai_waves").captureRoboImage(file,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return requireNotNull(BitmapFactory.decodeFile(file))
    }

    @Test fun wavesFlowExpandOnQuietHitsAndFreezeOnPause() {
        rule.mainClock.autoAdvance = false
        // Тихий удар на 360 мс всего вдвое громче фона.
        val pcm = FloatArray(16_000) { frame ->
            val gain = if (frame / 16 in 360..439) .0008 else .0004
            (gain * sin(2 * PI * 100 * frame / 16_000)).toFloat()
        }
        beats.value = analyzeBeats(pcm, pcm.size, 16_000, 0L)
        render()
        val first = waveFrame(80)
        val calm = waveFrame(240)
        assertEquals(1, beats.subscriptionCount.value)
        assertFalse("Линии должны двигаться между ударами", first.sameAs(calm))
        val hit = waveFrame(112)
        // При ударе гребни доходят до внешней части кольца.
        fun brightEdges(bitmap: android.graphics.Bitmap): Int {
            val r = bitmap.width / 2
            var count = 0
            for (y in -r until r step 2) for (x in -r until r step 2) {
                if (x * x + y * y > .9f * .9f * r * r &&
                    android.graphics.Color.red(bitmap.getPixel(x + r, y + r)) > 60) count++
            }
            return count
        }
        assertTrue("При ударе волны должны расшириться", brightEdges(hit) > brightEdges(calm) + 60)
        rule.onNodeWithTag("pause_button").performClick()
        Snapshot.sendApplyNotifications()
        val paused = waveFrame(64)
        rule.onNodeWithTag("play_button").assertIsDisplayed()
        assertEquals(0, beats.subscriptionCount.value)
        assertTrue(paused.sameAs(waveFrame(350)))
        rule.onNodeWithTag("play_button").performClick()
        Snapshot.sendApplyNotifications()
        val resumed = waveFrame(250)
        rule.onNodeWithTag("pause_button").assertIsDisplayed()
        assertEquals(1, beats.subscriptionCount.value)
        assertFalse(paused.sameAs(resumed))
        rule.onNodeWithTag("ai_collapse").performClick()
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithTag("ai_waves").assertDoesNotExist()
        assertEquals(0, beats.subscriptionCount.value)
    }

    @Test fun reducedMotionDoesNotStartWaveAnalysis() {
        rule.mainClock.autoAdvance = false
        render(reducedMotion = true)
        val first = waveFrame(80)
        assertTrue(first.sameAs(waveFrame(350)))
        assertEquals(0, beats.subscriptionCount.value)
    }

    @Test fun onlyPauseResumeSkipAndCollapseAreInteractive() {
        render()
        rule.onAllNodes(hasClickAction()).assertCountEquals(3)
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).assertCountEquals(0)
        rule.onNodeWithText("01:24").assertIsDisplayed()
        rule.onNodeWithText("03:38").assertIsDisplayed()
        rule.onNodeWithTag("next_button").assertHeightIsAtLeast(48.dp)
        capture("ai_playing")
        rule.onNodeWithTag("pause_button").performClick()
        rule.onNodeWithTag("play_button").assertIsDisplayed()
        assertFalse(playing)
        capture("ai_paused")
        rule.onNodeWithTag("play_button").performClick()
        assertTrue(playing)
        rule.onNodeWithTag("next_button").performClick()
        assertEquals(1, skipped)
        rule.runOnIdle { light = true }
        rule.onNodeWithContentDescription("Обложка").assertIsDisplayed()
        capture("ai_cover_light")
        rule.runOnIdle { fontScale = 1.5f }
        rule.onNodeWithTag("pause_button").performClick()
        rule.onNodeWithTag("play_button").assertIsDisplayed()
        rule.onNodeWithTag("next_button").assertIsDisplayed()
        capture("ai_large")
        rule.onNodeWithContentDescription("Свернуть плеер").performClick()
        rule.onNodeWithText("Библиотека").assertIsDisplayed()
        rule.onNodeWithTag("ai_player").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun landscapeKeepsBothControlsVisible() {
        render()
        rule.onNodeWithTag("pause_button").assertIsDisplayed()
        rule.onNodeWithTag("next_button").assertIsDisplayed()
        rule.onNodeWithTag("ai_collapse").assertIsDisplayed()
        capture("ai_landscape")
        rule.runOnIdle { fontScale = 1.8f }
        rule.onNodeWithTag("pause_button").assertIsDisplayed().assertHeightIsAtLeast(58.dp)
        rule.onNodeWithTag("next_button").assertIsDisplayed().assertHeightIsAtLeast(58.dp)
        val hint = rule.onNodeWithText("Следующий трек выберет ИИ").fetchSemanticsNode().boundsInRoot
        val pause = rule.onNodeWithTag("pause_button").fetchSemanticsNode().boundsInRoot
        assertTrue(hint.right <= pause.left || hint.bottom <= pause.top)
        capture("ai_landscape_large")
    }

    @Test fun artworkSettlesOnceAndTheOldScreenIsRemoved() {
        active = false
        skipped = 1
        render()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Библиотека").performClick()
        rule.mainClock.advanceTimeBy(96)
        val art = rule.onNodeWithContentDescription("Обложка")
        val entering = art.fetchSemanticsNode().boundsInRoot
        rule.mainClock.advanceTimeBy(320)
        val settled = art.fetchSemanticsNode().boundsInRoot
        assertTrue(entering.width < settled.width)
        rule.onNodeWithText("Библиотека", useUnmergedTree = true).assertDoesNotExist()
        rule.mainClock.advanceTimeBy(500)
        assertEquals(settled, art.fetchSemanticsNode().boundsInRoot)
        rule.onNodeWithTag("ai_collapse").performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithTag("ai_player", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Библиотека").assertIsDisplayed()
    }

    @Test fun reducedMotionDoesNotKeepOutgoingControls() {
        active = false
        render(reducedMotion = true)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Библиотека").performClick()
        rule.mainClock.advanceTimeBy(48)
        rule.onNodeWithTag("pause_button").assertIsDisplayed()
        rule.onNodeWithText("Библиотека", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("ai_collapse").performClick()
        rule.mainClock.advanceTimeBy(48)
        rule.onNodeWithTag("ai_player", useUnmergedTree = true).assertDoesNotExist()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(file: String) {
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$file.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}
