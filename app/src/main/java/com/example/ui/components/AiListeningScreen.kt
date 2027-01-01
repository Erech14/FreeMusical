package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Track
import com.example.data.formatDuration
import com.example.player.BeatWindow
import com.example.ui.Strings
import com.example.ui.theme.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** После перехода в композиции остаётся только один плеер. */
@Composable
internal fun ListeningModeTransition(
    active: Boolean,
    glass: GlassPalette,
    aiPlayer: @Composable (artMotion: Modifier) -> Unit,
    library: @Composable BoxScope.() -> Unit
) {
    val still = LocalGlassAccessibility.current.reduceMotion
    AnimatedContent(
        targetState = active,
        modifier = Modifier.fillMaxSize().background(glass.bgTop),
        transitionSpec = {
            when {
                still -> EnterTransition.None togetherWith ExitTransition.None
                targetState -> fadeIn(tween(220, delayMillis = 40)) togetherWith
                    (fadeOut(tween(160)) + scaleOut(tween(200), targetScale = .98f))
                else -> (fadeIn(tween(180, delayMillis = 40)) +
                    scaleIn(tween(240, easing = LinearOutSlowInEasing), initialScale = .98f)) togetherWith
                    fadeOut(tween(160))
            }.using(null)
        },
        label = "listening_mode"
    ) { ai ->
        // Пока старый экран растворяется, его кнопки уже недоступны.
        val outgoing = if (ai == active) Modifier else Modifier
            .clearAndSetSemantics {}
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        val artMotion = if (still || !ai) Modifier else Modifier.animateEnterExit(
            enter = scaleIn(tween(340, easing = LinearOutSlowInEasing), initialScale = .90f) +
                slideInVertically(tween(320, easing = LinearOutSlowInEasing)) { it / 22 },
            exit = scaleOut(tween(180, easing = FastOutSlowInEasing), targetScale = .94f)
        )
        Box(Modifier.fillMaxSize().then(outgoing)) {
            if (ai) aiPlayer(artMotion) else library()
        }
    }
}

@Composable
internal fun AiListeningScreen(
    track: Track?,
    artwork: Bitmap?,
    isPlaying: Boolean,
    position: StateFlow<Long>,
    duration: Long,
    hasTracks: Boolean,
    fallback: String?,
    error: String?,
    glass: GlassPalette,
    language: String,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    artMotion: Modifier = Modifier,
    beats: Flow<BeatWindow> = emptyFlow()
) {
    val quiet = LocalGlassAccessibility.current.reduceTransparency
    val sky = if (glass.isDark) Color(0xFF211927) else Color(0xFFFFECE1)
    Column(
        modifier.fillMaxSize().testTag("ai_player")
            .background(Brush.verticalGradient(listOf(if (quiet) glass.bgTop else sky, glass.bgBottom)))
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val modeColor = when {
                track == null -> glass.textPrimary
                glass.isDark -> glass.amber
                else -> Color(0xFF99450C)
            }
            Icon(Icons.Default.AutoAwesome, null, Modifier.size(24.dp), tint = modeColor)
            Spacer(Modifier.width(10.dp))
            Text(
                Strings.get("ai_button", language), Modifier.weight(1f).semantics { heading() },
                color = modeColor, style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            IconButton(
                onClick = onCollapse,
                modifier = Modifier.size(48.dp).glassSurface(CircleShape, glass)
                    .glassPress(glowColor = glass.amber).testTag("ai_collapse")
            ) {
                Icon(Icons.Default.KeyboardArrowDown, Strings.get("collapse_player", language), Modifier.size(30.dp), tint = glass.textPrimary)
            }
        }
        BoxWithConstraints(Modifier.widthIn(max = 1060.dp).fillMaxSize()) {
            val wide = maxWidth > maxHeight && maxWidth >= 500.dp
            val compact = maxHeight < 500.dp
            val hintUnderArt = wide && maxHeight < 224.dp * LocalDensity.current.fontScale
            val hint: @Composable () -> Unit = {
                val message = when {
                    error != null -> error
                    !hasTracks -> Strings.get("add_folder", language)
                    fallback != null -> fallback
                    else -> Strings.get("ai_auto_queue", language)
                }
                Text(
                    message,
                    Modifier.padding(
                        horizontal = if (hintUnderArt) 12.dp else 0.dp,
                        vertical = if (compact) 8.dp else 20.dp
                    ),
                    color = if (error == null) glass.textMuted else MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium
                )
            }
            val controls: @Composable (Modifier) -> Unit = { bounds ->
                Column(
                    bounds.widthIn(max = 460.dp).fillMaxWidth()
                        .padding(horizontal = if (compact) 18.dp else 26.dp)
                        .padding(bottom = if (compact) 12.dp else 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Крупный системный шрифт не должен сдвигать кнопки за край экрана.
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            track?.let { it.title.ifBlank { it.fileName } }
                                ?: Strings.get(if (hasTracks) "ai_ready" else "library_empty", language),
                            color = glass.textPrimary,
                            style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                            textAlign = TextAlign.Center, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis
                        )
                        if (track != null) {
                            Text(
                                track.artist.ifBlank { Strings.get("artist_unknown", language) },
                                Modifier.padding(top = 5.dp), color = glass.textSecondary,
                                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(if (compact) 12.dp else 28.dp))
                            ListeningProgress(position, duration, glass)
                        }
                        if (!hintUnderArt) hint()
                    }
                    if (hintUnderArt) Spacer(Modifier.height(12.dp))
                    ListeningControls(track, isPlaying, hasTracks, compact, glass, language, onPlayPause, onNext)
                }
            }
            val art: @Composable (Modifier) -> Unit = { bounds ->
                ListeningArtwork(artwork, glass, language, bounds.then(artMotion)) {
                    ListeningWaves(track, isPlaying, beats, glass)
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        art(Modifier.weight(1f).fillMaxWidth())
                        if (hintUnderArt) hint()
                    }
                    controls(Modifier.weight(1.05f))
                }
            } else {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    art(Modifier.weight(1f).fillMaxWidth())
                    controls(Modifier)
                }
            }
        }
    }
}

/** Только индикатор. Позиция не изменяется ни касанием, ни через TalkBack. */
@Composable
private fun ListeningProgress(position: StateFlow<Long>, duration: Long, glass: GlassPalette) {
    val elapsed by position.collectAsStateWithLifecycle()
    val total = duration.coerceAtLeast(0L)
    val time = elapsed.coerceIn(0L, total)
    val progress = if (total == 0L) 0f else time.toFloat() / total
    Box(
        Modifier.fillMaxWidth().height(4.dp).progressSemantics(progress)
            .clip(CircleShape).background(glass.textPrimary.copy(.15f))
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(glass.amberBrush, CircleShape))
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatDuration(time), color = glass.textSecondary, style = MaterialTheme.typography.bodySmall)
        Text(formatDuration(total), color = glass.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ListeningControls(
    track: Track?,
    playing: Boolean,
    hasTracks: Boolean,
    compact: Boolean,
    glass: GlassPalette,
    language: String,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    if (track == null && !hasTracks) return
    val height = if (compact) 58.dp else 72.dp
    val label = Strings.get(when {
        playing -> "ai_pause"
        track != null -> "ai_resume"
        else -> "ai_listen"
    }, language)
    val style = MaterialTheme.typography.titleMedium
    Row(
        Modifier.widthIn(max = 320.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BoxWithConstraints(
            Modifier.weight(1f).height(height).clip(CircleShape).background(glass.amberBrush)
                .glassPress(glowColor = Color.White)
                .clickable(role = Role.Button, onClick = onPlayPause)
                .testTag(if (playing) "pause_button" else "play_button"),
            contentAlignment = Alignment.Center
        ) {
            val labelWidth = rememberTextMeasurer().measure(label, style, maxLines = 1).size.width
            val showLabel = with(LocalDensity.current) { labelWidth.toDp() + 64.dp <= maxWidth }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (showLabel) null else label,
                    modifier = Modifier.size(32.dp), tint = glass.onAccentDark
                )
                if (showLabel) Text(label, style = style, color = glass.onAccentDark, maxLines = 1)
            }
        }
        if (track != null && hasTracks) {
            IconButton(
                onClick = onNext,
                modifier = Modifier.size(height).glassSurface(CircleShape, glass)
                    .glassPress(glowColor = glass.amber).testTag("next_button")
            ) {
                Icon(Icons.Default.SkipNext, Strings.get("next_track", language),
                    Modifier.size(32.dp), tint = glass.textPrimary)
            }
        }
    }
}

@Composable
private fun ListeningArtwork(
    artwork: Bitmap?,
    glass: GlassPalette,
    language: String,
    modifier: Modifier,
    waves: @Composable () -> Unit
) {
    val quiet = LocalGlassAccessibility.current.reduceTransparency
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight - 20.dp, 520.dp)
        if (side < 64.dp) return@BoxWithConstraints
        Box(Modifier.size(side), contentAlignment = Alignment.Center) {
            if (!quiet) waves()
            if (artwork != null) {
                val shape = RoundedCornerShape(12)
                Image(
                    artwork.asImageBitmap(), Strings.get("cover_art", language),
                    Modifier.fillMaxSize(.66f).shadow(20.dp, shape).border(1.dp, Color.White.copy(.46f), shape),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(Modifier.fillMaxSize(.62f).shadow(16.dp, CircleShape).soundDisc(glass))
            }
        }
    }
}

/** Обложка для записей без иллюстрации и для восстановленного режима до старта. */
private fun Modifier.soundDisc(glass: GlassPalette) = drawWithCache {
    val r = size.minDimension / 2
    val ink = Color(0xFF181528)
    val shine = Brush.sweepGradient(
        0f to ink, .14f to Color(0xFF7156A7), .23f to Color(0xFFD8B6FF), .29f to Color(0xFF7E73CC),
        .45f to ink, .59f to Color(0xFFA85F6F), .68f to Color(0xFFFFD6AC),
        .73f to glass.amber, .86f to Color(0xFF6D3E5F), 1f to ink
    )
    val face = Brush.radialGradient(
        0f to ink, .38f to ink.copy(.9f), .59f to ink.copy(.25f),
        .82f to ink.copy(.55f), .98f to ink.copy(.08f), 1f to Color.White.copy(.74f),
        radius = r
    )
    val groove = Stroke((r * .003f).coerceAtLeast(.7f))
    val heights = listOf(.07f, .16f, .25f, .12f, .20f, .10f, .05f)
    onDrawBehind {
        drawCircle(shine)
        drawCircle(face)
        repeat(24) { i ->
            drawCircle(Color.White.copy(if (i % 6 == 0) .28f else .12f), r * (.50f + i * .02f), style = groove)
        }
        drawCircle(ink, r * .42f)
        drawCircle(shine, r * .42f, style = Stroke(r * .012f))
        heights.forEachIndexed { i, h ->
            val x = center.x + (i - 3) * r * .085f
            drawLine(Color.White, Offset(x, center.y - h * r), Offset(x, center.y + h * r),
                strokeWidth = .045f * r, cap = StrokeCap.Round)
        }
    }
}
