package com.example

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.Track
import com.example.player.localai.MusicnnEncoder
import com.example.player.localai.MusicnnFeatureExtractor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicnnAndroidTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun bundledModelMatchesReferenceOutput() {
        val pcm = FloatArray(48_000) { index ->
            ((index * 7919L + index * 13L * index) % 65536 - 32768) / 65536f
        }
        MusicnnEncoder(context).use { encoder ->
            val output = encoder.infer(MusicnnFeatureExtractor().extract(pcm))
            assertEquals(200, output.size)
            assertTrue(output.all { it.isFinite() })
            assertArrayEquals(
                floatArrayOf(.25646257f, -.9570307f, -1.9760079f, -1.9760029f, -4.528587f),
                output.copyOf(5),
                .001f
            )
        }
    }

    @Test
    fun localWavDecodesAndProducesUnitEmbedding() = runBlocking {
        val wav = File.createTempFile("musicnn_", ".wav", context.cacheDir)
        try {
            val rate = 44_100
            val size = 5 * rate * 4
            val bytes = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
                put("data".toByteArray()).putInt(size)
                repeat(5 * rate) { frame ->
                    val sample = (16_000 * sin(2 * PI * 440 * frame / rate)).toInt().toShort()
                    putShort(sample).putShort((sample / 2).toShort())
                }
            }
            wav.writeBytes(bytes.array())
            val track = Track(Uri.fromFile(wav).toString(), "Tone", "", "", 5_000, wav.name)
            MusicnnEncoder(context).use { encoder ->
                val output = encoder.encode(track)
                assertEquals(200, output.size)
                assertTrue(output.all { it.isFinite() })
                assertEquals(1.0, output.sumOf { it.toDouble() * it }, 1e-5)
            }
        } finally {
            wav.delete()
        }
        Unit
    }

    @Test
    fun longCompressedFixturesDecodeAcrossSeekPositions() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("compressedFixtures") == "true")
        val deviceTimings = Bundle()
        MusicnnEncoder(context).use { encoder ->
            for (extension in listOf("mp3", "flac")) {
                val file = File(context.cacheDir, "musicnn_fixture.$extension")
                val track = Track(Uri.fromFile(file).toString(), "Fixture", "", "", 45_000, file.name)
                val started = SystemClock.elapsedRealtime()
                val output = encoder.encode(track)
                deviceTimings.putLong("index_${extension}_ms", SystemClock.elapsedRealtime() - started)
                assertEquals(200, output.size)
                assertTrue(output.all { it.isFinite() })
                assertEquals(1.0, output.sumOf { it.toDouble() * it }, 1e-5)
            }
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(2, deviceTimings)
    }
}
