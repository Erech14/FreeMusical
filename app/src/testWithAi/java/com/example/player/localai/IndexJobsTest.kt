package com.example.player.localai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.MusicDatabase
import com.example.data.Track
import com.example.data.TrackEmbedding
import com.example.data.fileFingerprint
import com.example.player.RecommenderManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class IndexJobsTest {
    @Test
    fun forceReplacesChargingConstraintAndWorkerRunsWithoutOpeningPlayer() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val track = Track("content://test/song", "Song", "", "", 4000, "song.wav")
        val db = MusicDatabase.getDatabase(context)
        db.trackDao().insertTracks(listOf(track))
        db.embeddingDao().save(listOf(
            TrackEmbedding(track.uriString, track.fileFingerprint(), MusicnnEncoder.VERSION)
                .ready(FloatArray(200).apply { this[0] = 1f })
        ))
        RecommenderManager.setAiModeEnabled(true)
        try {
            IndexJobs.schedule(context, requiresPower = true, replace = false) { true }
            val waiting = IndexJobs.observe(context).first().single()
            assertEquals(WorkInfo.State.ENQUEUED, waiting.state)
            assertTrue(waiting.constraints.requiresCharging())

            IndexJobs.schedule(context, requiresPower = false, replace = true) { true }
            val finished = withTimeout(10_000) {
                var work = IndexJobs.observe(context).first().single { IndexJobs.POWER_TAG !in it.tags }
                while (!work.state.isFinished) {
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    delay(10)
                    work = IndexJobs.observe(context).first().single { IndexJobs.POWER_TAG !in it.tags }
                }
                work
            }
            assertEquals(WorkInfo.State.SUCCEEDED, finished.state)
            assertTrue(!finished.constraints.requiresCharging())
        } finally {
            RecommenderManager.setAiModeEnabled(false)
            IndexJobs.cancel(context)
        }
    }
}
