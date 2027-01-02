package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

// Keep the on-disk Room schema compatible with the other edition and existing installs.
@Entity(tableName = "track_embeddings")
internal data class LibraryCacheRecord(
    @PrimaryKey val uriString: String,
    val fileFingerprint: String,
    val embeddingModelVersion: String,
    val indexStatus: String,
    val embedding: ByteArray?
)
