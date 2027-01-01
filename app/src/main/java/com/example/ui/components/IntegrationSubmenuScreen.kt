package com.example.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.player.NowPlayingPlugin
import com.example.player.TrackApiConfig
import com.example.player.TrackHttpServer
import com.example.ui.Logger
import com.example.ui.Strings

/**
 * Меню настроек интеграций: системный broadcast и локальный HTTP-сервер.
 * Обе интеграции по умолчанию выключены.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntegrationSubmenuScreen(
    language: String,
    isDark: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = settingsPalette(isDark)
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    var broadcastEnabled by remember { mutableStateOf(TrackApiConfig.isBroadcastEnabled(context)) }
    var httpEnabled by remember { mutableStateOf(TrackApiConfig.isHttpEnabled(context)) }
    var portText by remember { mutableStateOf(TrackApiConfig.httpPort(context).toString()) }
    var appliedPort by remember { mutableStateOf(TrackApiConfig.httpPort(context)) }
    val running by TrackHttpServer.running.collectAsStateWithLifecycle()

    var localIp by remember { mutableStateOf(TrackHttpServer.localIpv4()) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                localIp = TrackHttpServer.localIpv4()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Исходник плагина exteraGram читается из assets; в него уже подставлен
    // актуальный порт HTTP-сервера.
    val pluginSource = remember(appliedPort) {
        runCatching { NowPlayingPlugin.source(context) }
            .onFailure { Logger.error("Не удалось прочитать плагин exteraGram", it, "UI") }
            .getOrNull()
    }

    val savePluginLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(NowPlayingPlugin.MIME_TYPE)
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val source = pluginSource
        val saved = source != null && runCatching {
            context.contentResolver.openOutputStream(uri)?.use { output ->
                output.write(source.toByteArray(Charsets.UTF_8))
            } ?: error("Не удалось открыть поток записи")
        }.onFailure {
            Logger.error("Не удалось сохранить плагин exteraGram", it, "UI")
        }.isSuccess
        Toast.makeText(
            context,
            Strings.get(if (saved) "integration_plugin_saved" else "integration_plugin_error", language),
            Toast.LENGTH_LONG
        ).show()
    }

    val portValue = portText.toIntOrNull()
    val portValid = portValue != null && portValue in TrackApiConfig.MIN_PORT..TrackApiConfig.MAX_PORT
    val portChanged = portValid && portValue != appliedPort

    val serverBase = TrackHttpServer.currentUrl() ?: "http://<ip>:$appliedPort/"

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        FloatingGlassTopBar(
            palette = palette,
            onBack = onBack,
            backContentDescription = Strings.get("close", language),
            title = {
                Text(
                    text = Strings.get("integration_title", language),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = palette.textPrimary
                )
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // ── Статус HTTP-сервера ──
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = palette.card),
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = Strings.get("integration_status", language),
                            color = palette.textSecondary,
                            fontSize = 13.sp
                        )
                        Text(
                            text = if (running) {
                                Strings.get("integration_running", language)
                            } else {
                                Strings.get("integration_stopped", language)
                            },
                            color = if (running) palette.accent else palette.textSecondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = Strings.get("integration_local_ip", language),
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                    Text(
                        text = localIp ?: TrackHttpServer.LOOPBACK_HOST,
                        color = palette.textPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp
                    )

                    if (running) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = TrackHttpServer.currentUrl() ?: "-",
                            color = palette.accent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val url = TrackHttpServer.currentUrl()
                                if (url != null) {
                                    clipboardManager.setText(AnnotatedString(url))
                                    Toast.makeText(
                                        context,
                                        Strings.get("integration_url_copied", language),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            enabled = running,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.button,
                                contentColor = palette.textPrimary,
                                disabledContainerColor = palette.button.copy(alpha = 0.45f),
                                disabledContentColor = palette.textSecondary.copy(alpha = .65f)
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                tint = if (running) palette.accent else LocalContentColor.current,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = Strings.get("integration_copy_url", language),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── Broadcast ──
            IntegrationSwitchRow(
                title = Strings.get("integration_broadcast", language),
                description = Strings.get("integration_broadcast_desc", language),
                checked = broadcastEnabled,
                palette = palette,
                onCheckedChange = { enabled ->
                    broadcastEnabled = enabled
                    TrackApiConfig.setBroadcastEnabled(context, enabled)
                    Toast.makeText(
                        context,
                        Strings.get(
                            if (enabled) "integration_enabled_toast" else "integration_disabled_toast",
                            language
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // ── HTTP-сервер ──
            IntegrationSwitchRow(
                title = Strings.get("integration_http", language),
                description = Strings.get("integration_http_desc", language),
                checked = httpEnabled,
                palette = palette,
                onCheckedChange = { enabled ->
                    httpEnabled = enabled
                    TrackApiConfig.setHttpEnabled(context, enabled)
                    if (enabled && TrackHttpServer.localIpv4() == null) {
                        Toast.makeText(
                            context,
                            Strings.get("integration_no_wifi", language),
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            Strings.get(
                                if (enabled) "integration_enabled_toast" else "integration_disabled_toast",
                                language
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )

            Spacer(modifier = Modifier.height(20.dp))

            // ── Порт ──
            Text(
                text = Strings.get("integration_port", language),
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { input ->
                        if (input.length <= 5 && input.all { it.isDigit() }) {
                            portText = input
                        }
                    },
                    singleLine = true,
                    isError = portText.isNotEmpty() && !portValid,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedBorderColor = palette.accent.copy(alpha = 0.6f),
                        unfocusedBorderColor = palette.border,
                        focusedContainerColor = palette.field,
                        unfocusedContainerColor = palette.field
                    )
                )
                Spacer(modifier = Modifier.width(12.dp))
                Button(
                    onClick = {
                        val port = portText.toIntOrNull()
                        if (port != null && port in TrackApiConfig.MIN_PORT..TrackApiConfig.MAX_PORT) {
                            TrackApiConfig.setHttpPort(context, port)
                            appliedPort = port
                            Toast.makeText(
                                context,
                                Strings.get("integration_port_saved", language),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = portChanged,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                        disabledContainerColor = palette.button.copy(alpha = 0.45f),
                        disabledContentColor = palette.textSecondary
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = Strings.get("integration_apply", language),
                        color = if (portChanged) palette.onAccent else palette.textSecondary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = Strings.get("integration_port_hint", language),
                color = palette.textSecondary,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(24.dp))

            // ── Плагин для exteraGram ──
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = palette.card),
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    Text(
                        text = Strings.get("integration_plugin_title", language),
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = Strings.get("integration_plugin_desc", language),
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { savePluginLauncher.launch(NowPlayingPlugin.FILE_NAME) },
                        enabled = pluginSource != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                            disabledContainerColor = palette.button.copy(alpha = 0.45f),
                            disabledContentColor = palette.textSecondary
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            tint = if (pluginSource != null) palette.onAccent else palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = Strings.get("integration_plugin_download", language),
                            color = if (pluginSource != null) palette.onAccent else palette.textSecondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = Strings.get("integration_plugin_hint", language),
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${serverBase}plugin",
                        color = if (running) palette.accent else palette.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // ── Эндпоинты ──
            Text(
                text = Strings.get("integration_endpoints", language),
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "GET ${serverBase}status\nGET ${serverBase}events\nGET ${serverBase}plugin",
                color = palette.textPrimary.copy(alpha = 0.85f),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun IntegrationSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    palette: SettingsPalette,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                color = palette.textSecondary,
                fontSize = 11.sp
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onAccent,
                checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.textSecondary,
                uncheckedTrackColor = palette.uncheckedTrack
            )
        )
    }
}
