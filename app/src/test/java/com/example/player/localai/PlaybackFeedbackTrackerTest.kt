package com.example.player.localai

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.example.data.Track
import java.io.File
import music.ai.v4.AndroidRLMusic
import music.ai.v4.RLRecommender as RL
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaybackFeedbackTrackerTest {
    @get:Rule val folder = TemporaryFolder()
    private val morning = RL.TimeFeatures.of(1, 8, 0, 0)
    private val evening = RL.TimeFeatures.of(7, 23, 58, 0)
    private val library = (1..3).associate { id ->
        val track = Track("content://test/$id", "Track $id", "Artist", "Album", 100_000, "$id.wav")
        val vector = FloatArray(200).apply { this[id] = 1f }
        track.uriString to IndexedTrack(track, vector)
    }

    @Test
    fun pendingEpisodeRestoresOriginalDecisionAndTrainsOnlyOnce() {
        val context = storage()
        val originalStore = store(context)
        val tracker = PlaybackFeedbackTracker(originalStore).apply { prepare(library) }
        val first = requireNotNull(tracker.advance(null, null, null, 0, true, morning))
        tracker.started("start-first", first.track, first, morning)
        val second = requireNotNull(tracker.advance("start-first", first.track, RL.Outcome.COMPLETED, 0, true, morning))
        tracker.started("start-second", second.track, second, morning)
        assertEquals(1L, originalStore.model().updateCount())
        val restartedStore = store(context)
        val restarted = PlaybackFeedbackTracker(restartedStore).apply { prepare(library) }
        val before = restartedStore.model().snapshot()
        val third = requireNotNull(restarted.advance("start-second", second.track, RL.Outcome.SKIPPED, 1234, true, evening))
        assertEquals(2L, restartedStore.model().updateCount())
        assertFalse(before.contentEquals(restartedStore.model().snapshot()))
        assertEquals(first.track.title, third.state.context.history.single().track.metadata["title"])
        assertEquals(second.track.title, third.state.context.current.metadata["title"])
        assertArrayEquals(evening.xy(), third.state.context.time.xy(), 0f)

        val restoredStore = store(context)
        val restored = PlaybackFeedbackTracker(restoredStore).apply { prepare(library) }
        val fourth = requireNotNull(restored.advance("start-second", second.track, RL.Outcome.SKIPPED, 1234, true, evening))
        assertEquals(2L, restoredStore.model().updateCount())
        assertEquals(listOf(RL.Outcome.COMPLETED, RL.Outcome.SKIPPED), fourth.state.context.history.map { it.outcome })
        assertEquals(1234L, fourth.state.context.history.last().positionMs)
    }

    @Test
    fun explicitSkipChoosesAnotherReadyTrackEvenWhenTheAlternativeWasRepeated() {
        val tracker = PlaybackFeedbackTracker(store(storage()))
        val first = library.values.first().track
        val other = library.values.last().track
        tracker.prepare(library.filterKeys { it == first.uriString || it == other.uriString })
        repeat(5) { tracker.started("repeat-$it", other, null, morning) }
        tracker.started("skip", first, null, morning)
        val picked = tracker.advance("skip", first, RL.Outcome.SKIPPED, 500, true, morning)
        assertEquals(other, picked?.track)
    }

    @Test
    fun interruptedTrackKeepsRecencyButAddsNoResult() {
        val context = storage()
        val firstStore = store(context)
        val tracker = PlaybackFeedbackTracker(firstStore).apply { prepare(library) }
        val first = requireNotNull(tracker.advance(null, null, null, 0, true, morning))
        tracker.started("interrupted", first.track, first, morning)

        val restoredStore = store(context)
        val restarted = PlaybackFeedbackTracker(restoredStore).apply { prepare(library) }
        val resumed = requireNotNull(restarted.advance(null, null, null, 0, true, evening))
        assertTrue(resumed.state.context.history.isEmpty())
        assertEquals(1, resumed.state.savedRepeatCounts().values.single())
        assertEquals(0L, restoredStore.model().updateCount())
    }

    private fun storage(): Context {
        val directory = folder.newFolder()
        return object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
            override fun getNoBackupFilesDir(): File = directory
        }
    }

    private fun store(context: Context) = AndroidRLMusic(context, 200, MusicnnEncoder.VERSION, 1)
}
