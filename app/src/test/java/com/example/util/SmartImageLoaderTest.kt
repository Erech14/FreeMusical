package com.example.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.example.data.Track
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SmartImageLoaderTest {
    @get:Rule val folder = TemporaryFolder()
    private val picture by lazy {
        val source = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLUE)
        ByteArrayOutputStream().use {
            assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
    }

    private fun track(index: Int) = Track("content://test/tree/music/document/$index", "Test", "", "",
        duration = 1000, fileName = "$index.mp3", fileSize = 100, lastModified = 101)

    private fun loader(read: (String) -> ByteArray?) = SmartImageLoader(ArtworkDiskCache(folder.root), read)

    @Test fun secondLaunchOpensOnlyFailuresAndNewFiles() = runBlocking {
        val tracks = List(48, ::track)
        val firstReads = mutableListOf<String>()
        val progress = mutableListOf<Int>()
        val first = loader { uri ->
            firstReads += uri
            when (uri) {
                tracks[0].uriString, tracks[32].uriString -> null
                tracks[23].uriString -> throw IOException("offline")
                else -> picture
            }
        }
        first.preloadCovers(tracks) { done, total ->
            assertEquals(SmartImageLoader.FIRST_PAGE, total)
            progress += done
        }
        assertEquals((0..SmartImageLoader.FIRST_PAGE).toList(), progress)
        assertEquals(tracks.map { it.uriString }, firstReads)
        assertNull(first.loadCover(tracks[23]))
        assertEquals(48, firstReads.size)

        val secondReads = mutableListOf<String>()
        val second = loader { secondReads += it; picture }
        val added = track(99)
        val restartProgress = mutableListOf<Pair<Int, Int>>()
        second.preloadCovers(tracks + added) { done, total -> restartProgress += done to total }
        assertEquals(listOf(0 to 0), restartProgress)
        assertEquals(listOf(tracks[23].uriString, added.uriString), secondReads)
        assertNotNull(second.getFromRam(tracks[1]))
        assertNull(second.getFromRam(tracks.last()))
        assertNull(second.loadCover(tracks[0]))
        assertNull(second.loadCover(tracks[32]))
        assertNotNull(second.loadCover(tracks.last()))
        assertEquals(2, secondReads.size)

        val unchanged = loader { throw AssertionError("Повторное открытие файла $it") }
        unchanged.preloadCovers(tracks + added) { _, total -> assertEquals(0, total) }
        assertNotNull(unchanged.loadCover(added))
        assertNull(unchanged.loadCover(tracks[32]))
    }

    @Test fun changedFilesAndCorruptThumbnailsAreRebuilt() = runBlocking {
        val a = track(1)
        val b = track(2)
        val c = track(3)
        val first = loader { if (it == a.uriString) null else picture }
        first.preloadCovers(listOf(a, b, c))
        val changedA = a.copy(fileSize = 200)
        val changedB = b.copy(lastModified = 205)
        assertNull(first.getFromRam(changedB))
        File(folder.root, "${c.artworkKey.name}.jpg").writeText("broken")
        val reads = mutableListOf<String>()
        val second = loader { reads += it; picture }
        assertNotNull(second.loadCover(b.copy(dateAdded = 55)))
        assertTrue(reads.isEmpty())
        listOf(changedA, changedB, c).forEach { assertNotNull(second.loadCover(it)) }
        assertEquals(listOf(a, b, c).map { it.uriString }, reads)
        val third = loader { error("Повторное чтение аудио") }
        listOf(changedA, changedB, c).forEach { assertNotNull(third.loadCover(it)) }
    }

    @Test fun oldCacheIsReusedAndManualClearInvalidatesBothKindsOfEntries() = runBlocking {
        val a = track(1)
        val b = track(2)
        val old = File(folder.root, "${a.artworkKey.digest}.png").apply { writeBytes(picture) }
        val reads = mutableListOf<String>()
        val covers = loader { reads += it; null }
        assertNotNull(covers.loadCover(a))
        assertFalse(old.exists())
        assertNull(covers.loadCover(b))
        assertEquals(listOf(b.uriString), reads)
        val before = covers.cacheVersion.intValue
        covers.clearCache()
        assertEquals(before + 1, covers.cacheVersion.intValue)
        assertTrue(folder.root.listFiles()!!.isEmpty())
        assertNull(covers.getFromRam(a))
        assertNull(covers.loadCover(a))
        assertNull(covers.loadCover(b))
        assertEquals(3, reads.size)
    }

    @Test fun scrollingAllowsDiskHitsAndCoalescesPendingExtractions() = runBlocking {
        val cached = track(1)
        val missing = track(2)
        loader { picture }.loadCover(cached)
        val reads = AtomicInteger()
        val covers = loader { reads.incrementAndGet(); picture }
        covers.setScrolling(true)
        assertNotNull(withTimeout(5_000) { covers.loadCover(cached) })
        val requests = List(8) { async { covers.loadCover(missing) } }
        delay(100)
        assertEquals(0, reads.get())
        covers.setScrolling(false)
        assertTrue(withTimeout(5_000) { requests.awaitAll() }.all { it != null })
        assertEquals(1, reads.get())
        assertEquals(200, covers.getFromRam(missing)!!.width)
        assertEquals(640, covers.loadDetailed(missing)!!.width)
        assertEquals(640, covers.loadDetailed(missing)!!.width)
        assertEquals(200, covers.getFromRam(missing)!!.width)
        assertEquals(2, reads.get())
    }

    @Test fun clearDoesNotRestoreAnInFlightCover() = runBlocking {
        val begun = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val track = track(1)
        val covers = loader {
            begun.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            picture
        }
        val request = async(Dispatchers.IO) { covers.loadCover(track) }
        try {
            assertTrue(begun.await(5, TimeUnit.SECONDS))
            covers.clearCache()
        } finally {
            resume.countDown()
        }
        assertNull(request.await())
        assertNull(covers.getFromRam(track))
        assertTrue(folder.root.listFiles()!!.isEmpty())
        assertNotNull(covers.loadCover(track))
    }
}
