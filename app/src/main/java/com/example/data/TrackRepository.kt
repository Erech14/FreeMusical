
package com.example.data

import android.content.Context
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import com.example.ui.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

// Строим URI так же, как TrackRepository. В адресе самой папки могут быть
// параметры или иной способ экранирования идентификатора дерева.
internal fun documentPrefix(folder: Uri): String = if (DocumentsContract.isTreeUri(folder)) {
    DocumentsContract.buildDocumentUriUsingTree(folder, "").toString().trimEnd('/') + "/"
} else {
    folder.toString().trimEnd('/') + "/"
}

class TrackRepository(
    private val context: Context,
    private val trackDao: TrackDao
) {
    val allTracks: Flow<List<Track>> = trackDao.getAllTracks()

    suspend fun clearLibrary() = withContext(Dispatchers.IO) {
        trackDao.clearAll()
    }

    suspend fun forgetFolder(prefix: String) = trackDao.forgetFolder(prefix)

    suspend fun scanAndStore(uri: Uri): ScanResult = withContext(Dispatchers.IO) {
        val existing = trackDao.snapshot().associateBy { it.uriString }
        val result = scanDirectoryForMusic(uri, existing)
        val updated = trackDao.applyScan(documentPrefix(uri), result)
        if (!result.isComplete) {
            Logger.warn("Неполный обход: найдено ${result.tracks.size}, в папке оставлено ${updated.size}", tag = "Scanner")
        }
        result.copy(tracks = updated)
    }

    /**
     * Результат обхода каталога. [isComplete] = false, если часть дерева
     * не удалось прочитать (например, отозван доступ SAF): такой результат
     * нельзя целиком заменять на кэш библиотеки.
     */
    data class ScanResult(
        val tracks: List<Track>,
        val isComplete: Boolean
    )

    private data class PendingTrack(
        val uri: Uri,
        val displayName: String,
        val sizeValue: Long,
        val modifiedValue: Long
    )

    /**
     * Highly optimized recursive scanner using ContentResolver and DocumentsContract queries.
     * This avoids costly DocumentFile object instantiation overhead.
     */
    suspend fun scanDirectoryForMusic(
        treeUri: Uri,
        existingTracks: Map<String, Track>
    ): ScanResult = withContext(Dispatchers.IO) {
        val discoveredTracks = mutableListOf<Track>()
        val pendingFiles = mutableListOf<PendingTrack>()
        var complete = true
        Logger.debug("Обход каталога $treeUri (в кэше ${existingTracks.size} треков)", tag = "Scanner")
        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            complete = scanDocumentDir(treeUri, rootDocId, existingTracks, discoveredTracks, pendingFiles)
        } catch (e: Exception) {
            Logger.error("Ошибка обхода каталога $treeUri", e, "Scanner")
            complete = false
        }

        // Метаданные читаем ограниченными порциями: на больших библиотеках
        // не создаём тысячи одновременных корутин и не перегружаем I/O.
        val metadataDispatcher = Dispatchers.IO.limitedParallelism(MAX_METADATA_PARALLELISM)
        for (chunk in pendingFiles.chunked(METADATA_CHUNK_SIZE)) {
            try {
                val part = chunk.map { pending ->
                    async(metadataDispatcher) {
                        extractTrackMetadata(
                            pending.uri,
                            pending.displayName,
                            pending.sizeValue,
                            pending.modifiedValue
                        )
                    }
                }.awaitAll()
                if (part.any { it == null }) complete = false
                discoveredTracks.addAll(part.filterNotNull())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ошибка извлечения части метаданных не должна ронять весь скан,
                // но помечаем его неполным, чтобы не затереть библиотеку.
                complete = false
                Logger.warn("Не удалось прочитать часть метаданных: ${e.message}", tag = "Scanner")
            }
        }

        val reused = (discoveredTracks.size - pendingFiles.size).coerceAtLeast(0)
        Logger.debug(
            "Обход завершён: ${discoveredTracks.size} треков (из кэша $reused, " +
                "прочитано метаданных ${pendingFiles.size}), complete=$complete",
            tag = "Scanner"
        )
        ScanResult(discoveredTracks, complete)
    }

    private fun scanDocumentDir(
        treeUri: Uri,
        parentDocId: String,
        existingTracks: Map<String, Track>,
        outList: MutableList<Track>,
        pendingFiles: MutableList<PendingTrack>
    ): Boolean {
        val resolver = context.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        var complete = true
        var cursor: Cursor? = null
        try {
            cursor = resolver.query(childrenUri, projection, null, null, null)
            if (cursor == null) {
                Logger.warn("Нет доступа к каталогу $parentDocId", tag = "Scanner")
                return false
            }
            // Облачный провайдер может вернуть ещё не загруженный (даже пустой) список.
            if (cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR)
            ) complete = false
            if (cursor.moveToFirst()) {
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modifiedIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                do {
                    val docId = cursor.getString(idIdx)
                    val displayName = cursor.getString(nameIdx) ?: "Трек"
                    val mimeType = cursor.getString(mimeIdx)
                    val sizeValue = if (sizeIdx != -1) cursor.getLong(sizeIdx) else 0L
                    val modifiedValue = if (modifiedIdx != -1) cursor.getLong(modifiedIdx) else 0L

                    if (DocumentsContract.Document.MIME_TYPE_DIR == mimeType) {
                        // Recursively scan subdirectory
                        if (!scanDocumentDir(treeUri, docId, existingTracks, outList, pendingFiles)) {
                            complete = false
                        }
                    } else if (isAudioFile(displayName, mimeType)) {
                        val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val uriStr = fileUri.toString()
                        val existingTrack = existingTracks[uriStr]

                        if (existingTrack != null && existingTrack.fileSize == sizeValue && existingTrack.lastModified == modifiedValue) {
                            outList.add(existingTrack)
                        } else {
                            pendingFiles.add(PendingTrack(fileUri, displayName, sizeValue, modifiedValue))
                        }
                    }
                } while (cursor.moveToNext())
            }
        } catch (e: Exception) {
            Logger.warn("Ошибка при обходе подкаталога: ${e.message}", tag = "Scanner")
            complete = false
        } finally {
            cursor?.close()
        }
        return complete
    }

    private fun isAudioFile(fileName: String, mimeType: String?): Boolean {
        if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return true
        val extensions = listOf(".mp3", ".m4a", ".wav", ".ogg", ".flac", ".aac", ".wma", ".mid")
        return extensions.any { fileName.endsWith(it, ignoreCase = true) }
    }

    private fun extractTrackMetadata(uri: Uri, displayName: String, sizeValue: Long, modifiedValue: Long): Track? {
        val retriever = MediaMetadataRetriever()
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var duration: Long = 0

        try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            descriptor.use { pfd ->
                retriever.setDataSource(pfd.fileDescriptor)
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                duration = durationStr?.toLongOrNull() ?: 0L
            }
        } catch (e: Exception) {
            Logger.warn("Не удалось прочитать метаданные '$displayName': ${e.message}", tag = "Scanner")
            if (e is SecurityException || e is java.io.IOException) return null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignore
            }
        }

        // Clean up title (remove extension if title is blank)
        val cleanTitle = if (!title.isNullOrBlank()) {
            title!!
        } else {
            val lastDot = displayName.lastIndexOf('.')
            if (lastDot > 0) displayName.substring(0, lastDot) else displayName
        }

        // Если тега нет, храним пустую строку, а локализованную подпись
        // подставляет UI/уведомление — данные не зависят от языка интерфейса.
        val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: ""
        val cleanAlbum = album?.takeIf { it.isNotBlank() } ?: ""

        return Track(
            uriString = uri.toString(),
            title = cleanTitle,
            artist = cleanArtist,
            album = cleanAlbum,
            duration = duration,
            fileName = displayName,
            fileSize = sizeValue,
            lastModified = modifiedValue
        )
    }

    private companion object {
        const val MAX_METADATA_PARALLELISM = 4
        const val METADATA_CHUNK_SIZE = 32
    }
}
