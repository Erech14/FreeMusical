package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalGlassAccessibility
import kotlinx.coroutines.isActive

/** Прозрачная виниловая пластинка с интерференционными бликами и дорожками. */
@Composable
fun RotatingVinyl(isPlaying: Boolean, modifier: Modifier = Modifier, seed: Int = 0) {
    val rotate = isPlaying && !LocalGlassAccessibility.current.reduceMotion
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(rotate) {
        if (!rotate) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            angle = (angle + (now - last) * 0.00000003f) % 360f
            last = now
        }
    }
    Box(modifier.shadow(8.dp, CircleShape)
        .graphicsLayer { rotationZ = angle }
        .drawWithCache {
            val r = size.minDimension * .5f
            val center = Offset(size.width / 2, size.height / 2)
            val hue = ((seed ushr 1) % 360).toFloat()
            val cyan = if (seed == 0) Color(0xFF81FFE5) else Color.hsv(hue, .52f, 1f)
            val violet = if (seed == 0) Color(0xFF9690FF) else Color.hsv((hue + 73f) % 360f, .52f, 1f)
            val ink = Color(0xFF10213D)
            val spectrum = Brush.sweepGradient(
                0f to ink, .08f to violet, .145f to Color(0xFFDCEFFF), .18f to cyan,
                .28f to Color(0xFF1F516A), .43f to ink, .53f to violet,
                .60f to Color(0xFFE5DDFF), .63f to cyan, .75f to Color(0xFF295284), 1f to ink
            )
            val bevel = Brush.radialGradient(
                0f to ink, .33f to ink.copy(.72f), .37f to Color.White.copy(.12f),
                .39f to ink.copy(.48f), .84f to ink.copy(.19f), .94f to ink.copy(.55f),
                .965f to cyan.copy(.25f), 1f to Color.White.copy(.82f), radius = r.coerceAtLeast(1f)
            )
            val label = Brush.linearGradient(listOf(violet, cyan), center * .68f, center * 1.32f)
            val grooves = if (r > 48.dp.toPx()) 38 else 6
            val hairline = Stroke((r * .0025f).coerceAtLeast(.7f))
            onDrawBehind {
                drawCircle(spectrum, r)
                drawCircle(bevel, r)
                repeat(grooves) { i ->
                    drawCircle(Color.White.copy(if (i % 6 == 0) .32f else .14f),
                        r * (.41f + .52f * i / grooves), style = hairline)
                }
                drawCircle(Color.White.copy(.74f), r * .98f, style = hairline)
                drawCircle(ink, r * .36f)
                drawCircle(label, r * .325f)
                drawCircle(ink.copy(.4f), r * .27f, style = hairline)
                drawCircle(ink, r * .075f)
                drawCircle(Color.White.copy(.88f), r * .077f, style = hairline)
            }
        })
}
