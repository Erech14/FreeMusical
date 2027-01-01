package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.ColorUtils

internal data class ArtworkPalette(val dominant: Int, val accent: Int, val detail: Int) {
    companion object {
        val Vinyl = ArtworkPalette(0xff64e0d6.toInt(), 0xff9284f1.toInt(), 0xff458eee.toInt())
    }
}

private const val SAMPLE = 40
private const val HUES = 24
private const val BIN = 360f / HUES

/** Берём только видимый квадрат ContentScale.Crop, не меняя исходный Bitmap из кэша. */
internal fun artworkPalette(artwork: Bitmap, dark: Boolean): ArtworkPalette {
    if (artwork.isRecycled) return ArtworkPalette.Vinyl
    val side = minOf(artwork.width, artwork.height)
    val x = (artwork.width - side) / 2
    val y = (artwork.height - side) / 2
    val sample = Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888)
    Canvas(sample).drawBitmap(
        artwork, Rect(x, y, x + side, y + side), Rect(0, 0, SAMPLE, SAMPLE),
        Paint(Paint.FILTER_BITMAP_FLAG)
    )
    val pixels = IntArray(SAMPLE * SAMPLE)
    sample.getPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
    return paletteFromPixels(pixels, dark)
}

/** Группируем по тону, чтобы яркая деталь на белом или чёрном фоне не исчезла при усреднении. */
internal fun paletteFromPixels(pixels: IntArray, dark: Boolean): ArtworkPalette {
    val weight = FloatArray(HUES)
    val hue = FloatArray(HUES)
    val saturation = FloatArray(HUES)
    val lightness = FloatArray(HUES)
    val hsl = FloatArray(3)
    var area = 0f
    var brightness = 0f
    for (pixel in pixels) {
        val alpha = Color.alpha(pixel) / 255f
        if (alpha < .2f) continue
        ColorUtils.colorToHSL(pixel, hsl)
        area += alpha
        brightness += hsl[2] * alpha
        val chroma = (1f - kotlin.math.abs(2f * hsl[2] - 1f)) * hsl[1]
        if (chroma < .045f) continue
        val w = alpha * chroma
        val i = (hsl[0] / BIN + .5f).toInt() % HUES
        weight[i] += w
        hue[i] += w * (if (hsl[0] >= 360f - BIN / 2) hsl[0] - 360f else hsl[0])
        saturation[i] += w * hsl[1]
        lightness[i] += w * hsl[2]
    }
    if (area == 0f) return ArtworkPalette.Vinyl
    if (weight.sum() < area * .003f) {
        // Для чёрно-белых обложек сохраняем переход от графита к серебру.
        val l = (if (dark) .42f else .28f) + .22f * brightness / area
        return ArtworkPalette(tint(212f, .12f, l), tint(220f, .06f, l + .22f), tint(205f, .17f, l - .12f))
    }

    // Не тратим все три цвета на соседние оттенки одного и того же тона.
    val first = weight.indices.maxBy { weight[it] }
    fun distinctFrom(a: Int, b: Int): Int? = weight.indices
        .filter { weight[it] >= weight[first] * .09f && distance(it, a) >= 3 && distance(it, b) >= 3 }
        .maxByOrNull { weight[it] }
    val second = distinctFrom(first, first)
    val third = second?.let { distinctFrom(first, it) }

    // Одноцветную обложку дополняем близкими оттенками. Поднимаем тени,
    // ограничиваем яркость неона и сохраняем различимость пастельных цветов.
    fun color(index: Int?, shift: Float, lift: Float): Int {
        val i = index ?: first
        val h = hue[i] / weight[i] + if (index == null) shift else 0f
        val s = (saturation[i] / weight[i]).coerceIn(.28f, .88f)
        val l = (if (dark) .56f else .46f) + (lightness[i] / weight[i] - .5f) * .32f
        return tint(h, s, (l + lift).coerceIn(.35f, .78f))
    }
    return ArtworkPalette(color(first, 0f, 0f), color(second, 16f, .09f), color(third, -14f, -.05f))
}

private fun distance(a: Int, b: Int): Int {
    val d = kotlin.math.abs(a - b)
    return minOf(d, HUES - d)
}

private fun tint(h: Float, s: Float, l: Float): Int =
    ColorUtils.HSLToColor(floatArrayOf((h + 360f) % 360f, s, l))
