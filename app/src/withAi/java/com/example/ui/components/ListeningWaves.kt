package com.example.ui.components

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.Track
import com.example.player.BeatWindow
import com.example.ui.theme.GlassPalette
import com.example.ui.theme.LocalGlassAccessibility
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
internal fun ListeningWaves(track: Track?, playing: Boolean, beats: Flow<BeatWindow>, glass: GlassPalette) {
    val motion = remember(track) { WaveMotion() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (playing && track != null && !LocalGlassAccessibility.current.reduceMotion) {
        LaunchedEffect(lifecycle, motion, beats) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var window: BeatWindow? = null
                launch { beats.collect { window = it } }
                var previous = 0L
                while (isActive) {
                    withInfiniteAnimationFrameNanos { now ->
                        if (previous != 0L) {
                            motion.advance(previous, now, window)
                        }
                        previous = now
                    }
                }
            }
        }
    }
    // Отдельный слой: кадр волн не перерисовывает диск, обложку и элементы управления.
    Spacer(Modifier.fillMaxSize().testTag("ai_waves").graphicsLayer().soundWaves(glass, motion))
}

internal class WaveMotion {
    var elapsed by mutableLongStateOf(0L)
        private set
    var pulse by mutableFloatStateOf(0f)
        private set
    var outerPulse by mutableFloatStateOf(0f)
        private set

    fun advance(previous: Long, now: Long, window: BeatWindow?) {
        val dt = (now - previous).coerceIn(0L, 50_000_000L)
        elapsed += dt
        // Берём середину интервала. Запас PCM компенсирует инерцию ленты.
        val target = window?.pulseAt(now - dt / 2 + 40_000_000L) ?: 0f
        // Два последовательных фильтра с постоянной времени 30 мс. Точное
        // решение на интервале кадра сохраняет отставание края и при 60, и при 120 Гц.
        val step = dt / 30_000_000f
        val decay = exp(-step)
        outerPulse = target + (outerPulse - target + (pulse - target) * step) * decay
        pulse = target + (pulse - target) * decay
    }
}

private fun Modifier.soundWaves(glass: GlassPalette, motion: WaveMotion) = drawWithCache {
    val side = size.minDimension
    val center = Offset(size.width / 2, size.height / 2)
    val warm = if (glass.isDark) Color(0xFFFFBE86) else Color(0xFFBD5227)
    val cool = if (glass.isDark) Color(0xFFACA4FF) else Color(0xFF6950CB)
    val rose = if (glass.isDark) Color(0xFFFF91AA) else Color(0xFFD44664)
    val haze = Brush.radialGradient(
        0f to warm.copy(.45f), .65f to rose.copy(.29f), 1f to cool.copy(0f),
        radius = side * .5f
    )
    val silk = Brush.sweepGradient(
        0f to rose, .22f to cool, .40f to rose, .70f to warm, 1f to rose
    )
    val contour = WaveContour()
    val hairline = Stroke(.8.dp.toPx())
    onDrawBehind {
        val seconds = motion.elapsed / 1_000_000_000f
        val inner = motion.pulse
        val outer = motion.outerPulse
        drawCircle(haze, alpha = .74f + .18f * inner)
        // Две волны разной длины плавно перетекают друг в друга. Удар
        // меняет ширину ленты, не дёргая её по углу и не поворачивая градиент.
        val phase = seconds * .78f + .35f * sin(seconds * .46f)
        val counter = -seconds * 1.08f + .4f * sin(seconds * .33f)
        for (i in 0..20) {
            val t = i / 20f
            val pulse = inner + (outer - inner) * t
            val radius = .34f + t * .076f + (.019f + .016f * t) * pulse
            val path = contour.build(center, side, radius, phase + t * 4.1f, counter - t * 2.2f)
            drawPath(path, silk, alpha = .71f - .43f * t + .10f * pulse, style = hairline)
        }
    }
}

/** Базис по окружности, координаты и сам Path переиспользуются для всех кадров. */
private class WaveContour {
    private val count = 48
    private val x = FloatArray(count)
    private val y = FloatArray(count)
    private val cosA = FloatArray(count)
    private val sinA = FloatArray(count)
    private val sin3 = FloatArray(count)
    private val cos3 = FloatArray(count)
    private val sin5 = FloatArray(count)
    private val cos5 = FloatArray(count)
    private val path = Path()

    init {
        for (i in 0 until count) {
            val a = 2 * PI * i / count
            cosA[i] = cos(a).toFloat()
            sinA[i] = sin(a).toFloat()
            sin3[i] = sin(3 * a).toFloat()
            cos3[i] = cos(3 * a).toFloat()
            sin5[i] = sin(5 * a).toFloat()
            cos5[i] = cos(5 * a).toFloat()
        }
    }

    fun build(center: Offset, side: Float, radius: Float, phase: Float, counter: Float): Path {
        val a = .03f * cos(phase)
        val b = .03f * sin(phase)
        val c = .015f * cos(counter)
        val d = .015f * sin(counter)
        for (i in 0 until count) {
            val r = side * (radius + a * sin3[i] + b * cos3[i] + c * cos5[i] - d * sin5[i])
            x[i] = center.x + r * cosA[i]
            y[i] = center.y + r * sinA[i]
        }
        // Соседние кривые соединяются в середине отрезка с общей касательной.
        path.rewind()
        path.moveTo((x.last() + x[0]) * .5f, (y.last() + y[0]) * .5f)
        for (i in 0 until count) {
            val next = (i + 1) % count
            path.quadraticTo(x[i], y[i], (x[i] + x[next]) * .5f, (y[i] + y[next]) * .5f)
        }
        path.close()
        return path
    }
}
