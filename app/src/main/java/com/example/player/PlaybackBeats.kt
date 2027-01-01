package com.example.player

import android.content.Context
import com.example.data.Track
import com.example.player.localai.withPcmReader
import com.example.ui.Logger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive

/** Позиция и время её замера в тех же монотонных часах, что и кадры Compose. */
internal data class PlaybackTick(val track: Track, val positionMs: Long, val timeNanos: Long)

private const val STEP_MS = 10L
private const val MS_TO_NS = 1_000_000L
private const val RISE_STEPS = 4
private const val FALL_STEPS = 26
private const val HIT_SPACING = 9

/** Холодный поток. Уход с экрана отменяет чтение и освобождает кодек. */
internal fun playbackBeats(context: Context, track: Track, ticks: StateFlow<PlaybackTick?>) = flow {
    val positions = ticks.filterNotNull().filter { it.track == track && it.positionMs >= 0 }
    // При повторе того же трека Android может пропустить первые PCM-пакеты MP3
    // после seekTo(0). Открываем декодер заново и берём текущую позицию из StateFlow.
    while (currentCoroutineContext().isActive) {
        withPcmReader(context, track) { reader, _ ->
            var lastPosition = -1L
            positions.takeWhile { it.positionMs >= lastPosition }.collect { tick ->
                lastPosition = tick.positionMs
                // История прогревает фильтры, запас вперёд перекрывает два тика плеера.
                val startMs = (tick.positionMs - 650).coerceAtLeast(0L) / STEP_MS * STEP_MS
                val left = startMs * reader.rate / 1000
                reader.readRange(left, (tick.positionMs + 1100) * reader.rate / 1000)
                val pcm = reader.window
                val firstNanos = tick.timeNanos - (tick.positionMs - startMs) * MS_TO_NS
                emit(analyzeBeats(pcm.samples, pcm.size, reader.rate, firstNanos))
            }
        }
    }
}.flowOn(Dispatchers.IO).catch { error ->
    if (error !is Exception) throw error
    // Плеер может воспроизвести файл даже при нехватке второго декодера.
    Logger.warn("Волны без анализа ритма: ${error.javaClass.simpleName}", "Player")
}

internal class BeatWindow(private val firstNanos: Long, private val levels: FloatArray) {
    fun pulseAt(frameNanos: Long): Float {
        val offset = frameNanos - firstNanos
        if (offset < 0) return 0f
        val step = offset.toFloat() / (STEP_MS * MS_TO_NS)
        val index = step.toInt()
        if (index >= levels.lastIndex) return 0f
        return levels[index] + (levels[index + 1] - levels[index]) * (step - index)
    }
}

/** Атаки баса и перкуссии относительно недавней громкости. Без предположений о BPM. */
internal fun analyzeBeats(pcm: FloatArray, size: Int, rate: Int, firstNanos: Long): BeatWindow {
    val levels = FloatArray((size * 1000L / (rate * STEP_MS)).toInt() + 1)
    val cutoff = (1 - exp(-2 * PI * 160 / rate)).toFloat()
    var bass = 0f
    val low = OnsetDetector()
    val high = OnsetDetector()
    var onset = 0
    var strength = 0f
    var from = 0
    for (step in 1..levels.lastIndex) {
        val end = (step * STEP_MS * rate / 1000).toInt()
        var lowEnergy = 0f
        var highEnergy = 0f
        for (i in from until end) {
            bass += cutoff * (pcm[i] - bass)
            val treble = pcm[i] - bass
            lowEnergy += bass * bass
            highEnergy += treble * treble
        }
        val count = end - from
        from = end
        val bassRms = low.rms(lowEnergy / count)
        val trebleRms = high.rms(highEnergy / count)
        val kick = low.attack(bassRms, trebleRms)
        val percussion = high.attack(trebleRms, bassRms)
        val hit = maxOf(kick, .68f * percussion)
        // Слабый звук перед ударом не должен заглушить сам удар.
        val bin = step - 1
        if (strength > 0f && bin - onset >= HIT_SPACING) {
            addPulse(levels, onset, strength)
            strength = 0f
        }
        if (hit > strength) {
            if (strength == 0f || bin - onset >= RISE_STEPS) onset = bin
            strength = hit
        }
    }
    if (strength > 0f) addPulse(levels, onset, strength)
    return BeatWindow(firstNanos, levels)
}

/** Плавный подъём и более длинный спад. В местах наложения нет резкого излома. */
private fun addPulse(levels: FloatArray, start: Int, strength: Float) {
    val length = RISE_STEPS + FALL_STEPS
    for (i in 1..minOf(length, levels.lastIndex - start)) {
        val t = if (i <= RISE_STEPS) i.toFloat() / RISE_STEPS else (length - i).toFloat() / FALL_STEPS
        val eased = t * t * (3f - 2f * t)
        levels[start + i] += (1f - levels[start + i]) * strength * eased
    }
}

private class OnsetDetector {
    private var previousEnergy = -1f
    private var recent = 0f

    fun rms(energy: Float): Float {
        // Начало окна может прийтись на середину ровной ноты.
        if (previousEnergy < 0f) {
            previousEnergy = energy
            recent = sqrt(energy)
        }
        val rms = sqrt((energy + previousEnergy) * .5f)
        previousEnergy = energy
        return rms
    }

    fun attack(rms: Float, otherBand: Float): Float {
        // Контраст относительно локального фона сохраняется и на тихом участке.
        // Учитываем соседнюю полосу, чтобы шипение не выглядело как басовый удар.
        val rise = rms - recent * 1.12f
        val contrast = rise / (rms + recent + .7f * otherBand + 1f / 32768f)
        // После резкого спада быстрее привыкаем к новому тихому фону.
        val blend = if (rms < .4f * recent) .5f else .21f
        recent += blend * (rms - recent)
        // Подавляем небольшие колебания фона и подчёркиваем слабые пики.
        return sqrt(((contrast - .05f) / .35f).coerceIn(0f, 1f))
    }
}
