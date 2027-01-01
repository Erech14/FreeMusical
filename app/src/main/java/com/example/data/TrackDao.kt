
package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
abstract class TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title ASC")
    abstract fun getAllTracks(): Flow<List<Track>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertTracks(tracks: List<Track>)

    @Query("DELETE FROM tracks")
    abstract suspend fun clearAll()

    @Query("DELETE FROM tracks WHERE uriString = :uriString")
    abstract suspend fun deleteByUri(uriString: String)

    @Transaction
    open suspend fun replaceAll(tracks: List<Track>) {
        clearAll()
        insertTracks(tracks)
    }

    @Query("SELECT * FROM tracks")
    abstract suspend fun snapshot(): List<Track>

    // URI дерева содержит экранированные символы '%' и '_', поэтому LIKE не подходит.
    @Query("""
        DELETE FROM track_embeddings
        WHERE instr(uriString, :prefix) = 1
          AND uriString NOT IN (SELECT uriString FROM tracks)
    """)
    protected abstract suspend fun pruneMissing(prefix: String)

    @Query("DELETE FROM tracks WHERE instr(uriString, :prefix) = 1")
    protected abstract suspend fun clearFolder(prefix: String)

    @Transaction
    open suspend fun forgetFolder(prefix: String) {
        clearFolder(prefix)
        pruneMissing(prefix)
    }

    @Transaction
    open suspend fun applyScan(prefix: String, result: TrackRepository.ScanResult): List<Track> {
        // Сравниваем с состоянием на момент записи: за время обхода могла закончиться другая транзакция.
        val existing = snapshot().associateBy { it.uriString }
        val updated = if (result.isComplete) result.tracks else {
            // При частичном обходе сохраняем старые записи этой же папки.
            val merged = existing.filterKeys { it.startsWith(prefix) }.toMutableMap()
            result.tracks.associateByTo(merged) { it.uriString }
            merged.values.toList()
        }
        if (updated.size != existing.size || updated.any { existing[it.uriString] != it }) {
            replaceAll(updated)
        }
        // Даже при пустом/неизменном списке на диске могут оставаться векторы прошлого импорта.
        if (result.isComplete) pruneMissing(prefix)
        return updated
    }
}
