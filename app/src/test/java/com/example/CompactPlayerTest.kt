package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.Track
import com.example.ui.CoachMarkTour
import com.example.ui.Logger
import com.example.ui.OptionalPlaybackUi
import com.example.ui.PlaybackTurntableDeck
import com.example.ui.components.GlassDock
import com.example.ui.components.LibraryHeader
import com.example.ui.components.LogsSubmenuScreen
import com.example.ui.theme.DarkGlassPalette
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.aurora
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
@Config(qualifiers = "w640dp-h320dp-land-xhdpi", sdk = [36])
class CompactPlayerTest {
    @get:Rule val rule = createComposeRule()
    private val track = Track("content://test/song", "Северное сияние", "Тестовый исполнитель",
        "Альбом", 3_735_000, "music.mp3")
    private val position = MutableStateFlow(120_000L)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(file: String) {
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$file.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test fun landscapeReservesSpaceForListAndTourAvoidsSearch() {
        val targets = mutableStateMapOf<String, Rect>()
        var tour by mutableStateOf(false)
        rule.setContent {
            MyApplicationTheme {
                Box(Modifier.fillMaxSize().aurora(true)) {
                    LibraryHeader(DarkGlassPalette, "Russian", "", {}, null, false, {}, true,
                        {}, {}, {}, { name, rect -> targets[name] = rect })
                    GlassDock(
                        Modifier.align(Alignment.BottomCenter).padding(10.dp).testTag("dock"), null,
                        DarkGlassPalette, "Russian", 0, {}, {}, track, false, position, track.duration, {}, {}, {}
                    )
                    if (tour) CoachMarkTour(targets, "Russian", true, {}, { tour = false })
                }
            }
        }
        val search = rule.onNodeWithTag("search_input").fetchSemanticsNode().boundsInRoot
        val modeButton = if (OptionalPlaybackUi.hasSettings) "ai_button" else "play_shuffle"
        val mode = rule.onNodeWithTag(modeButton).fetchSemanticsNode().boundsInRoot
        val dock = rule.onNodeWithTag("dock").fetchSemanticsNode().boundsInRoot
        assertTrue(dock.height <= with(rule.density) { 90.dp.toPx() })
        assertEquals(search.center.y, mode.center.y, 1f)
        assertTrue(dock.top - search.bottom >= search.height * 2)
        capture("landscape")
        rule.runOnIdle { tour = true }
        rule.onNodeWithTag("coach_next").performScrollTo().performClick()
        val panel = rule.onNodeWithTag("coach_panel").fetchSemanticsNode().boundsInRoot
        assertTrue(panel.top >= search.bottom)
        rule.onNodeWithText("Поиск").assertIsDisplayed()
        capture("landscape_tour")
    }

    @Test fun narrowLandscapeKeepsRoomForSearchTextAndClearAction() {
        var query by mutableStateOf("Октябрь")
        rule.setContent {
            MyApplicationTheme {
                Box(Modifier.width(512.dp).aurora(true)) {
                    LibraryHeader(DarkGlassPalette, "Russian", query, { query = it }, {}, false, {},
                        true, {}, {}, {}, { _, _ -> })
                }
            }
        }
        rule.onNodeWithTag("search_input").assertWidthIsAtLeast(160.dp).assertTextContains(query)
        val modeButton = if (OptionalPlaybackUi.hasSettings) "ai_button" else "play_shuffle"
        rule.onNodeWithTag(modeButton).assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        rule.onNodeWithTag("change_folder_button").assertIsDisplayed()
        rule.onNodeWithContentDescription(com.example.ui.Strings.get("logs_clear_search", "Russian")).performClick()
        rule.runOnIdle { assertTrue(query.isEmpty()) }
    }

    @Test fun logFiltersLeaveRoomForMessagesWithSystemBars() {
        val message = "Каталог открыт"
        Logger.info(message, tag = "Scanner")
        rule.setContent {
            MyApplicationTheme {
                Box(Modifier.fillMaxSize().aurora(true).padding(top = 24.dp, bottom = 48.dp)) {
                    LogsSubmenuScreen("Russian", true, {})
                }
            }
        }
        val filters = rule.onNodeWithText("Все").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val entry = rule.onNodeWithText(message).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(entry.left > filters.right)
        capture("logs_landscape")
        rule.onNode(hasSetTextAction()).performTextInput("несуществующая запись")
        rule.onNodeWithText("Логи отсутствуют").assertIsDisplayed()
    }

    @Test fun playerShowsLongDurationAndResetsTimelineOnTrackChange() {
        var playing by mutableStateOf(track)
        rule.setContent {
            MyApplicationTheme {
                Box(Modifier.fillMaxSize().background(DarkGlassPalette.bgTop).padding(vertical = 20.dp)) {
                    PlaybackTurntableDeck(playing, false, position, playing.duration, false, {}, {}, {}, null,
                        { position.value = it }, "Russian", true, modifier = Modifier.fillMaxSize())
                }
            }
        }
        rule.onNodeWithText("02:00").assertIsDisplayed()
        rule.onNodeWithText("1:02:15").assertIsDisplayed()
        rule.onNodeWithTag("playback_drops").assertIsDisplayed()
        rule.onNodeWithTag("next_button").assertIsDisplayed()
        capture("player_landscape")
        rule.mainClock.autoAdvance = false
        rule.runOnIdle {
            position.value = 0L
            playing = track.copy(uriString = "content://test/other", duration = 180_000)
        }
        rule.mainClock.advanceTimeBy(32)
        rule.onNodeWithText("00:00").assertIsDisplayed()
        rule.onNodeWithText("03:00").assertIsDisplayed()
    }
}
