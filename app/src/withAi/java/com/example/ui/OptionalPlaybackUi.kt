package com.example.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.example.player.MusicViewModel
import com.example.ui.components.AiSettingsRow
import com.example.ui.components.AiSubmenuScreen
import com.example.ui.components.SettingsCard
import com.example.ui.components.SettingsPalette
import com.example.ui.components.SettingsSection
import com.example.ui.theme.GlassPalette

internal object OptionalPlaybackUi {
    const val hasSettings = true
    const val buttonTag = "ai_button"
    val buttonIcon get() = Icons.Default.AutoAwesome

    fun text(key: String, language: String): String? =
        recommendationStrings[language]?.get(key) ?: recommendationStrings["Russian"]?.get(key)

    fun buttonLabel(language: String): String? = text(buttonTag, language)

    fun placeholderSubtitle(language: String) = Strings.get("ai_ready", language)

    @Composable
    fun PlaceholderIcon(glass: GlassPalette) {
        Icon(buttonIcon, null, tint = glass.amber)
    }

    @Composable
    fun SettingsGroup(viewModel: MusicViewModel, language: String, palette: SettingsPalette, onClick: () -> Unit) {
        SettingsSection(Strings.get("settings_section_playback", language), palette)
        SettingsCard(palette = palette) {
            AiSettingsRow(viewModel, language, palette, onClick = onClick)
        }
    }

    @Composable
    fun SettingsPage(viewModel: MusicViewModel, language: String, isDark: Boolean, onBack: () -> Unit) {
        AiSubmenuScreen(viewModel = viewModel, language = language, isDark = isDark, onBack = onBack)
    }
}
