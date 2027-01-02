package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.Flow

enum class IndexStatus { PENDING, READY, FAILED }

// URI — тот же стабильный ключ, что в tracks. Метаданные берём из текущего Track.
// CASCADE здесь удалял бы весь кэш при каждом TrackDao.replaceAll().
@Entity(tableName = "track_embeddings")
data class TrackEmbedding(
    @PrimaryKey val uriString: String,
    val fileFingerprint: String,
    val embeddingModelVersion: String,
    val indexStatus: IndexStatus = IndexStatus.PENDING,
    val embedding: ByteArray? = null
) {
    fun readFor(track: Track, version: String): FloatArray? {
        if (uriString != track.uriString || fileFingerprint != track.fileFingerprint() ||
            embeddingModelVersion != version || indexStatus != IndexStatus.READY
        ) return null
        val bytes = embedding ?: return null
        if (bytes.size != BYTE_COUNT) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(DIMENSIONS) { buffer.float }.takeIf { it.isValidVector() }
    }

    fun ready(vector: FloatArray): TrackEmbedding {
        require(vector.isValidVector()) { "Некорректный вектор MusiCNN" }
        val buffer = ByteBuffer.allocate(BYTE_COUNT).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(vector)
        return copy(indexStatus = IndexStatus.READY, embedding = buffer.array())
    }

    private fun FloatArray.isValidVector() =
        size == DIMENSIONS && all { it.isFinite() } && any { it != 0f }

    private companion object {
        const val DIMENSIONS = 200
        const val BYTE_COUNT = DIMENSIONS * Float.SIZE_BYTES
    }
}

// Как у SAF-сканера, без dateAdded (меняется при повторном импорте).
internal fun Track.fileFingerprint(): String = "$fileSize:$lastModified:$duration"

internal fun TrackEmbedding?.needsAnalysis(track: Track, version: String): Boolean =
    this == null || embeddingModelVersion != version || fileFingerprint != track.fileFingerprint() ||
        (indexStatus != IndexStatus.FAILED && readFor(track, version) == null)

@Dao
interface EmbeddingDao {
    @Query("SELECT e.* FROM track_embeddings e INNER JOIN tracks t ON e.uriString = t.uriString")
    fun observeLibrary(): Flow<List<TrackEmbedding>>

    @Query("SELECT * FROM track_embeddings WHERE uriString IN (:uris)")
    suspend fun load(uris: List<String>): List<TrackEmbedding>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(rows: List<TrackEmbedding>)

    @Query("SELECT * FROM tracks WHERE uriString = :uri")
    suspend fun currentTrack(uri: String): Track?

    // Пока работал энкодер, файл могли изменить, удалить или сменить плейлист.
    @Transaction
    suspend fun saveIfCurrent(row: TrackEmbedding): Boolean {
        if (currentTrack(row.uriString)?.fileFingerprint() != row.fileFingerprint) return false
        save(listOf(row))
        return true
    }

    @Query("DELETE FROM track_embeddings WHERE indexStatus = 'FAILED' AND uriString IN (SELECT uriString FROM tracks)")
    suspend fun clearLibraryFailures()

    @Query("DELETE FROM track_embeddings WHERE uriString = :uri")
    suspend fun deleteByUri(uri: String)
}

internal typealias LibraryCacheRecord = TrackEmbedding
