package com.example.player

import android.content.Context
import android.media.MediaMetadataRetriever as Metadata
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.data.Track
import com.example.ui.Logger
import java.nio.ByteBuffer
import java.nio.ByteOrder

private val tagKeys = mapOf(
    "album_artist" to Metadata.METADATA_KEY_ALBUMARTIST,
    "composer" to Metadata.METADATA_KEY_COMPOSER,
    "author" to Metadata.METADATA_KEY_AUTHOR,
    "writer" to Metadata.METADATA_KEY_WRITER,
    "genre" to Metadata.METADATA_KEY_GENRE,
    "year" to Metadata.METADATA_KEY_YEAR,
    "track_number" to Metadata.METADATA_KEY_CD_TRACK_NUMBER,
    "disc_number" to Metadata.METADATA_KEY_DISC_NUMBER,
    "mime_type" to Metadata.METADATA_KEY_MIMETYPE,
    "bitrate_bps" to Metadata.METADATA_KEY_BITRATE
)

/** Вызывается на IO. Отсутствие доступа или тегов не должно мешать записи истории. */
internal fun readTrackTags(context: Context, track: Track): Map<String, String> {
    val tags = mutableMapOf<String, String>()
    try {
        val fd = context.contentResolver.openFileDescriptor(Uri.parse(track.uriString), "r") ?: return tags
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { stream ->
            val metadata = Metadata()
            try {
                metadata.setDataSource(stream.fd)
                for ((key, id) in tagKeys) {
                    metadata.extractMetadata(id)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        tags[key] = it.take(512)
                    }
                }
            } finally {
                metadata.release()
            }
            // Android не выдаёт лейбл. Читаем только начало файла через тот же дескриптор SAF.
            val header = ByteBuffer.allocate(64 * 1024)
            if (stream.channel.read(header, 0L) > 0) {
                header.flip()
                readRecordLabel(header)?.let { tags["label"] = it }
            }
        }
    } catch (e: Exception) {
        Logger.debug("Не удалось прочитать дополнительные теги: ${e.message}", tag = "Stats")
    }
    return tags
}

internal fun readRecordLabel(header: ByteBuffer): String? {
    if (header.remaining() < 10) return null
    val label = when (val magic = header.int) {
        0x49443303, 0x49443304 -> header.id3Publisher(version4 = magic == 0x49443304)
        0x664c6143 -> header.flacLabel() // fLaC
        else -> null
    }
    return label?.trim { it.isWhitespace() || it == '\u0000' }?.takeIf { it.isNotEmpty() }?.take(512)
}

// В ID3v2.4 длина кадра, как и длина всего тега, кодируется по 7 бит на байт.
private fun ByteBuffer.syncSafeSize(): Int {
    var size = 0
    repeat(4) {
        val b = get().toInt()
        if (b < 0) return -1
        size = (size shl 7) or b
    }
    return size
}

private fun ByteBuffer.id3Publisher(version4: Boolean): String? {
    get() // минорная версия
    if (get().toInt() and 0xC0 != 0) return null // unsynchronisation, расширенный заголовок
    val size = syncSafeSize()
    if (size < 0) return null
    limit(position() + minOf(size, remaining()))
    while (remaining() >= 10) {
        val id = int
        val length = if (version4) syncSafeSize() else int
        val flags = short.toInt()
        if (length !in 1..remaining()) return null
        if (id == 0x54505542 && flags and 0xff == 0) { // TPUB
            val charset = when (get().toInt()) {
                0 -> Charsets.ISO_8859_1
                1 -> Charsets.UTF_16
                2 -> Charsets.UTF_16BE
                3 -> Charsets.UTF_8
                else -> return null
            }
            return String(ByteArray(length - 1).also { get(it) }, charset)
        }
        position(position() + length)
    }
    return null
}

private fun ByteBuffer.flacLabel(): String? {
    while (remaining() >= 4) {
        val block = int
        val length = block and 0xFFFFFF
        if (length > remaining()) return null
        if (block ushr 24 and 0x7F == 4) { // Vorbis comments
            limit(position() + length)
            order(ByteOrder.LITTLE_ENDIAN)
            if (remaining() < 8) return null
            val vendorLength = int
            if (vendorLength !in 0..remaining() - 4) return null
            position(position() + vendorLength)
            repeat(int) {
                if (remaining() < 4) return null
                val size = int
                if (size !in 0..remaining()) return null
                val comment = String(ByteArray(size).also { get(it) }, Charsets.UTF_8)
                when (comment.substringBefore('=').uppercase()) {
                    "LABEL", "PUBLISHER", "ORGANIZATION" -> return comment.substringAfter('=', "")
                }
            }
            return null
        }
        if (block < 0) return null // флаг последнего блока
        position(position() + length)
    }
    return null
}
