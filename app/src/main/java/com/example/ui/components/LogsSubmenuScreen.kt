package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Dvr
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.LogEntry
import com.example.ui.LogLevel
import com.example.ui.Logger
import com.example.ui.Strings

private enum class LogsTab { APP, API, INFO }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsSubmenuScreen(
    language: String,
    isDark: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = settingsPalette(isDark)
    var selectedTab by remember { mutableStateOf(LogsTab.APP) }
    var searchQuery by remember { mutableStateOf("") }
    var levelFilter by remember { mutableStateOf<LogLevel?>(null) }
    var verboseLogging by remember { mutableStateOf(Logger.isDebugEnabled()) }

    val appLogs by Logger.appLogs.collectAsStateWithLifecycle()
    val apiLogs by Logger.apiLogs.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var showActionsMenu by remember { mutableStateOf(false) }

    val currentLogList = remember(selectedTab, appLogs, apiLogs, searchQuery, levelFilter) {
        var baseList = when (selectedTab) {
            LogsTab.APP -> appLogs
            LogsTab.API -> apiLogs
            LogsTab.INFO -> emptyList()
        }
        if (levelFilter != null) {
            baseList = baseList.filter { it.level == levelFilter }
        }
        if (searchQuery.isBlank()) {
            baseList
        } else {
            baseList.filter {
                it.message.contains(searchQuery, ignoreCase = true) ||
                    it.tag.contains(searchQuery, ignoreCase = true) ||
                    it.thread.contains(searchQuery, ignoreCase = true) ||
                    it.level.name.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(Logger.exportText().toByteArray())
                }
                Logger.info("Логи экспортированы в $uri", tag = "UI")
                Toast.makeText(
                    context,
                    Strings.get("logs_saved", language),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                Logger.error("Не удалось сохранить логи", e, "UI")
                Toast.makeText(
                    context,
                    Strings.get("logs_save_error", language).replace("%1", e.message ?: ""),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val systemInfoText = remember { Logger.systemInfo() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .imePadding()
    ) {
        // Плавающий стеклянный тулбар (навигационный слой)
        FloatingGlassTopBar(
            palette = palette,
            onBack = onBack,
            backContentDescription = Strings.get("close", language),
            title = {
                Column {
                    Text(
                        text = Strings.get("logs_title", language),
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp, lineHeight = 22.sp,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = Strings.get("logs_session", language)
                            .replace("%1", Logger.sessionId),
                        fontSize = 11.sp, lineHeight = 14.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            actions = {
                Box {
                    IconButton(onClick = { showActionsMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = Strings.get("logs_actions", language),
                            tint = palette.accent
                        )
                    }
                    DropdownMenu(
                        expanded = showActionsMenu,
                        onDismissRequest = { showActionsMenu = false },
                        containerColor = palette.dialog
                    ) {
                        // COPY: актуальный список или сервисная информация
                        DropdownMenuItem(
                            text = { Text(Strings.get("logs_copy", language), color = palette.textPrimary) },
                            leadingIcon = {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, tint = palette.accent)
                            },
                            onClick = {
                                showActionsMenu = false
                                val textToCopy = if (selectedTab == LogsTab.INFO) {
                                    systemInfoText
                                } else {
                                    currentLogList.joinToString("\n") { it.toFormattedString() }
                                }
                                clipboardManager.setText(AnnotatedString(textToCopy))
                                Toast.makeText(
                                    context,
                                    Strings.get("logs_copied", language),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )

                        // SHARE: полный дамп с сервисной информацией
                        DropdownMenuItem(
                            text = { Text(Strings.get("logs_share", language), color = palette.textPrimary) },
                            leadingIcon = {
                                Icon(Icons.Default.Share, contentDescription = null, tint = palette.accent)
                            },
                            onClick = {
                                showActionsMenu = false
                                shareLogs(context, language)
                            }
                        )

                        // EXPORT: сохранить в файл
                        DropdownMenuItem(
                            text = { Text(Strings.get("logs_export", language), color = palette.textPrimary) },
                            leadingIcon = {
                                Icon(Icons.Default.SaveAlt, contentDescription = null, tint = palette.accent)
                            },
                            onClick = {
                                showActionsMenu = false
                                exportLauncher.launch("freemusical_logs_${Logger.sessionId}.txt")
                            }
                        )

                        // CLEAR (для APP/API)
                        if (selectedTab != LogsTab.INFO) {
                            DropdownMenuItem(
                                text = { Text(Strings.get("logs_clear", language), color = palette.danger) },
                                leadingIcon = {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = palette.danger)
                                },
                                onClick = {
                                    showActionsMenu = false
                                    if (selectedTab == LogsTab.APP) Logger.clearAppLogs() else Logger.clearApiLogs()
                                    Toast.makeText(
                                        context,
                                        Strings.get("logs_cleared", language),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            )
                        }
                    }
                }
            }
        )

        val filters: @Composable (Boolean) -> Unit = { compact ->
            val spacing = if (compact) 0.dp else 4.dp
            BoxWithConstraints(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    .background(palette.card, RoundedCornerShape(14.dp)).padding(4.dp)
            ) {
                val cellWidth = (maxWidth - 8.dp) / 3
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val tab = Modifier.widthIn(min = cellWidth)
                    LogsTabButton(
                        tab, Icons.Default.Apps, "${Strings.get("logs_app", language)} (${appLogs.size})",
                        selectedTab == LogsTab.APP, palette
                    ) { selectedTab = LogsTab.APP }
                    LogsTabButton(
                        tab, Icons.Default.Api, "${Strings.get("logs_api", language)} (${apiLogs.size})",
                        selectedTab == LogsTab.API, palette
                    ) { selectedTab = LogsTab.API }
                    LogsTabButton(
                        tab, Icons.Default.Info, Strings.get("logs_info", language),
                        selectedTab == LogsTab.INFO, palette
                    ) { selectedTab = LogsTab.INFO }
                }
            }
            if (selectedTab != LogsTab.INFO) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = spacing),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LogLevelFilterChip(
                        label = Strings.get("all", language),
                        selected = levelFilter == null,
                        palette = palette
                    ) { levelFilter = null }
                    LogLevel.values().forEach { level ->
                        LogLevelFilterChip(
                            label = level.name,
                            selected = levelFilter == level,
                            palette = palette
                        ) {
                            levelFilter = if (levelFilter == level) null else level
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    LogLevelFilterChip(
                        label = if (verboseLogging) {
                            Strings.get("logs_verbose_on", language)
                        } else {
                            Strings.get("logs_verbose_off", language)
                        },
                        selected = verboseLogging,
                        palette = palette
                    ) {
                        verboseLogging = !verboseLogging
                        Logger.setMinLevel(if (verboseLogging) LogLevel.DEBUG else LogLevel.INFO)
                        Toast.makeText(
                            context,
                            Strings.get(
                                if (verboseLogging) "logs_verbose_on" else "logs_verbose_off",
                                language
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    placeholder = {
                        Text(Strings.get("logs_search_placeholder", language), color = palette.textSecondary,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = Strings.get("logs_clear_search", language),
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = spacing),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedBorderColor = palette.accent.copy(alpha = 0.5f),
                        unfocusedBorderColor = palette.border,
                        focusedContainerColor = palette.field,
                        unfocusedContainerColor = palette.field
                    )
                )

                if (!compact) Spacer(modifier = Modifier.height(8.dp))
            }
        }
        val panel: @Composable () -> Unit = {
            if (selectedTab == LogsTab.INFO) {
                SystemInfoPanel(
                    info = systemInfoText,
                    logFilePath = Logger.logFilePath(),
                    onCopy = {
                        clipboardManager.setText(AnnotatedString(systemInfoText))
                        Toast.makeText(context, Strings.get("logs_copied", language), Toast.LENGTH_SHORT).show()
                    },
                    onExport = { exportLauncher.launch("freemusical_logs_${Logger.sessionId}.txt") },
                    onShare = { shareLogs(context, language) },
                    palette = palette,
                    language = language
                )
            } else if (currentLogList.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = if (selectedTab == LogsTab.APP) Icons.AutoMirrored.Filled.Dvr else Icons.Default.Http,
                            contentDescription = null,
                            tint = palette.textSecondary.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = Strings.get("logs_empty", language),
                            color = palette.textSecondary,
                            fontSize = 14.sp
                        )
                    }
                }
            } else {
                SelectionContainer(
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(currentLogList.asReversed(), key = { it.id }) { logEntry ->
                            LogEntryItem(logEntry = logEntry, palette = palette)
                        }
                    }
                }
            }
        }

        // В низком окне фильтры над журналом могут занять всю высоту.
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            if (maxWidth >= 500.dp && maxHeight < 320.dp) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { filters(true) }
                    Box(Modifier.weight(1.15f)) { panel() }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    filters(false)
                    Box(Modifier.weight(1f)) { panel() }
                }
            }
        }
    }
}

@Composable
private fun LogsTabButton(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    palette: SettingsPalette,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.accent else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) palette.onAccent else palette.textSecondary,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = label,
                color = if (selected) palette.onAccent else palette.textSecondary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemInfoPanel(
    info: String,
    logFilePath: String?,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    palette: SettingsPalette,
    language: String
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onCopy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.button,
                    contentColor = palette.textPrimary
                )
            ) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = Strings.get("logs_copy_button", language),
                    fontSize = 12.sp,
                    color = palette.textPrimary
                )
            }
            Button(
                onClick = onExport,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.button,
                    contentColor = palette.textPrimary
                )
            ) {
                Icon(
                    Icons.Default.SaveAlt,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = Strings.get("logs_export_button", language),
                    fontSize = 12.sp,
                    color = palette.textPrimary
                )
            }
            Button(
                onClick = onShare,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.button,
                    contentColor = palette.textPrimary
                )
            ) {
                Icon(
                    Icons.Default.Share,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = Strings.get("logs_share_button", language),
                    fontSize = 12.sp,
                    color = palette.textPrimary
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = Strings.get("logs_service_info", language),
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        Spacer(Modifier.height(8.dp))

        SelectionContainer {
            Text(
                text = info,
                color = palette.textPrimary.copy(alpha = 0.9f),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = Strings.get("logs_file", language),
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = logFilePath ?: Strings.get("logs_file_missing", language),
            color = if (logFilePath != null) {
                palette.textPrimary.copy(alpha = 0.85f)
            } else {
                palette.textSecondary
            },
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )

        Spacer(modifier = Modifier.height(24.dp))
    }
}

private fun shareLogs(context: Context, language: String) {
    try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "FreeMusical logs ${Logger.sessionId}")
            putExtra(Intent.EXTRA_TEXT, Logger.exportText())
        }
        context.startActivity(Intent.createChooser(intent, Strings.get("logs_share", language)))
    } catch (e: Exception) {
        Logger.warn("Не удалось поделиться логами: ${e.message}", tag = "UI")
    }
}

@Composable
private fun LogEntryItem(
    logEntry: LogEntry,
    palette: SettingsPalette
) {
    val levelColor = when (logEntry.level) {
        LogLevel.ERROR -> if (palette.isDark) Color(0xFFFF8892) else Color(0xFF9A152C)
        LogLevel.WARN -> if (palette.isDark) Color(0xFFFF9F0A) else Color(0xFF8A4B00)
        LogLevel.INFO -> if (palette.isDark) palette.success else Color(0xFF085F39)
        LogLevel.DEBUG -> if (palette.isDark) Color(0xFFD58DFF) else Color(0xFF6A1B9A)
    }

    val containerBg = when (logEntry.level) {
        LogLevel.ERROR -> if (palette.isDark) Color(0xFF2C1014) else Color(0xFFFFEBEE)
        LogLevel.WARN -> if (palette.isDark) Color(0xFF2B200D) else Color(0xFFFFF4E5)
        else -> palette.card
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(containerBg)
            .border(0.5.dp, palette.border, RoundedCornerShape(8.dp))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // LEVEL BADGE
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(levelColor.copy(alpha = 0.10f))
                        .border(1.dp, levelColor.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = logEntry.level.name,
                        color = levelColor,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                // TAG
                Text(
                    text = "[${logEntry.tag}]",
                    color = palette.accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.width(6.dp))

                // THREAD
                Text(
                    text = logEntry.thread,
                    color = palette.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }

            // TIMESTAMP
            Text(
                text = logEntry.timestamp,
                color = palette.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                modifier = Modifier.padding(start = 8.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // MESSAGE CONTENT
        Text(
            text = logEntry.message,
            color = if (logEntry.level == LogLevel.ERROR) {
                if (palette.isDark) Color(0xFFFFB3B0) else Color(0xFF8E1B16)
            } else {
                palette.textPrimary.copy(alpha = 0.9f)
            },
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogLevelFilterChip(
    label: String,
    selected: Boolean,
    palette: SettingsPalette,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accent,
            selectedLabelColor = palette.onAccent,
            labelColor = palette.textSecondary
        )
    )
}
