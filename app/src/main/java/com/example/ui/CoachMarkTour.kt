package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.glassPalette
import com.example.ui.theme.glassSurface
import com.example.ui.theme.solidSurface

/**
 * A single step of the interactive on-screen manual.
 *
 * @param targetKey Key of a registered on-screen element to spotlight. `null` dims the
 *   whole screen (used for intro/outro and the file-naming explanation).
 * @param tab       Tab that must be open for [targetKey] to exist, or `null` to stay put.
 */
private data class CoachStep(
    val targetKey: String?,
    val tab: Int?,
    val titleKey: String,
    val bodyKey: String,
    val example: List<String> = emptyList()
)

private fun coachSteps(): List<CoachStep> = listOf(
    CoachStep(null, null, "tour_s1_title", "tour_s1_body"),
    CoachStep("search_input", 0, "tour_s2_title", "tour_s2_body"),
    CoachStep("scan_button", 0, "tour_s3_title", "tour_s3_body"),
    CoachStep("play_in_order", 0, "tour_s4_title", "tour_s4_body"),
    CoachStep("play_shuffle", 0, "tour_s5_title", "tour_s5_body"),
    CoachStep(
        null, 0, "tour_s6_title", "tour_s6_body",
        example = listOf(
            "010_Queen_Bohemian Rhapsody.mp3",
            "002_Yesterday.mp3",
            "001_Imagine.mp3"
        )
    ),
    CoachStep("nav_bar", null, "tour_s8_title", "tour_s8_body"),
    CoachStep("playlists_add", 1, "tour_s9_title", "tour_s9_body"),
    CoachStep("settings_appearance", 2, "tour_s10_title", "tour_s10_body"),
    CoachStep(null, null, "tour_s11_title", "tour_s11_body")
)

/**
 * Full-screen "spotlight" manual: dims the whole screen except the element currently
 * being explained, which is punched out (kept bright) and outlined, with an explanatory
 * card shown above or below it.
 *
 * @param targets     Live map of element keys to their bounds in root coordinates.
 * @param onSelectTab Switches the app's active tab so a step's target becomes visible.
 */
@Composable
fun CoachMarkTour(
    targets: Map<String, Rect>,
    language: String,
    isDark: Boolean,
    onSelectTab: (Int) -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val steps = remember { coachSteps() }
    var index by rememberSaveable { mutableStateOf(0) }
    val step = steps[index]

    // Back should step through the manual, not silently mark it completed.
    BackHandler {
        if (index > 0) index-- else onFinish()
    }

    // Bring the required tab forward before drawing the step's highlight.
    LaunchedEffect(index) {
        step.tab?.let { onSelectTab(it) }
    }

    val density = LocalDensity.current
    val glass = glassPalette(isDark)
    val contentColor = glass.textPrimary
    val secondaryColor = glass.textSecondary
    val panelColor = glass.dialog
    val panelBorder = glass.glassBorder

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("coach_tour")
    ) {
        val screenWidthPx = with(density) { maxWidth.toPx() }
        val screenHeightPx = with(density) { maxHeight.toPx() }
        val padPx = with(density) { 6.dp.toPx() }

        val safe = WindowInsets.safeDrawing
        val top = safe.getTop(density).toFloat()
        val bottom = screenHeightPx - safe.getBottom(density)
        val hole = step.targetKey?.let { targets[it] }
        val highlight = hole?.let {
            Rect(
                left = (it.left - padPx).coerceIn(0f, screenWidthPx),
                top = (it.top - padPx).coerceIn(0f, screenHeightPx),
                right = (it.right + padPx).coerceIn(0f, screenWidthPx),
                bottom = (it.bottom + padPx).coerceIn(0f, screenHeightPx)
            )
        }?.takeIf { it.width > 0f && it.height > 0f }
        // Карточку вписываем в большую из двух свободных областей. Если цель
        // занимает почти весь экран, оставляем место для прокрутки подсказки.
        val above = (highlight?.top ?: bottom) - top
        val below = bottom - (highlight?.bottom ?: top)
        val showAbove = above > below
        val available = with(density) {
            maxOf(above, below).toDp().coerceAtLeast(120.dp).coerceAtMost((bottom - top).toDp().coerceAtLeast(0.dp))
        }
        val panelAlignment = when {
            highlight == null -> Alignment.Center
            showAbove -> Alignment.TopCenter
            else -> Alignment.BottomCenter
        }

        // Dim layer with a transparent "hole" over the spotlighted element.
        // Offscreen compositing keeps BlendMode.Clear from erasing the app behind it.
        val interaction = remember { MutableInteractionSource() }
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = { /* block taps while the manual is open */ }
                )
        ) {
            drawRect(if (isDark) Color.Black.copy(alpha = 0.72f) else Color(0xFF13233C).copy(.46f))
            if (highlight != null) {
                val radius = CornerRadius(18.dp.toPx(), 18.dp.toPx())
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(highlight.left, highlight.top),
                    size = Size(highlight.width, highlight.height),
                    cornerRadius = radius,
                    blendMode = BlendMode.Clear
                )
                drawRoundRect(
                    color = if (isDark) glass.cyan else glass.accent,
                    topLeft = Offset(highlight.left, highlight.top),
                    size = Size(highlight.width, highlight.height),
                    cornerRadius = radius,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }

        CoachPanel(
            step = step,
            language = language,
            index = index,
            total = steps.size,
            isDark = isDark,
            contentColor = contentColor,
            secondaryColor = secondaryColor,
            panelColor = panelColor,
            panelBorder = panelBorder,
            onBack = { if (index > 0) index-- },
            onNext = { if (index < steps.lastIndex) index++ else onFinish() },
            onSkip = onFinish,
            modifier = Modifier
                .align(panelAlignment)
                .safeDrawingPadding()
                .widthIn(max = 520.dp)
                .heightIn(max = available)
                .padding(horizontal = 16.dp, vertical = if (available < 240.dp) 6.dp else 16.dp)
                .testTag("coach_panel")
        )
    }
}

@Composable
private fun CoachPanel(
    step: CoachStep,
    language: String,
    index: Int,
    total: Int,
    isDark: Boolean,
    contentColor: Color,
    secondaryColor: Color,
    panelColor: Color,
    panelBorder: Color,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLast = index == total - 1
    val glass = glassPalette(isDark)
    val stepAccent = glass.accent
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 560.dp)
            .background(panelColor.copy(.78f), RoundedCornerShape(30.dp))
            .glassSurface(
                shape = RoundedCornerShape(30.dp),
                palette = glass,
                emphasis = 1.25f,
                accentTint = glass.iris
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(key(index) { rememberScrollState() })
                .padding(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = Strings.get("onb_step", language)
                        .replace("%1", (index + 1).toString())
                        .replace("%2", total.toString()),
                    color = stepAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onSkip,
                    modifier = Modifier.testTag("coach_skip")
                ) {
                    Text(
                        text = Strings.get("onb_skip", language),
                        color = secondaryColor,
                        fontSize = 13.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = Strings.get(step.titleKey, language),
                color = contentColor,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = Strings.get(step.bodyKey, language),
                color = secondaryColor,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
            if (step.example.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = Strings.get("tour_example_label", language),
                    color = secondaryColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .solidSurface(
                            shape = RoundedCornerShape(14.dp),
                            fill = glass.matteFill,
                            border = glass.matteBorder
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    step.example.forEach { line ->
                        Text(
                            text = line,
                            color = contentColor,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 22.sp
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) {
                    GlassActionButton(
                        text = Strings.get("onb_back", language),
                        onClick = onBack,
                        palette = glass,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                }
                GlassActionButton(
                    text = if (isLast) Strings.get("onb_finish", language) else Strings.get("onb_next", language),
                    onClick = onNext,
                    palette = glass,
                    primary = true,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("coach_next")
                )
            }
        }
    }
}
