package com.example.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TrackTagsTest {
    @Test
    fun readsId3v23PublisherAfterAnotherFrame() {
        val name = "Лейбл".toByteArray(Charsets.UTF_16)
        val tag = "ID3".toByteArray() + byteArrayOf(3, 0, 0, 0, 0, 0, (23 + name.size).toByte()) +
            "TIT2".toByteArray() + byteArrayOf(0, 0, 0, 2, 0, 0, 0, 65) +
            "TPUB".toByteArray() + byteArrayOf(0, 0, 0, (1 + name.size).toByte(), 0, 0, 1) + name
        assertEquals("Лейбл", readRecordLabel(ByteBuffer.wrap(tag)))
    }

    @Test
    fun readsId3v24SyncSafeSizesAndRespectsTagBoundary() {
        val name = "X".repeat(128)
        val tag = "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 1, 11) +
            "TPUB".toByteArray() + byteArrayOf(0, 0, 1, 1, 0, 0, 3) + name.toByteArray()
        assertEquals(name, readRecordLabel(ByteBuffer.wrap(tag)))
        tag[9] = 10
        assertNull(readRecordLabel(ByteBuffer.wrap(tag)))
    }

    @Test
    fun readsFlacVorbisCommentAndIgnoresTruncatedInput() {
        val comment = "label=Студия".toByteArray()
        val tag = ByteBuffer.allocate(4 + 38 + 4 + 12 + comment.size)
            .put("fLaC".toByteArray())
            .putInt(34).put(ByteArray(34))
            .putInt((0x84 shl 24) or (12 + comment.size))
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0).putInt(1).putInt(comment.size).put(comment).array()
        assertEquals("Студия", readRecordLabel(ByteBuffer.wrap(tag)))
        for (length in tag.indices) {
            assertNull(readRecordLabel(ByteBuffer.wrap(tag, 0, length)))
        }
    }
}
