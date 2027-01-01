package com.example.player.localai

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.example.data.Track
import com.example.player.localai.MusicnnFeatureExtractor.Companion.FRAMES
import com.example.player.localai.MusicnnFeatureExtractor.Companion.HOP
import com.example.player.localai.MusicnnFeatureExtractor.Companion.PATCH_HOP
import com.example.player.localai.MusicnnFeatureExtractor.Companion.RATE
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Декодирует локальный URI без воспроизведения. Ошибка или отмена прерывает весь трек. */
class AudioDecoder(context: Context) {
    private val context = context.applicationContext
    private val features = MusicnnFeatureExtractor()

    suspend fun forEachPatch(track: Track, consume: (FloatArray) -> Unit): Unit = withContext(Dispatchers.IO) {
        withPcmReader(context, track, measureDuration = true) { reader, durationUs ->
            val resampler = SincResampler(reader.rate)
            for (center in patchStarts(durationUs)) {
                ensureActive()
                val first = maxOf(0L, center - HOP)
                val until = center + FRAMES * HOP
                val left = maxOf(0L, first * reader.rate / RATE - resampler.radius)
                val right = (until * reader.rate + RATE - 1) / RATE + resampler.radius
                reader.readRange(left, right)
                val pcm = resampler.convert(reader.window, first, (until - first).toInt())
                ensureActive()
                val patch = features.extract(pcm, (center - first).toInt())
                ensureActive()
                consume(patch)
            }
        }
    }
}

/** Вызывать на IO. Для визуализации не обходим файл целиком даже без метаданных. */
internal suspend fun withPcmReader(
    context: Context,
    track: Track,
    measureDuration: Boolean = false,
    read: suspend (PcmReader, Long) -> Unit
) {
    val uri = Uri.parse(track.uriString)
    require(uri.scheme == "content" || uri.scheme == "file") { "Нужен локальный URI аудио" }
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val index = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("В файле нет аудиодорожки")
        extractor.selectTrack(index)
        val format = extractor.getTrackFormat(index)
        val durationUs = format.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }
            ?.getLong(MediaFormat.KEY_DURATION)?.takeIf { it > 0 }
            ?: track.duration.takeIf { it > 0 }?.times(1000)
            ?: if (measureDuration) extractor.measureDurationUs() else 0L

        val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val reader = PcmReader(extractor, codec)
            check(reader.readBlock()) { "Декодер не вернул PCM" }
            read(reader, durationUs)
        } finally {
            codec.release()
        }
    } finally {
        extractor.release()
    }
}

// Редкий случай без длительности и в контейнере, и в Room. Читаем только метки времени.
private suspend fun MediaExtractor.measureDurationUs(): Long {
    val first = sampleTime
    var last = first
    while (advance()) {
        currentCoroutineContext().ensureActive()
        last = sampleTime
    }
    seekTo(first.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    return (last - first).coerceAtLeast(1L)
}

/** Равномерная выборка полных patch на сетке Essentia, включая первый и последний. */
internal fun patchStarts(durationUs: Long): LongArray {
    // Центры окон: 0, 16 мс, ... до первого центра на границе или за концом сигнала.
    val hopUs = HOP * 1_000_000L / RATE
    val lastFrame = (durationUs - 1).coerceAtLeast(0L) / hopUs + 1
    val lastPatch = (lastFrame - (FRAMES - 1)).coerceAtLeast(0L) / (PATCH_HOP / HOP)
    val count = minOf(12L, lastPatch + 1).toInt()
    if (count == 1) return longArrayOf(0)
    return LongArray(count) { i ->
        ((i * lastPatch + (count - 1) / 2) / (count - 1)) * PATCH_HOP
    }
}

internal class PcmReader(private val source: MediaExtractor, private val codec: MediaCodec) {
    val window = PcmWindow()
    var rate = 0
        private set
    private val info = MediaCodec.BufferInfo()
    private var format: MediaFormat? = null
    private var inputEnded = false
    private var outputEnded = false
    private var originUs = 0L
    private var afterSeek = false

    suspend fun readRange(left: Long, right: Long) {
        // Близкие и пересекающиеся фрагменты читаем подряд. Перед дальним даём кодеку
        // 250 мс на разогрев и отсчитываем позицию от реальной PTS после seek.
        if (left - window.end > rate / 2) {
            val timeUs = originUs + left * 1_000_000L / rate - 250_000L
            source.seekTo(timeUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec.flush()
            inputEnded = false
            outputEnded = false
            afterSeek = true
            check(readBlock()) { "Нет PCM после перемотки" }
        }
        check(window.start <= left) { "Декодер пропустил начало фрагмента" }
        window.discardBefore(left)
        while (window.end < right && readBlock()) window.discardBefore(left)
    }

    suspend fun readBlock(): Boolean {
        var idleSince = System.nanoTime()
        while (!outputEnded) {
            currentCoroutineContext().ensureActive()
            val queued = !inputEnded && feedInput()
            if (queued) idleSince = System.nanoTime()
            val index = codec.dequeueOutputBuffer(info, if (queued) 0L else 5_000L)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
            if (index >= 0) {
                try {
                    outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        appendOutput(index)
                        return true
                    }
                } finally {
                    codec.releaseOutputBuffer(index, false)
                }
            }
            check(System.nanoTime() - idleSince < 5_000_000_000L) { "Тайм-аут декодера" }
        }
        return false
    }

    private fun appendOutput(index: Int) {
        val output = format ?: codec.getOutputFormat(index).also { format = it }
        val sampleRate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (rate == 0) {
            require(sampleRate in 1..384000) { "Недопустимая частота PCM" }
            rate = sampleRate
            originUs = info.presentationTimeUs
        }
        check(rate == sampleRate) { "Смена частоты PCM внутри трека" }
        if (afterSeek) {
            val pts = info.presentationTimeUs - originUs
            window.reset((pts * rate / 1_000_000.0).roundToLong())
            afterSeek = false
        }
        val buffer = checkNotNull(codec.getOutputBuffer(index))
        buffer.limit(info.offset + info.size)
        buffer.position(info.offset)
        val encoding = if (output.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            output.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else AudioFormat.ENCODING_PCM_16BIT
        window.append(buffer, output.getInteger(MediaFormat.KEY_CHANNEL_COUNT), encoding)
    }

    private fun feedInput(): Boolean {
        val index = codec.dequeueInputBuffer(0)
        if (index < 0) return false
        val buffer = checkNotNull(codec.getInputBuffer(index))
        val size = source.readSampleData(buffer, 0)
        if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputEnded = true
        } else {
            codec.queueInputBuffer(index, 0, size, source.sampleTime, 0)
            source.advance()
        }
        return true
    }
}

/** Скользящий буфер в исходной частоте, с абсолютной позицией первого отсчёта. */
internal class PcmWindow {
    var samples = FloatArray(0)
        private set
    var start = 0L
        private set
    var size = 0
        private set
    val end get() = start + size

    fun reset(position: Long) {
        start = position
        size = 0
    }

    fun discardBefore(position: Long) {
        val drop = (position - start).coerceIn(0L, size.toLong()).toInt()
        if (drop == 0) return
        samples.copyInto(samples, 0, drop, size)
        start += drop
        size -= drop
    }

    fun append(buffer: ByteBuffer, channels: Int, encoding: Int) {
        val bytes = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> error("Неизвестный формат PCM: $encoding")
        }
        require(channels in 1..32 && buffer.remaining() % (bytes * channels) == 0) {
            "Некорректный блок PCM"
        }
        val total = size + buffer.remaining() / (bytes * channels)
        if (total > samples.size) samples = samples.copyOf(maxOf(total, samples.size * 2))
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        while (size < total) {
            var sum = 0f
            repeat(channels) {
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> ((buffer.get().toInt() and 255) - 128) / 128f
                    AudioFormat.ENCODING_PCM_16BIT -> buffer.short / 32768f
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                        val low = buffer.short.toInt() and 65535
                        ((buffer.get().toInt() shl 16) or low) / 8388608f
                    }
                    AudioFormat.ENCODING_PCM_32BIT -> buffer.int / 2147483648f
                    else -> buffer.float
                }
            }
            require(sum.isFinite()) { "Некорректный PCM float" }
            samples[size++] = (sum / channels).coerceIn(-1f, 1f)
        }
    }
}

/** Полифазный sinc с окном Блэкмана. При понижении частоты расширяем фильтр в исходных отсчётах. */
internal class SincResampler(private val rate: Int) {
    private val ratio = minOf(1.0, RATE.toDouble() / rate)
    val radius = if (rate == RATE) 0 else ceil(32 / ratio).toInt()
    private val phases = arrayOfNulls<FloatArray>(513)

    private fun kernel(phase: Int): FloatArray {
        val cutoff = 0.92 * ratio
        val weights = FloatArray(2 * radius) { i ->
            val x = i - radius + 1 - phase / 512.0
            val angle = PI * x / radius
            val window = 0.42 + 0.5 * cos(angle) + 0.08 * cos(2 * angle)
            val sinc = if (x == 0.0) cutoff else sin(PI * cutoff * x) / (PI * x)
            (window * sinc).toFloat()
        }
        val sum = weights.sum()
        for (i in weights.indices) weights[i] /= sum
        return weights
    }

    fun convert(input: PcmWindow, first: Long, count: Int): FloatArray {
        val available = (input.end * RATE + rate - 1) / rate - first
        require(available > 0 && first * rate / RATE >= input.start) { "Нет PCM для фрагмента" }
        val length = minOf(count.toLong(), available).toInt()
        val samples = input.samples
        if (rate == RATE) {
            val offset = (first - input.start).toInt()
            return samples.copyOfRange(offset, offset + length)
        }
        // Фаза привязана к началу трека, даже когда 16 мс — дробное число исходных отсчётов.
        var position = first * rate - input.start * RATE
        return FloatArray(length) {
            val base = (position / RATE).toInt() - radius + 1
            val phase = ((position % RATE * 512 + RATE / 2) / RATE).toInt()
            val weights = phases[phase] ?: kernel(phase).also { phases[phase] = it }
            var sum = 0f
            for (i in maxOf(0, -base) until minOf(weights.size, input.size - base)) {
                sum += samples[base + i] * weights[i]
            }
            position += rate
            sum
        }
    }
}
