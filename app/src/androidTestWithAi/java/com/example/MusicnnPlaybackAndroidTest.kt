package com.example

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.MusicDatabase
import com.example.data.Track
import com.example.player.MusicPlayerEngine
import com.example.player.RecommenderManager
import com.example.player.localai.EmbeddingIndex
import com.example.player.localai.IndexJobs
import com.example.player.localai.MusicnnEncoder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import music.ai.v4.RLRecommender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicnnPlaybackAndroidTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val engine = MusicPlayerEngine

    @Test
    fun backgroundWorkerIndexesWavWithoutLaunchingActivity() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableInstall") == "true")
        val track = tone("Background", 550)
        val database = MusicDatabase.getDatabase(context)
        try {
            database.trackDao().insertTracks(listOf(track))
            RecommenderManager.setAiModeEnabled(true)
            IndexJobs.schedule(context, requiresPower = false, replace = true) { true }
            val rows = withTimeout(60_000) {
                database.embeddingDao().observeLibrary().first { cached ->
                    cached.any { it.readFor(track, MusicnnEncoder.VERSION) != null }
                }
            }
            assertTrue(rows.any { it.readFor(track, MusicnnEncoder.VERSION) != null })
        } finally {
            RecommenderManager.setAiModeEnabled(false)
            IndexJobs.cancel(context)
            database.trackDao().deleteByUri(track.uriString)
            database.embeddingDao().deleteByUri(track.uriString)
            File(requireNotNull(Uri.parse(track.uriString).path)).delete()
        }
    }

    @Test
    fun localIndexFeedsRealPlaybackAndFeedback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableInstall") == "true")
        val first = tone("First", 330)
        val recommended = tone("Recommended", 440)
        val database = MusicDatabase.getDatabase(context)
        val checkpoint = File(context.noBackupFilesDir, "local_music_rl_v4.bin")
        val startingUpdates = updateCount(checkpoint)
        try {
            runBlocking { database.trackDao().insertTracks(listOf(recommended)) }
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                try {
                    activity.onActivity { RecommenderManager.setAiModeEnabled(true) }
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    val indexingStart = SystemClock.elapsedRealtime()
                    EmbeddingIndex.update(context, listOf(recommended), enabled = true)
                    waitUntil("WAV index") { EmbeddingIndex.progress.value.ready == 1 }
                    val indexingMs = SystemClock.elapsedRealtime() - indexingStart
                    runBlocking {
                        assertTrue(database.embeddingDao().load(listOf(recommended.uriString))
                            .single().readFor(recommended, MusicnnEncoder.VERSION) != null)
                    }

                    activity.onActivity {
                        engine.setPlaylist(listOf(first, recommended))
                        engine.startAiPlayback(context)
                    }
                    waitUntil("AI starts the indexed track") {
                        engine.currentTrack.value == recommended && engine.isPlaying.value
                    }
                    assertFalse(RecommenderManager.fallbackActive.value)
                    waitUntil("Audio advances") { engine.currentPosition.value > 400 }
                    activity.onActivity { engine.pause() }
                    val pausedPosition = engine.currentPosition.value
                    SystemClock.sleep(650)
                    assertFalse(engine.isPlaying.value)
                    assertEquals(pausedPosition, engine.currentPosition.value)
                    assertEquals(startingUpdates, updateCount(checkpoint))

                    val skipStartedAt = SystemClock.elapsedRealtime()
                    activity.onActivity { engine.playNext(context) }
                    waitUntil("Explicit Next trains and restarts playback") {
                        updateCount(checkpoint) == startingUpdates + 1 &&
                            engine.isPlaying.value && engine.currentPosition.value < 400
                    }
                    val skipMs = SystemClock.elapsedRealtime() - skipStartedAt
                    waitUntil("Natural completion trains and continues playback") {
                        updateCount(checkpoint) == startingUpdates + 2 &&
                            engine.isPlaying.value && engine.currentPosition.value < 400
                    }
                    assertEquals(recommended, engine.currentTrack.value)
                    assertNull(engine.hasMediaError.value)
                    InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                        putString("index_wav_ms", indexingMs.toString())
                        putString("skip_to_play_ms", skipMs.toString())
                    })
                } finally {
                    activity.onActivity {
                        engine.release()
                        engine.stopAiPlayback()
                        RecommenderManager.setAiModeEnabled(false)
                    }
                }
            }
        } finally {
            EmbeddingIndex.update(context, emptyList(), enabled = false)
            runBlocking {
                database.trackDao().deleteByUri(first.uriString)
                database.trackDao().deleteByUri(recommended.uriString)
                database.embeddingDao().deleteByUri(recommended.uriString)
            }
            listOf(first, recommended).forEach { track ->
                File(requireNotNull(Uri.parse(track.uriString).path)).delete()
            }
        }
    }

    private fun updateCount(checkpoint: File): Long =
        runCatching { RLRecommender.restore(checkpoint.readBytes()).updateCount() }.getOrDefault(0)

    private fun waitUntil(label: String, condition: () -> Boolean) = runBlocking {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!condition() && SystemClock.elapsedRealtime() < deadline) delay(10)
        assertTrue("$label; player error: ${engine.hasMediaError.value}", condition())
    }

    private fun tone(title: String, frequency: Int): Track {
        val file = File.createTempFile("musicnn_", ".wav", context.cacheDir)
        val rate = 44_100
        val seconds = 5
        val size = seconds * rate * 2
        val bytes = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(size)
            repeat(seconds * rate) { frame ->
                putShort((12_000 * sin(2 * PI * frequency * frame / rate)).toInt().toShort())
            }
        }
        file.writeBytes(bytes.array())
        return Track(Uri.fromFile(file).toString(), title, "", "", seconds * 1000L, file.name, fileSize = file.length())
    }
}
