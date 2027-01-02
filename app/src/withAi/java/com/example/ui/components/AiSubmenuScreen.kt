package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.player.MusicViewModel
import com.example.player.localai.EmbeddingIndex
import com.example.ui.Strings
import com.example.ui.theme.glassDialog
import com.example.ui.theme.glassPalette

@Composable
internal fun AiSettingsRow(
    viewModel: MusicViewModel,
    language: String,
    palette: SettingsPalette,
    onClick: (() -> Unit)? = null
) {
    val enabled by viewModel.aiModeEnabled.collectAsStateWithLifecycle()
    val title = Strings.get(if (onClick == null) "ai_index_toggle" else "ai_button", language)
    SettingsRow(
        icon = Icons.Default.AutoAwesome,
        title = title,
        subtitle = if (onClick != null) Strings.get("ai_settings_hint", language) else null,
        palette = palette,
        onClick = onClick,
        trailing = {
            Switch(
                checked = enabled,
                onCheckedChange = viewModel::setAiModeEnabled,
                modifier = Modifier.semantics { contentDescription = title },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.onAccent,
                    checkedTrackColor = palette.accent,
                    uncheckedThumbColor = palette.textSecondary,
                    uncheckedTrackColor = palette.button
                )
            )
        }
    )
}

@Composable
fun AiSubmenuScreen(
    viewModel: MusicViewModel,
    language: String,
    isDark: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = settingsPalette(isDark)
    val enabled by viewModel.aiModeEnabled.collectAsStateWithLifecycle()
    var confirmReset by rememberSaveable { mutableStateOf(false) }

    SettingsSubmenuScaffold(
        title = Strings.get("ai_button", language),
        palette = palette,
        onBack = onBack,
        modifier = modifier,
        backContentDescription = Strings.get("onb_back", language)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            SettingsCard(palette) {
                AiSettingsRow(viewModel, language, palette)
                Text(
                    text = Strings.get("ai_explain", language),
                    color = palette.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                )
                if (enabled) {
                    AiIndexStatus(viewModel, language, palette)
                }
            }

            SettingsSection(Strings.get("ai_learning", language), palette)
            SettingsCard(palette) {
                Text(
                    text = Strings.get("ai_learning_info", language),
                    color = palette.textPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)
                )
                TextButton(
                    onClick = { confirmReset = true },
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    Text(Strings.get("ai_reset", language), color = palette.danger)
                }
            }
            Text(
                text = Strings.get("ai_model_credit", language),
                color = palette.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp)
            )
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            modifier = Modifier.glassDialog(glassPalette(isDark)),
            containerColor = Color.Transparent,
            shape = RoundedCornerShape(28.dp),
            title = { Text(Strings.get("ai_reset_title", language), color = palette.textPrimary) },
            text = { Text(Strings.get("ai_reset_body", language), color = palette.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    viewModel.resetAiLearning()
                }) {
                    Text(Strings.get("reset", language), color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text(Strings.get("cancel", language), color = palette.accent)
                }
            }
        )
    }
}

@Composable
private fun AiIndexStatus(viewModel: MusicViewModel, language: String, palette: SettingsPalette) {
    val progress = EmbeddingIndex.progress.collectAsStateWithLifecycle().value
    val sessionActive by viewModel.isAiSessionActive.collectAsStateWithLifecycle()
    val fallback by viewModel.isAiFallbackActive.collectAsStateWithLifecycle()
    val shuffle by viewModel.isShuffleEnabled.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (progress.total > 0) {
            Text(
                text = Strings.get("ai_index_count", language)
                    .replace("%1", progress.ready.toString())
                    .replace("%2", progress.total.toString()),
                color = palette.textPrimary,
                style = MaterialTheme.typography.titleSmall
            )
            LinearProgressIndicator(
                progress = { progress.ready.toFloat() / progress.total },
                modifier = Modifier.fillMaxWidth(),
                color = palette.accent,
                trackColor = palette.uncheckedTrack
            )
        }
        if (progress.failed > 0) {
            Text(
                text = Strings.get("ai_index_failed", language).replace("%1", progress.failed.toString()),
                color = palette.danger,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (progress.waitingForPower) {
            Text(
                text = Strings.get("ai_index_waiting", language),
                color = palette.textSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(onClick = EmbeddingIndex::forceIndexing) {
                Text(Strings.get("ai_index_force", language), color = palette.accent)
            }
        }
        val status = when {
            progress.ready == 0 -> Strings.get("ai_index_empty", language)
            sessionActive && fallback -> aiFallbackLabel(language, shuffle)
            progress.ready < progress.total -> Strings.get("ai_index_partial", language)
            else -> null
        }
        if (status != null) {
            Text(status, color = palette.textSecondary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal fun aiFallbackLabel(language: String, shuffle: Boolean): String =
    Strings.get("ai_fallback", language)
        .replace("%1", Strings.get(if (shuffle) "play_shuffle" else "play_in_order", language))
