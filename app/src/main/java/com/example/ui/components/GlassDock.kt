package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Track
import com.example.ui.BottomPlayBar
import com.example.ui.Strings
import com.example.ui.theme.*
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun GlassDock(
    modifier: Modifier,
    backdrop: LiquidBackdrop?,
    glass: GlassPalette,
    language: String,
    selectedTab: Int,
    onSelect: (Int) -> Unit,
    onNavBounds: (Rect) -> Unit,
    track: Track?,
    isPlaying: Boolean,
    position: StateFlow<Long>,
    duration: Long,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    onExpand: () -> Unit,
    aiActive: Boolean = false
) {
    val shape = RoundedCornerShape(32.dp)
    val configuration = LocalConfiguration.current
    // В восстановленной ИИ-сессии квадрат «Стоп» нужен ещё до первого трека.
    val showPlayer = track != null || aiActive
    val wide = showPlayer && configuration.screenHeightDp < 480 && configuration.screenWidthDp >= 540
    val player: @Composable (Modifier) -> Unit = { bounds ->
        if (showPlayer) {
            Column(bounds) {
                BottomPlayBar(track, isPlaying, onPlayPause, onStop, onExpand, glass.isDark, language)
                val elapsed = position.collectAsStateWithLifecycle()
                Canvas(Modifier.fillMaxWidth().padding(horizontal = 22.dp).height(2.dp)) {
                    val y = size.height / 2
                    val progress = if (duration > 0) (elapsed.value.toFloat() / duration).coerceIn(0f, 1f) else 0f
                    drawLine(glass.textPrimary.copy(.14f), Offset(0f, y), Offset(size.width, y), size.height)
                    if (progress > 0f) drawLine(glass.accent, Offset(0f, y),
                        Offset(size.width * progress, y), size.height, StrokeCap.Round)
                }
            }
        }
    }
    val surface = Modifier.glassSurface(shape, glass, emphasis = 1.08f)
    Box(modifier.widthIn(max = if (wide) 790.dp else 470.dp).fillMaxWidth().shadow(14.dp, shape)) {
        DockBackdrop(backdrop, glass)
        if (wide) {
            Row(surface, verticalAlignment = Alignment.CenterVertically) {
                player(Modifier.weight(1.15f).padding(bottom = 4.dp))
                DockTabs(Modifier.weight(1f), glass, language, selectedTab, onSelect, onNavBounds)
            }
        } else {
            Column(surface) {
                player(Modifier.fillMaxWidth())
                DockTabs(Modifier.fillMaxWidth(), glass, language, selectedTab, onSelect, onNavBounds)
            }
        }
    }
}

@Composable
private fun DockTabs(
    modifier: Modifier,
    glass: GlassPalette,
    language: String,
    selectedTab: Int,
    onSelect: (Int) -> Unit,
    onNavBounds: (Rect) -> Unit
) {
    val motion = LocalGlassAccessibility.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var dragging by remember { mutableStateOf<Float?>(null) }
    val select by rememberUpdatedState(onSelect)
    val tab by animateFloatAsState(
        dragging ?: selectedTab.toFloat(),
        glassSpringSpec(motion.reduceMotion, .8f, if (dragging == null) 450f else 1400f),
        label = "tab"
    )
    val tabs = listOf(
        "tab_main" to Icons.Default.MusicNote,
        "tab_playlists" to Icons.AutoMirrored.Filled.QueueMusic,
        "tab_settings" to Icons.Default.Settings
    )
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge.copy(
        fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Bold
    )
    BoxWithConstraints(modifier.padding(7.dp)) {
        val cellWidth = with(LocalDensity.current) { (maxWidth / 3 - 4.dp).toPx() }
        val labelsFit = tabs.all { (key, _) ->
            measurer.measure(Strings.get(key, language), style = style).size.width <= cellWidth
        }
        Row(
            Modifier.fillMaxWidth().selectableGroup()
                .onGloballyPositioned { onNavBounds(it.boundsInRoot()) }
                .pointerInput(rtl) {
                    fun tabAt(x: Float): Float {
                        val distance = if (rtl) size.width - x else x
                        return (3f * distance / size.width.coerceAtLeast(1) - .5f).coerceIn(0f, 2f)
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = tabAt(it.x) },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragging = tabAt(change.position.x)
                        },
                        onDragCancel = { dragging = null },
                        onDragEnd = {
                            dragging?.let { select(it.roundToInt()) }
                            dragging = null
                        }
                    )
                }
                .drawWithCache {
                    val cell = size.width / 3
                    val corner = CornerRadius(size.height / 2)
                    val rim = Brush.linearGradient(listOf(Color.White.copy(.65f),
                        glass.accent.copy(.1f), Color.White.copy(.46f)))
                    val fill = if (motion.reduceTransparency) glass.contentCardSelected
                        else glass.accent.copy(if (glass.isDark) .18f else .12f)
                    val stroke = Stroke(.8.dp.toPx())
                    onDrawBehind {
                        val index = if (rtl) 2f - tab else tab
                        val start = Offset(cell * index.coerceIn(0f, 2f) + 1.dp.toPx(), 0f)
                        val extent = Size(cell - 2.dp.toPx(), size.height)
                        drawRoundRect(fill, start, extent, corner)
                        drawRoundRect(rim, start, extent, corner, style = stroke)
                    }
                }
        ) {
            tabs.forEachIndexed { index, (key, icon) ->
                val selected = index == selectedTab
                val label = Strings.get(key, language)
                val ink = if ((dragging?.roundToInt() ?: selectedTab) == index) glass.accent else glass.textPrimary
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(50))
                        .glassPress(glowColor = glass.accent)
                        .selectable(selected, role = Role.Tab, onClick = { onSelect(index) })
                        .heightIn(min = 48.dp)
                        .padding(vertical = 7.dp, horizontal = 2.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(icon, if (labelsFit) null else label, Modifier.size(23.dp), tint = ink)
                    if (labelsFit) {
                        Text(label, color = ink, style = style, maxLines = 1,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}
