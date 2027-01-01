package com.example.player

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import com.example.data.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class ListeningHistoryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val track = Track("content://music/42", "Песня", "Артист", "Альбом", 10_000, "song.mp3")

    @Test
    fun storesActualPositionAfterRewindAndClosesAllPauses() {
        ListeningHistory.open(app).use { db ->
            db.start("a", track, 12_000, 0, 100)
            db.setTags("a", mapOf("label" to "Лейбл", "genre" to "Рок"))
            db.pause("a", 8000, 8100, PauseReason.MANUAL)
            db.pause("a", 8000, 8200, PauseReason.MANUAL)
            db.resume("a", 8000, 8400)
            db.progress("a", 1500, 8500)
            db.pause("a", 1600, 8600, PauseReason.AUDIO_FOCUS_LOSS)
            val active = db.export(8700).getJSONObject(0)
            assertEquals(400L, active.getLong("paused_ms"))
            assertTrue(active.isNull("ended_at_ms"))
            assertTrue(active.getJSONArray("pauses").getJSONObject(1).isNull("ended_at_ms"))
            db.finish("a", 1600, 8800, PlaybackEnd.MANUAL_STOP)
            db.finish("a", 0, 9000, PlaybackEnd.COMPLETED)
        }
        ListeningHistory.open(app).use { db ->
            val play = db.export(9500).getJSONObject(0)
            assertEquals(track.uriString, play.getString("track_id"))
            assertEquals(track.title, play.getString("track_title"))
            assertEquals(track.artist, play.getString("artist"))
            assertEquals(track.album, play.getString("album"))
            assertEquals("Лейбл", play.getString("label"))
            assertEquals("Рок", play.getJSONObject("tags").getString("genre"))
            assertEquals(12000, play.getInt("duration_ms"))
            assertEquals(100, play.getInt("started_at_ms"))
            assertEquals(8800, play.getInt("ended_at_ms"))
            assertEquals(1600, play.getInt("position_ms"))
            assertEquals("MANUAL_STOP", play.getString("end_reason"))
            assertEquals(500, play.getInt("paused_ms"))
            val pauses = play.getJSONArray("pauses")
            assertEquals(2, pauses.length())
            assertEquals(8400, pauses.getJSONObject(0).getInt("ended_at_ms"))
            assertEquals("AUDIO_FOCUS_LOSS", pauses.getJSONObject(1).getString("reason"))
        }
    }

    @Test
    fun recoversOnlyOpenPlaysFromCheckpointAndDistinguishesUnknownExit() {
        ListeningHistory.open(app).use { db ->
            db.start("a", track, 0, 0, 100)
            db.progress("a", 5000, 5100)
            db.recover { _, _, _ -> null }
            db.start("b", track, 0, 0, 6000)
            db.pause("b", 1000, 7000, PauseReason.MANUAL)
        }
        ListeningHistory.open(app).use { db ->
            db.recover { _, _, last ->
                assertEquals(7000L, last)
                ProcessExit(PlaybackEnd.APP_CRASH, 7500, 4)
            }
            val plays = db.export(10000)
            assertEquals("PROCESS_INTERRUPTED", plays.getJSONObject(0).getString("end_reason"))
            assertEquals(5100, plays.getJSONObject(0).getInt("ended_at_ms"))
            assertEquals(5000, plays.getJSONObject(0).getInt("position_ms"))
            assertEquals("APP_CRASH", plays.getJSONObject(1).getString("end_reason"))
            assertEquals(4, plays.getJSONObject(1).getInt("android_exit_reason"))
            assertEquals(500, plays.getJSONObject(1).getInt("paused_ms"))
            db.clear()
            db.pause("b", 1000, 8000, PauseReason.MANUAL)
            db.finish("b", 1000, 8100, PlaybackEnd.NEXT)
            assertEquals(0, db.export(9000).length())
        }
    }

    @Test
    fun androidExitMustMatchTheProcessAndFollowItsLastCheckpoint() {
        val reason = ApplicationExitInfo.REASON_CRASH_NATIVE
        val info = ApplicationExitInfoBuilder.newBuilder().setPid(123).setReason(reason)
            .setProcessName(app.packageName).setTimestamp(2000L).build()
        shadowOf(requireNotNull(app.getSystemService(ActivityManager::class.java))).addApplicationExitInfo(info)
        assertNull(previousExit(app, 123, "session", 3000))
        assertNull(previousExit(app, 456, "session", 1000))
        assertEquals(ProcessExit(PlaybackEnd.APP_CRASH, 2000, reason), previousExit(app, 123, "session", 1000))
    }

    @Test
    fun changedSchemaEvenAtSameVersionResetsOnlyHistory() {
        val library = "music_player_database"
        app.openOrCreateDatabase(library, 0, null).use { it.version = 4 }
        ListeningHistory.open(app).use { it.start("a", track, 0, 0, 100) }
        app.openOrCreateDatabase(ListeningHistory.NAME, 0, null).use {
            it.execSQL("ALTER TABLE plays ADD COLUMN legacy TEXT")
        }
        ListeningHistory.open(app).use { db ->
            assertEquals(0, db.export(200).length())
            db.start("new", track, 0, 0, 300)
            assertFalse(db.export(400).getJSONObject(0).has("legacy"))
        }
        app.openOrCreateDatabase(ListeningHistory.NAME, 0, null).use { it.version = 123 }
        ListeningHistory.open(app).use { assertEquals(0, it.export(500).length()) }
        app.openOrCreateDatabase(library, 0, null).use { assertEquals(4, it.version) }
    }

    @Test
    fun startupRemovesLegacyJsonBeforeAnyPlayback() = runBlocking {
        val file = File(app.filesDir, "listening_stats.json").apply { writeText("[{}]") }
        ListeningStatsManager.init(app)
        assertNull(ListeningStatsManager.exportJson())
        assertFalse(file.exists())
    }
}
