package com.example.player.localai

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDecoderTest {
    @Test
    fun samplesWholeTrackOnTheReferenceGrid() {
        val starts = patchStarts(180_000_000L)
        val hop = 93L * 256
        assertEquals(12, starts.size)
        assertEquals(0L, starts.first())
        assertEquals(118 * hop, starts.last())
        assertTrue(starts.all { it % hop == 0L })
        assertTrue(starts.asList().zipWithNext().all { (a, b) -> b - a in 10 * hop..11 * hop })
        assertArrayEquals(longArrayOf(0), patchStarts(1))
        assertArrayEquals(longArrayOf(0, hop, 2 * hop), patchStarts(6_000_000))
        assertArrayEquals(longArrayOf(0), patchStarts(278 * 16_000L))
        assertArrayEquals(longArrayOf(0, hop), patchStarts(278 * 16_000L + 1))
    }

    @Test
    fun convertsAllPcmEncodingsAndRespectsBufferBounds() {
        fun check(encoding: Int, vararg bytes: Int) {
            val buffer = ByteBuffer.allocate(bytes.size + 2)
            buffer.put(42)
            for (byte in bytes) buffer.put(byte.toByte())
            buffer.limit(buffer.position())
            buffer.position(1)
            val pcm = PcmWindow()
            pcm.append(buffer, 1, encoding)
            assertEquals(3, pcm.size)
            assertArrayEquals(floatArrayOf(-1f, 0f, 0.5f), pcm.samples.copyOf(pcm.size), 0f)
        }
        check(AudioFormat.ENCODING_PCM_8BIT, 0, 128, 192)
        check(AudioFormat.ENCODING_PCM_16BIT, 0, 128, 0, 0, 0, 64)
        check(AudioFormat.ENCODING_PCM_24BIT_PACKED, 0, 0, 128, 0, 0, 0, 0, 0, 64)
        check(AudioFormat.ENCODING_PCM_32BIT, 0, 0, 0, 128, 0, 0, 0, 0, 0, 0, 0, 64)
        check(AudioFormat.ENCODING_PCM_FLOAT, 0, 0, 128, 191, 0, 0, 0, 0, 0, 0, 0, 63)
    }

    @Test
    fun downmixesChannelsAndRetainsOnlyNeededSamples() {
        val pcm = PcmWindow()
        pcm.append(floats(1f, -1f, 0.75f, 1f, 0f, -1f), 3, AudioFormat.ENCODING_PCM_FLOAT)
        assertEquals(0.25f, pcm.samples[0], 0f)
        pcm.discardBefore(1)
        pcm.append(floats(-1f, 0.5f), 2, AudioFormat.ENCODING_PCM_FLOAT)
        assertEquals(3L, pcm.end)
        assertArrayEquals(floatArrayOf(0f, -0.25f), SincResampler(16000).convert(pcm, 1, 100), 0f)
        pcm.reset(1000)
        pcm.append(floats(0.75f), 1, AudioFormat.ENCODING_PCM_FLOAT)
        assertArrayEquals(floatArrayOf(0.75f), SincResampler(16000).convert(pcm, 1000, 2), 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPartialPcmFrames() {
        PcmWindow().append(ByteBuffer.allocate(6), 2, AudioFormat.ENCODING_PCM_16BIT)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonFinitePcm() {
        PcmWindow().append(floats(Float.NaN), 1, AudioFormat.ENCODING_PCM_FLOAT)
    }

    @Test
    fun suppressesAliasesAndPreservesPassband() {
        val resampler = SincResampler(48000)
        fun rms(hz: Int): Double {
            val out = resampler.convert(tone(48000, hz), 0, 16000)
            val middle = out.copyOfRange(64, out.size - 64)
            return sqrt(middle.sumOf { it.toDouble() * it } / middle.size)
        }
        assertEquals(sqrt(0.5), rms(1000), 0.001)
        assertTrue(rms(9000) < 0.001)
        assertTrue(rms(12000) < 0.001)
    }

    @Test
    fun absoluteResamplingPhaseIsIndependentOfSeekAndBlockBoundaries() {
        for (rate in listOf(8000, 44100, 48000)) {
            val pcm = tone(rate, 440)
            val resampler = SincResampler(rate)
            val all = resampler.convert(pcm, 0, 20000)
            assertEquals(16000, all.size)
            val first = 17 * 256
            val left = first * rate / 16000 - resampler.radius
            pcm.discardBefore(left.toLong())
            val part = resampler.convert(pcm, first.toLong(), 512)
            assertArrayEquals(all.copyOfRange(first, first + part.size), part, 0f)
            for (i in part.indices) {
                val expected = sin(2 * PI * 440 * (first + i) / 16000).toFloat()
                assertEquals(expected, part[i], 0.001f)
            }
        }
    }

    @Test
    fun lastPatchKeepsOnlyRealAudioAtEndOfStream() {
        val rate = 44100
        val resampler = SincResampler(rate)
        val window = PcmWindow()
        val center = patchStarts(4_464_000L).last()
        val first = center - 256
        val left = first * rate / 16000 - resampler.radius
        val end = 4464L * rate / 1000
        window.reset(left)
        val block = FloatArray((end - left).toInt()) { 0.25f }
        window.append(floats(*block), 1, AudioFormat.ENCODING_PCM_FLOAT)
        val pcm = resampler.convert(window, first, 188 * 256)
        assertEquals(187 * 256, pcm.size)
        assertEquals(0.25f, pcm.first(), 1e-5f)
        val mel = MusicnnFeatureExtractor().extract(pcm, firstCenter = 256)
        // У последнего окна вторая половина отсутствует, как у короткого сигнала в FrameCutter.
        assertEquals(5.3309016f, mel[186 * 96], 0.01f)
    }

    private fun tone(rate: Int, hz: Int) = PcmWindow().apply {
        val samples = FloatArray(rate) { sin(2 * PI * hz * it / rate).toFloat() }
        append(floats(*samples), 1, AudioFormat.ENCODING_PCM_FLOAT)
    }

    private fun floats(vararg samples: Float): ByteBuffer {
        val bytes = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(samples)
        return bytes
    }
}
