package com.example.player.localai

import com.example.data.EmbeddingDao
import com.example.data.IndexStatus
import com.example.data.Track
import com.example.data.TrackEmbedding
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EmbeddingIndexTest {
    private val first = Track("first", "Песня", "", "", 4000, "first.mp3", 1, 21, 33)
    private val second = first.copy(uriString = "second")
    private val rows = mutableMapOf<String, TrackEmbedding>()
    private val dao = object : EmbeddingDao {
        override fun observeLibrary() = flowOf(rows.values.toList())
        override suspend fun load(uris: List<String>) = uris.mapNotNull { rows[it] }
        override suspend fun save(rows: List<TrackEmbedding>) {
            rows.forEach { this@EmbeddingIndexTest.rows[it.uriString] = it }
        }
        override suspend fun currentTrack(uri: String) = calls.lastOrNull { it.uriString == uri }
        override suspend fun deleteByUri(uri: String) {
            rows.remove(uri)
        }
        override suspend fun clearLibraryFailures() {
            rows.values.removeAll { it.indexStatus == IndexStatus.FAILED }
        }
    }

    private var opened = 0
    private var closed = 0
    private val calls = mutableListOf<Track>()
    private val errors = mutableListOf<Exception>()
    private var onEncode: suspend (Track) -> Unit = {}

    private fun batch(version: String = "v1") = EmbeddingBatch(
        dao, version, { opened++; Closeable { closed++ } },
        encode = { track ->
            calls.add(track)
            onEncode(track)
            FloatArray(200) { if (it == 0) 1f else 0f }
        },
        reportError = errors::add
    )

    @Test
    fun resumedWorkReusesSavedTracksAndRefreshesChangedFiles() = runTest {
        val tracks = listOf(first, second)
        assertTrue(batch().run(tracks) { calls.isEmpty() })
        assertEquals(IndexStatus.READY, rows.getValue(first.uriString).indexStatus)
        assertNull(rows[second.uriString])

        assertFalse(batch().run(tracks) { true })
        assertEquals(tracks, calls)
        assertFalse(batch().run(tracks) { true })
        assertEquals(2, opened)
        val changed = first.copy(lastModified = 444)
        assertFalse(batch().run(listOf(changed, second)) { true })
        assertEquals(tracks + changed, calls)
        assertFalse(batch("v2").run(tracks) { true })
        assertEquals(tracks + changed + tracks, calls)
        assertEquals(opened, closed)
    }

    @Test
    fun failedFileDoesNotRepeatOnContinuationAndCanBeRetried() = runTest {
        val tracks = listOf(first, second)
        onEncode = { if (it == first) throw IOException() }
        assertTrue(batch().run(tracks) { calls.isEmpty() })
        assertEquals(IndexStatus.FAILED, rows.getValue(first.uriString).indexStatus)

        assertFalse(batch().run(tracks) { true })
        assertEquals(tracks, calls)
        assertEquals(1, errors.size)
        assertEquals(IndexStatus.READY, rows.getValue(second.uriString).indexStatus)

        dao.clearLibraryFailures()
        onEncode = {}
        assertFalse(batch().run(tracks) { true })
        assertEquals(tracks + first, calls)
        assertEquals(IndexStatus.READY, rows.getValue(first.uriString).indexStatus)
    }

    @Test
    fun systemCancellationClosesEncoderAndLeavesOnlyCompletedResults() = runTest {
        val stopped = CompletableDeferred<Unit>()
        onEncode = { if (it == second) stopped.await() }
        val job = launch { batch().run(listOf(first, second)) { true } }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(1, closed)
        assertEquals(IndexStatus.READY, rows.getValue(first.uriString).indexStatus)
        assertNull(rows[second.uriString])

        stopped.complete(Unit)
        assertFalse(batch().run(listOf(first, second)) { true })
        assertEquals(listOf(first, second, second), calls)
        assertEquals(opened, closed)
    }
}
