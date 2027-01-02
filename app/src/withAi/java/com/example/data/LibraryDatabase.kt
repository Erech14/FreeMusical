package com.example.data

import androidx.room.RoomDatabase

abstract class LibraryDatabase : RoomDatabase() {
    abstract fun embeddingDao(): EmbeddingDao
}
