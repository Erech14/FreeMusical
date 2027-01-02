package com.example.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class MusicDatabaseMigrationTest {
    @Test
    fun migratesV3AndRetainsEmbeddingsAcrossLibraryReplacement() {
        val app = RuntimeEnvironment.getApplication()
        val name = "test-migration-3-4.db"
        app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                """CREATE TABLE tracks (
                    uriString TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL,
                    artist TEXT NOT NULL, album TEXT NOT NULL, duration INTEGER NOT NULL,
                    fileName TEXT NOT NULL, dateAdded INTEGER NOT NULL,
                    fileSize INTEGER NOT NULL, lastModified INTEGER NOT NULL
                )"""
            )
            db.execSQL("INSERT INTO tracks VALUES ('uri', 'song', 'artist', 'album', 100, 'a.mp3', 1, 2, 3)")
            db.version = 3
        }
        var db = Room.databaseBuilder(app, MusicDatabase::class.java, name)
            .addMigrations(MusicDatabase.MIGRATION_3_4)
            .build()
        try {
            runBlocking {
                val track = Track("uri", "song", "artist", "album", 100, "a.mp3", 1, 2, 3)
                val tracks = db.trackDao()
                assertEquals(listOf(track), tracks.getAllTracks().first())
                val dao = db.embeddingDao()
                val keys = listOf("uri")
                val vector = FloatArray(200) { if (it == 1) 1f else 0f }
                dao.save(listOf(TrackEmbedding("uri", track.fileFingerprint(), "v1").ready(vector)))
                tracks.replaceAll(listOf(track))
                assertArrayEquals(vector, dao.observeLibrary().first().single().readFor(track, "v1"), 0f)
                tracks.clearAll()
                assertTrue(dao.observeLibrary().first().isEmpty())
                db.close()
                db = Room.databaseBuilder(app, MusicDatabase::class.java, name).build()
                assertArrayEquals(vector, db.embeddingDao().load(keys).single().readFor(track, "v1"), 0f)
            }
        } finally {
            db.close()
            app.deleteDatabase(name)
        }
    }
}
