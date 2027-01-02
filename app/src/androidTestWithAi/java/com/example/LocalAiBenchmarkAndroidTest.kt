package com.example

import android.os.Bundle
import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.random.Random
import music.ai.v4.RLRecommender as RL
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalAiBenchmarkAndroidTest {
    @Test
    fun ranksTenThousandTracksAndLearnsFromTransitions() {
        val memoryBefore = pss()
        val random = Random(42)
        val version = "benchmark"
        val model = RL(200, version, 42)
        val tracks = List(10_000) { index ->
            RL.Track("track-$index", version, FloatArray(200) { random.nextFloat() - .5f },
                180_000, mapOf("artist" to "Artist ${index % 500}"))
        }
        val catalog = RL.Catalog(tracks)
        val history = tracks.take(5).map { RL.Played(it, it.durationMs, RL.Outcome.COMPLETED) }
        val played = RL.Played(tracks[6], 36_000, RL.Outcome.SKIPPED)
        val time = RL.TimeFeatures.of(1, 21, 0, 0)
        val original = model.capturePlaybackState(RL.Context(history, tracks[5], time))
        val previous = RL.Played(tracks[5], tracks[5].durationMs, RL.Outcome.COMPLETED)
        val next = model.capturePlaybackState(RL.Context(history.drop(1) + previous, played.track, time))
        val choiceNanos = LongArray(100)
        val updateNanos = LongArray(100)
        for (index in -25 until choiceNanos.size) {
            val start = System.nanoTime()
            val choice = model.nextId(catalog, original)
            val chosen = System.nanoTime()
            val updated = model.learn("feedback-$index", original, played, next, catalog)
            val end = System.nanoTime()
            assertNotNull(catalog.get(choice))
            assertTrue(updated)
            if (index >= 0) {
                choiceNanos[index] = chosen - start
                updateNanos[index] = end - chosen
            }
        }
        choiceNanos.sort()
        updateNanos.sort()
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putDouble("choice_p50_ms", choiceNanos[49] / 1e6)
            putDouble("choice_p95_ms", choiceNanos[94] / 1e6)
            putDouble("td_p50_ms", updateNanos[49] / 1e6)
            putDouble("td_p95_ms", updateNanos[94] / 1e6)
            putInt("app_pss_before_kib", memoryBefore)
            putInt("app_pss_with_catalog_kib", pss())
        })
    }

    private fun pss(): Int = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
}
