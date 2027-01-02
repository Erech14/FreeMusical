package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.GlassActionButton
import com.example.ui.OptionalPlaybackUi
import com.example.ui.Strings
import com.example.ui.theme.*

internal enum class PlaybackMode { ORDERED, SHUFFLE, AI }

@Composable
internal fun LibraryHeader(
    glass: GlassPalette,
    language: String,
    query: String,
    onQueryChange: (String) -> Unit,
    onChangeFolder: (() -> Unit)?,
    isScanning: Boolean,
    onRefresh: () -> Unit,
    aiEnabled: Boolean,
    onOrdered: () -> Unit,
    onShuffle: () -> Unit,
    onAi: () -> Unit,
    onTarget: (String, Rect) -> Unit,
    hasTracks: Boolean = true,
    activeMode: PlaybackMode? = null
) {
    val extraModeLabel = if (aiEnabled) OptionalPlaybackUi.buttonLabel(language) else null
    val hasExtraMode = extraModeLabel != null
    val field = if (LocalGlassAccessibility.current.reduceTransparency) glass.inputFill
        else glass.inputFill.copy(.66f)
    val shape = RoundedCornerShape(20.dp)
    fun Modifier.target(key: String) = testTag(key).onGloballyPositioned { onTarget(key, it.boundsInRoot()) }
    fun Modifier.mode(mode: PlaybackMode): Modifier {
        val active = mode == activeMode
        val button = semantics { selected = active }
        if (!active) return button
        val tint = if (mode == PlaybackMode.AI) glass.amber else glass.accent
        return button.border(1.5.dp, tint, CircleShape)
            .background(tint.copy(alpha = .32f), CircleShape)
    }

    @Composable fun action() =
        Modifier.size(56.dp).glassSurface(CircleShape, glass).glassPress(glowColor = glass.accent)

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val labels = listOfNotNull(
            Strings.get("play_in_order", language),
            Strings.get("play_shuffle", language),
            extraModeLabel
        )
        val measurer = rememberTextMeasurer()
        val wide = maxWidth >= 480.dp && LocalConfiguration.current.screenHeightDp < 480
        // Даже при вводе с кнопкой очистки оставляем место для самого запроса.
        val searchMin = 160.dp + if (onChangeFolder != null) 128.dp else 64.dp
        val modesWidth = if (wide) {
            val available = maxWidth - 12.dp
            minOf(available * (if (hasExtraMode) .54f else .46f), available - searchMin)
        } else maxWidth
        val gap = 6.dp
        val room = modesWidth - gap * (labels.size - 1)
        val type = MaterialTheme.typography.labelLarge.let {
            when {
                room / labels.size < 100.dp -> it.copy(fontSize = 13.sp, letterSpacing = 0.sp)
                room / labels.size < 110.dp -> it.copy(fontSize = 13.5.sp, letterSpacing = 0.sp)
                else -> it
            }
        }
        val widths = with(LocalDensity.current) {
            labels.map { measurer.measure(it, style = type, maxLines = 1).size.width.toDp() + 10.dp }
        }
        val total = widths.reduce { a, b -> a + b }
        val search: @Composable (Modifier) -> Unit = { bounds ->
            Row(bounds, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = query,
                    onValueChange = onQueryChange,
                    textStyle = type,
                    placeholder = {
                        Text(Strings.get("search", language), style = type, color = glass.textSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Search, Strings.get("search", language), tint = glass.accent)
                    },
                    trailingIcon = if (query.isEmpty()) null else {
                        {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Default.Close, Strings.get("logs_clear_search", language), tint = glass.textPrimary)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp)
                        .border(1.dp, glass.inputBorder, shape).target("search_input"),
                    shape = shape,
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = glass.textPrimary,
                        unfocusedTextColor = glass.textPrimary,
                        focusedContainerColor = field,
                        unfocusedContainerColor = field,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = glass.accent
                    ),
                    singleLine = true
                )
                if (onChangeFolder != null) {
                    IconButton(onChangeFolder, modifier = action().testTag("change_folder_button")) {
                        Icon(Icons.Default.FolderOpen, Strings.get("change_folder", language), tint = glass.accent)
                    }
                }
                IconButton(onRefresh, modifier = action().target("scan_button"), enabled = !isScanning) {
                    if (isScanning) {
                        ScanProgressRing(glass, Modifier.size(24.dp).semantics {
                            contentDescription = Strings.get("scanning", language)
                        }, 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, Strings.get("refresh_library", language), tint = glass.accent)
                    }
                }
            }
        }
        val modes: @Composable () -> Unit = {
            // Сначала убираем декоративные значки. При крупном системном шрифте
            // оставляем у обычных режимов только иконки с доступными названиями.
            val icons = total + 22.dp * labels.size <= room
            val names = total <= room
            val aiName = hasExtraMode && (names || widths.last() + 96.dp <= room)
            val aiIcon = icons || (!names && (!aiName || widths.last() + 118.dp <= room))
            val extra = (room - total) / labels.size
            Row(Modifier.width(modesWidth), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap)) {
                fun button(index: Int): Modifier = when {
                    names -> Modifier.weight((widths[index] + extra).value)
                    aiName && index < 2 -> Modifier.width(48.dp)
                    else -> Modifier.weight(1f)
                }
                GlassActionButton(
                    text = labels[0],
                    icon = if (icons || !names) Icons.Default.PlayArrow else null,
                    onClick = onOrdered,
                    palette = glass,
                    enabled = hasTracks,
                    floating = true, compact = true, textStyle = type, showLabel = names,
                    modifier = button(0).target("play_in_order").mode(PlaybackMode.ORDERED)
                )
                GlassActionButton(
                    text = labels[1],
                    icon = if (icons || !names) Icons.Default.Shuffle else null,
                    onClick = onShuffle,
                    palette = glass,
                    enabled = hasTracks,
                    floating = true, compact = true, textStyle = type, showLabel = names,
                    modifier = button(1).target("play_shuffle").mode(PlaybackMode.SHUFFLE)
                )
                if (hasExtraMode) {
                    GlassActionButton(
                        text = labels[2],
                        icon = if (aiIcon) OptionalPlaybackUi.buttonIcon else null,
                        onClick = onAi,
                        palette = glass,
                        enabled = hasTracks,
                        floating = true, compact = true, textStyle = type, showLabel = aiName,
                        modifier = button(2).testTag(OptionalPlaybackUi.buttonTag).mode(PlaybackMode.AI)
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (wide) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    search(Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    modes()
                }
            } else {
                search(Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                modes()
            }
        }
    }
}
