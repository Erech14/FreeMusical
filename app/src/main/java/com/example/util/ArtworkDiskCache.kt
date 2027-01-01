package com.example.util

import com.example.data.Track
import com.example.ui.Logger
import java.io.File
import java.io.IOException
import java.security.MessageDigest

// Те же признаки изменения файла, что и у сканера SAF. Имя трека и dateAdded
// могут измениться при переносе между плейлистами без изменения самого файла.
internal data class ArtworkKey(val uri: String, val size: Long, val modified: Long) {
    val digest by lazy { MessageDigest.getInstance("MD5").digest(uri.toByteArray()).toHexString() }
    val name get() = "$digest-$size-$modified"
}

internal val Track.artworkKey get() = ArtworkKey(uriString, fileSize, lastModified)

/** Все операции с диском выполняются в фоновом потоке загрузчика. */
internal class ArtworkDiskCache(private val dir: File) {
    private fun image(key: ArtworkKey) = File(dir, "${key.name}.jpg")
    private fun missing(key: ArtworkKey) = File(dir, "${key.name}.none")

    // У старых миниатюр в имени был только хеш URI. Переиспользуем их один раз,
    // если после записи кэша файл не менялся. BitmapFactory распознаёт и PNG.
    private fun migrate(key: ArtworkKey): File? {
        for (extension in listOf("jpg", "png")) {
            val old = File(dir, "${key.digest}.$extension")
            if (old.length() > 0 && old.lastModified() >= key.modified) {
                val target = image(key)
                return if (old.renameTo(target)) target else old
            }
        }
        return null
    }

    /** null — промах, пустой массив — ранее подтверждённое отсутствие картинки. */
    fun read(key: ArtworkKey): ByteArray? {
        if (missing(key).exists()) return byteArrayOf()
        val file = image(key).takeIf { it.exists() } ?: migrate(key) ?: return null
        return try {
            file.readBytes().takeIf { it.isNotEmpty() }
        } catch (e: IOException) {
            Logger.warn("Не удалось прочитать миниатюру: ${e.message}", tag = "Covers")
            null
        }
    }

    /** Для фоновой очереди достаточно списка имён. JPEG здесь не читаются. */
    fun snapshot(): Set<String> = dir.list()?.toHashSet().orEmpty()

    fun contains(names: Set<String>, key: ArtworkKey): Boolean {
        if ("${key.name}.none" in names) return true
        if ("${key.name}.jpg" in names) return true
        if ("${key.digest}.jpg" !in names && "${key.digest}.png" !in names) return false
        return migrate(key) != null
    }

    fun invalidate(key: ArtworkKey) {
        image(key).delete()
    }

    /** Не публикуем недописанный JPEG при остановке процесса или нехватке места. */
    fun write(key: ArtworkKey, bytes: ByteArray?) {
        try {
            if (!dir.exists()) dir.mkdirs()
            if (bytes == null) {
                missing(key).createNewFile()
                return
            }
            val tmp = File.createTempFile("cover-", ".tmp", dir)
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(image(key))) throw IOException("Не удалось сохранить миниатюру")
                missing(key).delete()
            } finally {
                tmp.delete()
            }
        } catch (e: IOException) {
            Logger.warn("Ошибка записи кэша обложек: ${e.message}", tag = "Covers")
        }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }
}
