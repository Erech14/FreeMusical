package com.example.player.localai

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin

/** Вход MusiCNN из mono PCM 16 кГц. Результат расположен по кадрам, внутри кадра — по частоте. */
class MusicnnFeatureExtractor {
    /** Первый patch сигнала. Как в Essentia FrameCutter, центр первого окна совпадает с PCM[0]. */
    fun extract(pcm: FloatArray): FloatArray = extract(pcm, firstCenter = 0)

    // Внутри трека перед первым центром есть ещё 256 реальных отсчётов.
    internal fun extract(pcm: FloatArray, firstCenter: Int): FloatArray {
        require(firstCenter in pcm.indices) { "Нет PCM для анализа" }
        val real = DoubleArray(WINDOW)
        val imag = DoubleArray(WINDOW)
        val mel = FloatArray(FRAMES * BANDS)
        var frame = 0
        var center = firstCenter
        while (frame < FRAMES && center - HOP < pcm.size) {
            for (i in 0 until WINDOW) {
                val index = center - HOP + i
                val sample = if (index in pcm.indices) pcm[index] else 0f
                require(sample.isFinite()) { "Некорректный отсчёт PCM" }
                real[reversed[i]] = (sample * hann[i]).toDouble()
            }
            imag.fill(0.0)
            powerSpectrum(real, imag)
            for (band in filters.indices) {
                val filter = filters[band]
                var energy = 0.0
                for (j in filter.weights.indices) {
                    energy += real[filter.start + j] * filter.weights[j]
                }
                mel[frame * BANDS + band] = log10(1.0 + 10000.0 * energy).toFloat()
            }
            frame++
            center += HOP
        }
        // lastPatchMode=repeat для короткого файла: повторяем готовые кадры, без стыков в PCM.
        for (i in frame * BANDS until mel.size) mel[i] = mel[i - frame * BANDS]
        return mel
    }

    // Radix-2 FFT без деления на N. Циклический сдвиг zeroPhase не влияет на |FFT|².
    private fun powerSpectrum(real: DoubleArray, imag: DoubleArray) {
        var half = 1
        while (half < WINDOW) {
            val step = WINDOW / (2 * half)
            for (base in 0 until WINDOW step 2 * half) {
                for (j in 0 until half) {
                    val a = base + j
                    val b = a + half
                    val k = j * step
                    val re = real[b] * cosine[k] - imag[b] * sine[k]
                    val im = real[b] * sine[k] + imag[b] * cosine[k]
                    real[b] = real[a] - re
                    imag[b] = imag[a] - im
                    real[a] += re
                    imag[a] += im
                }
            }
            half *= 2
        }
        for (i in 0..WINDOW / 2) real[i] = real[i] * real[i] + imag[i] * imag[i]
    }

    private class Filter(val start: Int, val weights: FloatArray)

    internal companion object {
        const val RATE = 16000
        const val HOP = 256
        const val FRAMES = 187
        const val PATCH_HOP = 93 * HOP
        private const val BANDS = 96
        private const val WINDOW = HOP * 2

        private val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).toFloat() }
        private val reversed = IntArray(WINDOW) { Integer.reverse(it) ushr (32 - WINDOW.countTrailingZeroBits()) }
        private val cosine = DoubleArray(HOP) { cos(-2 * PI * it / WINDOW) }
        private val sine = DoubleArray(HOP) { sin(-2 * PI * it / WINDOW) }
        private val filters = slaneyFilters()

        // Essentia TensorflowInputMusiCNN → MelBands: Slaney Mel, linear, unit_tri.
        private fun slaneyFilters(): Array<Filter> {
            val logStep = (ln(6.4) / 27).toFloat()
            val increment = (15 + ln(8.0) / logStep).toFloat() / (BANDS + 1)
            var mel = 0f
            val hz = FloatArray(BANDS + 2) {
                val edge = if (mel < 15f) mel / 0.015f else 1000f * exp((mel - 15f) * logStep)
                mel += increment // накопление в float, как в MelBands
                edge
            }
            val binWidth = RATE.toFloat() / WINDOW
            return Array(BANDS) { i ->
                val left = hz[i]
                val peak = hz[i + 1]
                val right = hz[i + 2]
                val start = ceil(left / binWidth).toInt()
                val end = (right / binWidth).toInt().coerceAtMost(WINDOW / 2)
                Filter(start, FloatArray(end - start + 1) { j ->
                    val f = (start + j) * binWidth
                    val height = minOf((f - left) / (peak - left), (right - f) / (right - peak))
                    height * 2f / (right - left)
                })
            }
        }
    }
}
