package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.Track
import com.example.player.PlaybackTick
import com.example.player.playbackBeats
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackBeatsAndroidTest {
    @Test fun followsPlayerClockAcrossSeekAndRestart() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wav = File.createTempFile("pulses_", ".wav", context.cacheDir)
        try {
            val rate = 16_000
            val size = 5 * rate * 2
            val bytes = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
                put("data".toByteArray()).putInt(size)
                repeat(5 * rate) { frame ->
                    val ms = frame * 1000 / rate
                    val amplitude = when (ms) {
                        in 250..330 -> 19000
                        in 4250..4330 -> 19 // После перемотки пик в тысячу раз тише.
                        in 3400..4999 -> 4
                        else -> 0
                    }
                    putShort((amplitude * sin(2 * PI * 75 * frame / rate)).toInt().toShort())
                }
            }
            wav.writeBytes(bytes.array())
            val track = Track(Uri.fromFile(wav).toString(), "Pulse", "", "", 5_000, wav.name)
            val ticks = MutableStateFlow<PlaybackTick?>(PlaybackTick(track, 0, 0))
            var received = 0
            withTimeout(30_000) {
                playbackBeats(context, track, ticks).take(3).collect { window ->
                    val time = requireNotNull(ticks.value).timeNanos
                    assertEquals(0f, window.pulseAt(time + 200_000_000L), .01f)
                    assertTrue(window.pulseAt(time + 285_000_000L) > .65f)
                    assertTrue(window.pulseAt(time + 600_000_000L) < .1f)
                    received++
                    ticks.value = PlaybackTick(track, if (received == 1) 4000 else 0, time + 1_000_000_000L)
                }
            }
            assertEquals(3, received)
        } finally {
            wav.delete()
        }
        Unit
    }
}
