package com.example.data

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.Room
import com.example.player.localai.EmbeddingBatch
import java.io.Closeable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class PlaylistIndexTest {
    private val app = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(app, MusicDatabase::class.java).build()
    private val tracks = db.trackDao()
    private val index = db.embeddingDao()
    private val a = DocumentsContract.buildTreeDocumentUri("test.documents", "primary:Музыка/A_1")
    private val b = DocumentsContract.buildTreeDocumentUri("test.documents", "primary:Музыка/Ab1")
    private val first = song(a, "1")
    private val second = song(b, "2")
    private val calls = mutableListOf<Track>()
    private var onEncode: suspend (Track) -> Unit = {}

    @After fun close() = db.close()

    private fun song(tree: Uri, name: String): Track {
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, "opaque/$name")
        return Track(uri.toString(), name, "", "", 4000, "$name.mp3", 1, 21, 33)
    }

    private suspend fun scan(tree: Uri, vararg songs: Track, complete: Boolean = true) {
        tracks.applyScan(documentPrefix(tree), TrackRepository.ScanResult(songs.toList(), complete))
    }

    private suspend fun analyze(version: String = "v1", expectRescan: Boolean = false) {
        val batch = EmbeddingBatch(index, version, { Closeable {} }, encode = { track ->
            calls.add(track)
            onEncode(track)
            FloatArray(200) { 1f }
        }, reportError = { throw it })
        assertEquals(expectRescan, batch.run(tracks.snapshot()) { true })
    }

    private suspend fun visible() = index.observeLibrary().first().map { it.uriString }.toSet()
    private suspend fun cached(vararg songs: Track) =
        index.load(songs.map { it.uriString }).map { it.uriString }.toSet()

    @Test fun switchReusesOtherPlaylistsAndReindexesOnlyNewOrStaleFiles() = runBlocking {
        scan(a, first)
        analyze()
        scan(b, second)
        analyze()
        assertEquals(setOf(second.uriString), visible())
        scan(a, first.copy(dateAdded = 99))
        analyze()
        assertEquals(listOf(first, second), calls)
        assertEquals(setOf(first.uriString), visible())

        val added = song(a, "3")
        scan(a, first, added)
        analyze()
        val changed = first.copy(fileSize = 100)
        scan(a, changed, added)
        analyze()
        assertEquals(listOf(first, second, added, changed), calls)

        scan(b, second)
        analyze()
        assertEquals(4, calls.size)
        analyze("v2")
        assertEquals(second, calls.drop(4).single())
        scan(a, changed, added)
        analyze("v2")
        assertEquals(setOf(changed, added), calls.drop(5).toSet())
        assertEquals(7, calls.size)
    }

    @Test fun onlyCompleteScanPrunesAndOnlyWithinItsExactTree() = runBlocking {
        scan(b, second)
        analyze()
        scan(a, first, complete = false)
        analyze()
        assertEquals(setOf(first.uriString), visible())
        scan(a, complete = false)
        assertEquals(setOf(first.uriString, second.uriString), cached(first, second))

        // В tracks уже нет A. Успешный пустой скан должен всё равно убрать её вектор.
        tracks.clearAll()
        scan(a)
        assertEquals(setOf(second.uriString), cached(first, second))
        scan(b, second)
        analyze()
        assertEquals(2, calls.size)
    }

    @Test fun switchingBackDuringBackgroundWorkCannotResurrectRemovedTracks() = runBlocking {
        val removed = song(a, "removed")
        scan(a, first, removed)
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        onEncode = {
            if (it == removed) {
                started.complete(Unit)
                resume.await()
            }
        }
        val job = launch { analyze(expectRescan = true) }
        withTimeout(10_000) { started.await() }
        scan(b, second)
        scan(a, first)
        resume.complete(Unit)
        job.join()
        analyze()
        assertEquals(setOf(first, removed), calls.toSet())
        assertEquals(2, calls.size)
        assertEquals(setOf(first.uriString), cached(first, removed))

        val stale = TrackEmbedding(first.uriString, first.fileFingerprint(), "v1")
        scan(a, first.copy(lastModified = 34))
        assertFalse(index.saveIfCurrent(stale))
        tracks.forgetFolder(documentPrefix(a))
        assertTrue(cached(first).isEmpty())
    }
}
