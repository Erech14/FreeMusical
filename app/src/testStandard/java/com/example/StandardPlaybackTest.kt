package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.ui.OptionalPlaybackUi
import com.example.ui.components.LibraryHeader
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.glassPalette
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h870dp-xhdpi", sdk = [36])
class StandardPlaybackTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun recommendationsStayHiddenEvenWhenRequested() {
        compose.setContent {
            MyApplicationTheme(appTheme = 0) {
                LibraryHeader(
                    glass = glassPalette(true),
                    language = "Russian",
                    query = "",
                    onQueryChange = {},
                    onChangeFolder = null,
                    isScanning = false,
                    onRefresh = {},
                    aiEnabled = true,
                    onOrdered = {},
                    onShuffle = {},
                    onAi = { error("Recommendation mode is unavailable") },
                    onTarget = { _, _ -> }
                )
            }
        }

        compose.onNodeWithTag("play_in_order").assertIsDisplayed()
        compose.onNodeWithTag("play_shuffle").assertIsDisplayed()
        compose.onNodeWithTag("ai_button").assertDoesNotExist()
        compose.onNodeWithText("ИИ-подбор").assertDoesNotExist()
        assertFalse(OptionalPlaybackUi.hasSettings)
    }
}
