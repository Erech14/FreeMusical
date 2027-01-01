package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
internal fun ArtworkDrops(artwork: Bitmap?, animate: Boolean, dark: Boolean, wide: Boolean, modifier: Modifier) {
    val motion = remember { DropMotion() }
    val running by rememberUpdatedState(animate)
    LaunchedEffect(artwork, dark) {
        val palette = if (artwork == null) {
            ArtworkPalette.Vinyl
        } else {
            withContext(Dispatchers.Default) { artworkPalette(artwork, dark) }
        }
        motion.changePalette(palette, running)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (running) {
        LaunchedEffect(lifecycle, motion) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var previous = 0L
                while (isActive) {
                    withInfiniteAnimationFrameNanos { now ->
                        if (previous != 0L) motion.elapsed += (now - previous).coerceIn(0L, 50_000_000L)
                        previous = now
                    }
                }
            }
        }
    }
    // Время читается только при отрисовке отдельного слоя под обложкой.
    Spacer(modifier.testTag("playback_drops").graphicsLayer().drawWithCache {
        val dst = IntSize(size.width.roundToInt(), size.height.roundToInt())
        val field = DropField(size.width / size.height, wide)
        onDrawBehind {
            val colors = motion.colors ?: return@onDrawBehind
            field.render(motion.elapsed / 1_000_000_000f, colors)
            drawImage(field.image, dstSize = dst, alpha = if (dark) .95f else .66f)
        }
    })
}

private class DropMotion {
    var elapsed by mutableLongStateOf(0L)
    private var target by mutableStateOf<ArtworkPalette?>(null)
    private var from: ArtworkPalette? = null
    private var changedAt = 0L

    val colors: ArtworkPalette?
        get() {
            val end = target ?: return null
            val start = from ?: return end
            val t = (elapsed - changedAt) / 1_500_000_000f
            if (t >= 1f) return end
            val mix = smooth(t)
            // Интерполяция в Oklab сохраняет светлоту при смене противоположных цветов.
            fun blend(a: Int, b: Int) = lerp(ComposeColor(a), ComposeColor(b), mix).toArgb()
            return ArtworkPalette(
                blend(start.dominant, end.dominant),
                blend(start.accent, end.accent),
                blend(start.detail, end.detail)
            )
        }

    fun changePalette(next: ArtworkPalette, animate: Boolean) {
        if (next == target) return
        // Новый трек или уточнённая миниатюра продолжают переход с видимого цвета.
        from = if (animate) colors else null
        changedAt = elapsed
        target = next
    }
}

private fun smooth(t: Float) = t * t * (3f - 2f * t)

/** Мягкое поле на маленькой сетке. Все буферы живут до изменения размера слоя. */
private class DropField(aspect: Float, wide: Boolean) {
    private val width = (72 * aspect.coerceIn(1f, 1.6f)).roundToInt()
    private val height = (72 * (1 / aspect).coerceIn(1f, 1.6f)).roundToInt()
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val image = bitmap.asImageBitmap()
    private val pixels = IntArray(width * height)
    private val x = FloatArray(width) { (it + .5f - width / 2f) / 72 }
    private val y = FloatArray(height) { (it + .5f - height / 2f) / 72 }
    private val bend = FloatArray(width)
    // В портретном режиме цвет доходит до краёв экрана. В горизонтальном
    // мягко гасим его по скруглённому контуру, не заходя под управление.
    private val fade = FloatArray(pixels.size) { i ->
        val row = i / width
        val distance = if (wide) {
            val u = 2f * (i % width) / (width - 1) - 1f
            val v = 2f * row / (height - 1) - 1f
            (1f - u * u * u * u - v * v * v * v) / .8f
        } else {
            minOf(row, height - 1 - row) / 13f
        }
        255f * smooth(distance.coerceIn(0f, 1f))
    }
    private val top = Drop(.52f, .39f)
    private val left = Drop(.35f, .49f)
    private val right = Drop(.40f, .44f)
    private val bottom = Drop(.51f, .40f)
    private val near = Drop(.29f, .32f)
    private val far = Drop(.31f, .25f)

    fun render(seconds: Float, palette: ArtworkPalette) {
        val t = seconds * .86f
        top.move(.31f * sin(.24f * t - .7f), -.35f + .065f * cos(.45f * t), .10f * sin(.41f * t))
        left.move(-.34f + .055f * sin(.41f * t), .31f * cos(.28f * t + .9f), .13f * cos(.34f * t))
        right.move(.35f + .05f * cos(.37f * t), .32f * sin(.31f * t - .8f), -.12f * sin(.38f * t))
        bottom.move(.32f * cos(.23f * t + 1f), .36f + .055f * sin(.39f * t), -.14f * cos(.44f * t))
        near.move(.42f * cos(.32f * t + .5f), .41f * sin(.32f * t + .5f), .16f * sin(.56f * t))
        far.move(.39f * sin(.26f * t - 2f), .43f * cos(.26f * t - 2f), .17f * cos(.53f * t))

        // Общее течение изгибает контуры, а сумма плотностей соединяет капли.
        for (i in x.indices) {
            bend[i] = .055f * sin(6f * x[i] + .43f * t) + .031f * cos(12f * x[i] - .31f * t)
        }
        var k = 0
        for (j in y.indices) {
            val drift = .057f * cos(7f * y[j] - .38f * t) + .03f * sin(13f * y[j] + .25f * t)
            for (i in x.indices) {
                val u = x[i] + drift
                val v = y[j] + bend[i]
                val a = top.density(u, v) + bottom.density(u, v)
                val b = right.density(u, v) + far.density(u, v)
                val c = left.density(u, v) + near.density(u, v)
                val d = a + b + c
                val opacity = 1f - 1f / (1f + d * (.93f + 3.8f * d))
                val alpha = (fade[k] * opacity).roundToInt()
                pixels[k++] = if (alpha == 0) 0 else mix(palette, alpha, a, b, c)
            }
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    private fun mix(p: ArtworkPalette, alpha: Int, a: Float, b: Float, c: Float): Int {
        val scale = 1f / (a + b + c)
        return Color.argb(
            alpha,
            ((Color.red(p.dominant) * a + Color.red(p.accent) * b + Color.red(p.detail) * c) * scale).roundToInt(),
            ((Color.green(p.dominant) * a + Color.green(p.accent) * b + Color.green(p.detail) * c) * scale).roundToInt(),
            ((Color.blue(p.dominant) * a + Color.blue(p.accent) * b + Color.blue(p.detail) * c) * scale).roundToInt()
        )
    }

    private class Drop(private val rx: Float, private val ry: Float) {
        private var x = 0f
        private var y = 0f
        private var scaleX = 0f
        private var scaleY = 0f

        fun move(cx: Float, cy: Float, stretch: Float) {
            x = cx
            y = cy
            // Вытягиваем каплю с сохранением площади.
            scaleX = 1f / (rx * (1f + stretch))
            scaleY = (1f + stretch) / ry
        }

        fun density(u: Float, v: Float): Float {
            val dx = (u - x) * scaleX
            val dy = (v - y) * scaleY
            val s = (1f - dx * dx - dy * dy).coerceAtLeast(0f)
            return s * s * (.8f * s + .2f)
        }
    }
}
