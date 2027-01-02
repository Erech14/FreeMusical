package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.player.MusicViewModel
import com.example.ui.components.SettingsPalette
import com.example.ui.theme.GlassPalette

@Suppress("UNUSED_PARAMETER")
internal object OptionalPlaybackUi {
    const val hasSettings = false
    const val buttonTag = ""
    val buttonIcon: ImageVector? get() = null

    fun text(key: String, language: String): String? = null
    fun buttonLabel(language: String): String? = null
    fun placeholderSubtitle(language: String) = ""

    @Composable
    fun PlaceholderIcon(glass: GlassPalette) = Unit

    @Composable
    fun SettingsGroup(viewModel: MusicViewModel, language: String, palette: SettingsPalette, onClick: () -> Unit) = Unit

    @Composable
    fun SettingsPage(viewModel: MusicViewModel, language: String, isDark: Boolean, onBack: () -> Unit) = Unit
}
