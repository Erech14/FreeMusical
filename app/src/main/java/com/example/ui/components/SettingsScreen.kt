package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.player.MusicViewModel
import com.example.ui.Logger
import com.example.ui.Strings
import com.example.ui.theme.glassDialog
import com.example.ui.theme.glassPalette
import com.example.util.SmartImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SettingsPage {
    MAIN,
    STATISTICS,
    LOGS,
    INTEGRATIONS,
    AI
}

private data class LanguageChoice(val value: String, val labelKey: String)

private val languageChoices = listOf(
    LanguageChoice("Russian", "language_russian"),
    LanguageChoice("Cute Russian", "language_cute"),
    LanguageChoice("English", "language_english")
)

/**
 * Вкладка «Настройки»: компактные смысловые группы, а плотные разделы
 * (ИИ-подбор, статистика, логи, интеграции) открываются отдельными экранами.
 */
@Composable
fun SettingsScreen(
    viewModel: MusicViewModel,
    language: String,
    isDark: Boolean,
    coachTargets: MutableMap<String, Rect>,
    onOpenPlaylists: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onSubmenuOpenChanged: (Boolean) -> Unit,
    onBackToHome: () -> Unit = {},
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 160.dp
) {
    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    val submenuCallback by rememberUpdatedState(onSubmenuOpenChanged)

    LaunchedEffect(page) {
        submenuCallback(page != SettingsPage.MAIN)
    }
    DisposableEffect(Unit) {
        onDispose { submenuCallback(false) }
    }

    BackHandler {
        if (page != SettingsPage.MAIN) {
            page = SettingsPage.MAIN
        } else {
            onBackToHome()
        }
    }

    when (page) {
        SettingsPage.MAIN -> SettingsMainPage(
            viewModel = viewModel,
            language = language,
            isDark = isDark,
            coachTargets = coachTargets,
            onOpenStatistics = { page = SettingsPage.STATISTICS },
            onOpenLogs = { page = SettingsPage.LOGS },
            onOpenIntegrations = { page = SettingsPage.INTEGRATIONS },
            onOpenAi = { page = SettingsPage.AI },
            onOpenPlaylists = onOpenPlaylists,
            onOpenManual = onOpenManual,
            onOpenOnboarding = onOpenOnboarding,
            modifier = modifier,
            bottomContentPadding = bottomContentPadding
        )

        SettingsPage.STATISTICS -> StatisticsSubmenuScreen(
            language = language,
            isDark = isDark,
            onBack = { page = SettingsPage.MAIN }
        )

        SettingsPage.LOGS -> LogsSubmenuScreen(
            language = language,
            isDark = isDark,
            onBack = { page = SettingsPage.MAIN }
        )

        SettingsPage.INTEGRATIONS -> IntegrationSubmenuScreen(
            language = language,
            isDark = isDark,
            onBack = { page = SettingsPage.MAIN }
        )

        SettingsPage.AI -> AiSubmenuScreen(
            viewModel = viewModel,
            language = language,
            isDark = isDark,
            onBack = { page = SettingsPage.MAIN }
        )
    }
}

@Composable
private fun SettingsMainPage(
    viewModel: MusicViewModel,
    language: String,
    isDark: Boolean,
    coachTargets: MutableMap<String, Rect>,
    onOpenStatistics: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenAi: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenOnboarding: () -> Unit,
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 160.dp
) {
    val palette = settingsPalette(isDark)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val appTheme by viewModel.appTheme.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()

    var showThemeDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showCacheDialog by remember { mutableStateOf(false) }

    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    var batteryUnrestricted by remember {
        mutableStateOf(powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, powerManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryUnrestricted =
                    powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val currentThemeLabel = when (appTheme) {
        0 -> Strings.get("theme_dark", language)
        1 -> Strings.get("theme_light", language)
        else -> Strings.get("theme_system", language)
    }
    val currentLanguageLabel = languageChoices
        .firstOrNull { it.value == language }
        ?.let { Strings.get(it.labelKey, language) }
        ?: language
    val versionLabel = Strings.get("settings_version_format", language)
        .replace("%1", BuildConfig.VERSION_NAME)
        .replace("%2", BuildConfig.VERSION_CODE.toString())

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = bottomContentPadding)
    ) {
        item {
            SettingsSection(
                title = Strings.get("appearance", language),
                palette = palette
            )
            SettingsCard(
                palette = palette,
                modifier = Modifier.onGloballyPositioned {
                    coachTargets["settings_appearance"] = it.boundsInRoot()
                }
            ) {
                SettingsRow(
                    icon = Icons.Default.Palette,
                    title = Strings.get("theme", language),
                    subtitle = Strings.get("settings_theme_subtitle", language),
                    value = currentThemeLabel,
                    palette = palette,
                    onClick = { showThemeDialog = true }
                )
                SettingsDivider(palette)
                SettingsRow(
                    icon = Icons.Default.Translate,
                    title = Strings.get("language", language),
                    subtitle = Strings.get("settings_language_subtitle", language),
                    value = currentLanguageLabel,
                    palette = palette,
                    onClick = { showLanguageDialog = true }
                )
            }
        }

        item {
            SettingsSection(
                title = Strings.get("settings_section_playback", language),
                palette = palette
            )
            SettingsCard(palette = palette) {
                AiSettingsRow(viewModel, language, palette, onClick = onOpenAi)
            }
        }

        item {
            SettingsSection(
                title = Strings.get("settings_section_connections", language),
                palette = palette
            )
            SettingsCard(palette = palette) {
                SettingsRow(
                    icon = Icons.Default.Cast,
                    title = Strings.get("connection_menu_item", language),
                    subtitle = Strings.get("connection_subtitle", language),
                    palette = palette,
                    onClick = onOpenIntegrations
                )
            }
        }

        item {
            SettingsSection(
                title = Strings.get("settings_section_data", language),
                palette = palette
            )
            SettingsCard(palette = palette) {
                SettingsRow(
                    icon = Icons.Default.BarChart,
                    title = Strings.get("export_stats_title", language),
                    subtitle = Strings.get("settings_stats_subtitle", language),
                    palette = palette,
                    onClick = onOpenStatistics
                )
                SettingsDivider(palette)
                SettingsRow(
                    icon = Icons.Default.Image,
                    title = Strings.get("cover_cache_title", language),
                    subtitle = Strings.get("settings_cache_subtitle", language),
                    palette = palette,
                    onClick = { showCacheDialog = true }
                )
                SettingsDivider(palette)
                SettingsRow(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    title = Strings.get("tab_playlists", language),
                    subtitle = Strings.get("settings_playlists_subtitle", language),
                    value = playlists.size.toString(),
                    palette = palette,
                    onClick = onOpenPlaylists
                )
            }
        }

        item {
            SettingsSection(
                title = Strings.get("settings_section_diagnostics", language),
                palette = palette
            )
            SettingsCard(palette = palette) {
                SettingsRow(
                    icon = Icons.AutoMirrored.Filled.ReceiptLong,
                    title = Strings.get("logs_menu_item", language),
                    subtitle = Strings.get("logs_subtitle", language),
                    palette = palette,
                    onClick = onOpenLogs
                )
                SettingsDivider(palette)
                SettingsRow(
                    icon = Icons.Default.BatterySaver,
                    title = Strings.get("settings_battery_title", language),
                    subtitle = if (batteryUnrestricted) {
                        Strings.get("settings_battery_allowed", language)
                    } else {
                        Strings.get("settings_battery_restricted", language)
                    },
                    palette = palette,
                    onClick = {
                        // Открываем системный список оптимизации батареи: без
                        // ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS и лишнего
                        // разрешения в манифесте (требование политики Play).
                        try {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
                                )
                            )
                        } catch (e: Exception) {
                            Logger.warn(
                                "Не удалось открыть настройки оптимизации батареи: ${e.message}",
                                tag = "Settings"
                            )
                        }
                    }
                )
            }
        }

        item {
            SettingsSection(
                title = Strings.get("settings_section_help", language),
                palette = palette
            )
            SettingsCard(palette = palette) {
                SettingsRow(
                    icon = Icons.AutoMirrored.Filled.MenuBook,
                    title = Strings.get("onb_menu_title", language),
                    subtitle = Strings.get("settings_manual_subtitle", language),
                    palette = palette,
                    onClick = onOpenManual
                )
                SettingsDivider(palette)
                SettingsRow(
                    icon = Icons.Default.AutoStories,
                    title = Strings.get("settings_guide_title", language),
                    subtitle = Strings.get("settings_guide_subtitle", language),
                    palette = palette,
                    onClick = onOpenOnboarding
                )
                SettingsDivider(palette)
                SettingsRow(
                    icon = Icons.Default.Info,
                    title = Strings.get("settings_about_title", language),
                    subtitle = versionLabel,
                    palette = palette,
                    showChevron = false
                )
            }
        }
    }

    if (showThemeDialog) {
        SettingsChoiceDialog(
            title = Strings.get("theme", language),
            options = listOf(
                0 to Strings.get("theme_dark", language),
                1 to Strings.get("theme_light", language),
                2 to Strings.get("theme_system", language)
            ),
            selected = appTheme,
            palette = palette,
            onSelect = {
                viewModel.setAppTheme(it)
                showThemeDialog = false
            },
            onDismiss = { showThemeDialog = false },
            closeLabel = Strings.get("close", language)
        )
    }

    if (showLanguageDialog) {
        SettingsChoiceDialog(
            title = Strings.get("language", language),
            options = languageChoices.map {
                it.value to Strings.get(it.labelKey, language)
            },
            selected = language,
            palette = palette,
            onSelect = {
                viewModel.setAppLanguage(it)
                showLanguageDialog = false
            },
            onDismiss = { showLanguageDialog = false },
            closeLabel = Strings.get("close", language)
        )
    }

    if (showCacheDialog) {
        AlertDialog(
            onDismissRequest = { showCacheDialog = false },
            modifier = Modifier.glassDialog(glassPalette(palette.isDark)),
            containerColor = Color.Transparent,
            shape = RoundedCornerShape(28.dp),
            title = {
                Text(
                    text = Strings.get("settings_cache_clear_title", language),
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = Strings.get("settings_cache_clear_text", language),
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCacheDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                SmartImageLoader.getInstance(context).clearCache()
                            }
                            Toast.makeText(
                                context,
                                Strings.get("cover_cache_success", language),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                ) {
                    Text(
                        text = Strings.get("settings_clear", language),
                        color = palette.danger,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCacheDialog = false }) {
                    Text(
                        text = Strings.get("cancel", language),
                        color = palette.textSecondary
                    )
                }
            }
        )
    }
}

/**
 * Простой диалог выбора одного значения (тема, язык) без тяжёлых выпадающих полей.
 */
@Composable
private fun <T> SettingsChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    palette: SettingsPalette,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    closeLabel: String
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.glassDialog(glassPalette(palette.isDark)),
        containerColor = Color.Transparent,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = title,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(value) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = value == selected,
                            onClick = { onSelect(value) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = palette.accent,
                                unselectedColor = palette.textSecondary
                            )
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = label,
                            color = palette.textPrimary,
                            fontSize = 15.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = closeLabel,
                    color = palette.accent,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    )
}
