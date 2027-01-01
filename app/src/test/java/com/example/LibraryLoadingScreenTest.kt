package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.AnimatedVectorDrawable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.player.LibraryStartup
import com.example.ui.components.LibraryLoadingScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.glassPalette
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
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
class LibraryLoadingScreenTest {
    @get:Rule val rule = createComposeRule()

    @Test fun launchThemeUsesAnAnimatedRoundMark() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val theme = context.resources.newTheme().apply { applyStyle(R.style.Theme_FreeMusical_Starting, true) }
        val attrs = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowSplashScreenAnimatedIcon))
        val icon = attrs.getDrawable(0)!!
        attrs.recycle()
        assertTrue(icon is AnimatedVectorDrawable)
        val bitmap = Bitmap.createBitmap(288, 288, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 288, 288)
        icon.draw(Canvas(bitmap))
        assertEquals(255, Color.alpha(bitmap.getPixel(144, 144)))
        for (x in listOf(88, 200)) for (y in listOf(88, 200)) {
            assertEquals("Угол логотипа должен быть прозрачным", 0, Color.alpha(bitmap.getPixel(x, y)))
        }
    }

    @Test fun themedLauncherPreservesTheNoteCutout() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (resource in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val icon = context.getDrawable(resource) as AdaptiveIconDrawable
            val mark = requireNotNull(icon.monochrome)
            val bitmap = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
            mark.setBounds(0, 0, 180, 180)
            mark.draw(Canvas(bitmap))
            assertEquals(0, Color.alpha(bitmap.getPixel(90, 90)))
            assertEquals(255, Color.alpha(bitmap.getPixel(60, 90)))
            assertEquals(0, Color.alpha(bitmap.getPixel(45, 45)))
        }
    }

    @Test fun legacyBackgroundCentersTheRecordWithoutASquare() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val background = context.getDrawable(R.drawable.startup_background)!!
        val bitmap = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)
        background.setBounds(0, 0, 720, 1600)
        background.draw(Canvas(bitmap))
        val color = bitmap.getPixel(0, 0)
        assertNotEquals(color, bitmap.getPixel(360, 800))
        assertNotEquals(color, bitmap.getPixel(360, 688))
        assertEquals(color, bitmap.getPixel(248, 688))
        assertEquals(color, bitmap.getPixel(472, 912))
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun showsScanThenRealCoverProgress() {
        var state by mutableStateOf(LibraryStartup())
        var dark by mutableStateOf(true)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MyApplicationTheme(appTheme = if (dark) 0 else 1) {
                LibraryLoadingScreen(state, "Russian", glassPalette(dark))
            }
        }
        rule.mainClock.advanceTimeBy(32)
        val options = RoborazziOptions(taskType = RoborazziTaskType.Record)
        rule.onNodeWithText("Сканирование…").assertIsDisplayed()
        val screen = rule.onNodeWithTag("library_startup")
        val firstFrame = "build/outputs/roborazzi/startup_initial.png"
        val nextFrame = "build/outputs/roborazzi/startup_dark.png"
        screen.captureRoboImage(firstFrame, roborazziOptions = options)
        rule.mainClock.advanceTimeBy(380)
        screen.captureRoboImage(nextFrame, roborazziOptions = options)
        val first = requireNotNull(BitmapFactory.decodeFile(firstFrame))
        val second = requireNotNull(BitmapFactory.decodeFile(nextFrame))
        assertFalse("Дуга должна двигаться во время сканирования", first.sameAs(second))
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { state = LibraryStartup(6, 10); dark = false }
        rule.onNodeWithText("Готовим обложки  6 / 10").assertIsDisplayed()
        screen.captureRoboImage("build/outputs/roborazzi/startup_light.png", roborazziOptions = options)
    }
}
