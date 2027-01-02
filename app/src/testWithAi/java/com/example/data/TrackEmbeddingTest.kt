package com.example.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TrackEmbeddingTest {
    private val track = Track("content://song", "Песня", "Автор", "", 1234, "1.mp3", 1, 2000, 3)
    private val pending = TrackEmbedding(track.uriString, track.fileFingerprint(), "v1")
    private val vector = FloatArray(200) { if (it == 0) 1f else -it / 200f }
    private val ready = pending.ready(vector)

    @Test
    fun littleEndianFloat32RoundTripIgnoresImportTime() {
        val bytes = checkNotNull(ready.embedding)
        assertEquals(800, bytes.size)
        assertArrayEquals(byteArrayOf(0, 0, -128, 63), bytes.copyOf(4))
        assertArrayEquals(vector, ready.readFor(track.copy(dateAdded = 99), "v1"), 0f)
    }

    @Test
    fun acceptsOnlyCurrentReadyRows() {
        assertNull(ready.readFor(track, "v2"))
        assertNull(ready.readFor(track.copy(uriString = "other"), "v1"))
        assertNull(ready.readFor(track.copy(fileSize = 42), "v1"))
        assertNull(ready.readFor(track.copy(lastModified = 42), "v1"))
        assertNull(ready.readFor(track.copy(duration = 42), "v1"))
        assertNull(ready.copy(indexStatus = IndexStatus.PENDING).readFor(track, "v1"))
        assertNull(ready.copy(indexStatus = IndexStatus.FAILED).readFor(track, "v1"))
    }

    @Test
    fun rejectsInvalidVectorsOnWriteAndCorruptBlobsOnRead() {
        for (invalid in listOf(
            FloatArray(199) { 1f }, FloatArray(200),
            vector.copyOf().apply { this[0] = Float.NaN },
            vector.copyOf().apply { this[1] = Float.POSITIVE_INFINITY }
        )) {
            assertThrows(IllegalArgumentException::class.java) { pending.ready(invalid) }
        }
        for (blob in listOf(null, ByteArray(799), ByteArray(800), ByteArray(800) { -1 })) {
            assertNull(ready.copy(embedding = blob).readFor(track, "v1"))
        }
    }
}
