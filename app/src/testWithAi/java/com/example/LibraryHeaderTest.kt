package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.ui.Strings
import com.example.ui.components.LibraryHeader
import com.example.ui.components.PlaybackMode
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.aurora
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
@Config(qualifiers = "w412dp-h870dp-xhdpi", sdk = [36])
class LibraryHeaderTest {
    @get:Rule val rule = createComposeRule()

    private var width by mutableStateOf(360)
    private var scale by mutableStateOf(1f)
    private var language by mutableStateOf("Russian")
    private var aiEnabled by mutableStateOf(true)
    private var activeMode by mutableStateOf<PlaybackMode?>(null)
    private var query by mutableStateOf("")
    private var lastAction: String? = null
    private var dark by mutableStateOf(true)

    private fun render() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MyApplicationTheme(appTheme = if (dark) 0 else 1) {
                    Box(Modifier.width(width.dp).aurora(dark).testTag("header")) {
                        LibraryHeader(
                            glassPalette(dark), language, query, { query = it }, null, false, {},
                            aiEnabled = aiEnabled, activeMode = activeMode, onOrdered = { lastAction = "order" },
                            onShuffle = { lastAction = "shuffle" }, onAi = { lastAction = "ai" },
                            onTarget = { _, _ -> }
                        )
                    }
                }
            }
        }
    }

    private fun textLayout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private fun assertSingleRow() {
        val buttons = listOf("play_in_order", "play_shuffle", "ai_button").map {
            rule.onNodeWithTag(it).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        }
        val header = rule.onNodeWithTag("header").fetchSemanticsNode().boundsInRoot
        assertTrue(buttons.last().right <= header.right)
        buttons.zipWithNext().forEach { (left, right) ->
            assertEquals(left.center.y, right.center.y, 1f)
            assertTrue(left.right < right.left)
        }
    }

    @Test fun allLabelsFitOneRowAndUseSearchTypography() {
        render()
        for (locale in listOf("Russian", "Cute Russian", "English")) {
            for (dp in listOf(320, 360, 412)) {
                rule.runOnIdle { language = locale; width = dp; dark = dp != 320 }
                assertSingleRow()
                if (locale == "Russian" && dp != 412) capture("library_header_$dp")
                val hint = textLayout(Strings.get("search", locale)).layoutInput.style
                listOf("play_in_order", "play_shuffle", "ai_button").forEach { key ->
                    val label = Strings.get(key, locale)
                    val layout = textLayout(label)
                    assertEquals(1, layout.lineCount)
                    assertEquals(label.length, layout.getLineEnd(0, visibleEnd = true))
                    assertFalse(layout.isLineEllipsized(0))
                    assertTrue("$locale $dp $key", layout.multiParagraph.maxIntrinsicWidth <= layout.size.width)
                    assertEquals(hint.fontFamily, layout.layoutInput.style.fontFamily)
                    assertEquals(hint.fontSize, layout.layoutInput.style.fontSize)
                    assertEquals(hint.fontWeight, layout.layoutInput.style.fontWeight)
                }
            }
        }
        rule.runOnIdle { query = "Искать" }
        val input = textLayout("Искать").layoutInput.style
        val action = textLayout("Shuffle").layoutInput.style
        assertEquals(action.fontSize, input.fontSize)
        assertEquals(action.fontWeight, input.fontWeight)
    }

    @Test fun onlyTheCurrentModeIsHighlightedWithTwoOrThreeButtons() {
        render()
        val modes = mapOf(
            "play_in_order" to PlaybackMode.ORDERED,
            "play_shuffle" to PlaybackMode.SHUFFLE,
            "ai_button" to PlaybackMode.AI
        )
        for (withAi in listOf(true, false)) {
            rule.runOnIdle { aiEnabled = withAi; dark = withAi }
            val visible = modes.filterValues { withAi || it != PlaybackMode.AI }
            for (mode in listOf(null) + visible.values + null) {
                rule.runOnIdle { activeMode = mode }
                for ((tag, value) in visible) {
                    val button = rule.onNodeWithTag(tag).assertIsDisplayed()
                    if (mode == value) button.assertIsSelected() else button.assertIsNotSelected()
                }
                if (!withAi) rule.onNodeWithTag("ai_button").assertDoesNotExist()
                if (mode != null) capture("library_header_${visible.size}_$mode")
            }
        }
    }

    @Test fun largeTypePreservesAllActionsWithoutPersistentSelection() {
        scale = 1.5f
        width = 320
        render()
        assertSingleRow()
        val neutral = SemanticsMatcher.expectValue(SemanticsProperties.Selected, false) and
            SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState)
        rule.onNodeWithTag("ai_button").assert(neutral).performClick()
        assertEquals("ai", lastAction)
        rule.onNodeWithContentDescription("Вразброс").performClick()
        assertEquals("shuffle", lastAction)
        rule.onNodeWithTag("play_shuffle").assert(neutral)
        rule.onNodeWithTag("play_in_order").assert(neutral)
        capture("library_header_large")
        rule.runOnIdle { scale = 2f }
        assertSingleRow()
        rule.onNodeWithTag("play_in_order").performClick().assert(neutral)
        assertEquals("order", lastAction)
        rule.runOnIdle { aiEnabled = false }
        rule.onNodeWithTag("ai_button").assertDoesNotExist()
        rule.onNodeWithTag("play_shuffle").assertIsDisplayed()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        rule.onNodeWithTag("header").captureRoboImage(
            "build/outputs/roborazzi/$name.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
        )
    }
}
