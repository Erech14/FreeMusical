package com.example.player

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Process
import androidx.core.database.sqlite.transaction
import com.example.data.Track
import com.example.ui.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class PlaybackEnd {
    COMPLETED, NEXT, PREVIOUS, TRACK_SELECTED, MANUAL_STOP, LIBRARY_RESET, PLAYBACK_ERROR,
    APP_CRASH, ANR, LOW_MEMORY, USER_REQUESTED, PROCESS_INTERRUPTED
}

internal enum class PauseReason { MANUAL, AUDIO_FOCUS_LOSS, TRANSIENT_FOCUS_LOSS, HEADPHONES_DISCONNECTED }

internal data class ProcessExit(val reason: PlaybackEnd, val time: Long, val androidReason: Int? = null)

/** Отдельная БД. Все обращения, включая экспорт и восстановление, идут через очередь статистики. */
internal class ListeningHistory(private val db: SQLiteDatabase) : Closeable {
    override fun close() = db.close()

    fun start(id: String, track: Track, duration: Long, position: Long, time: Long) {
        val values = ContentValues().apply {
            put("id", id)
            put("track_id", track.uriString)
            put("track_title", track.title)
            put("artist", track.artist)
            put("album", track.album)
            put("file_name", track.fileName)
            put("file_size", track.fileSize)
            put("last_modified_ms", track.lastModified)
            put("date_added_ms", track.dateAdded)
            put("duration_ms", duration.takeIf { it > 0 } ?: track.duration.coerceAtLeast(0))
            put("date", SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(time)))
            put("started_at_ms", time)
            put("updated_at_ms", time)
            put("start_position_ms", position)
            put("position_ms", position)
            put("session_id", Logger.sessionId)
            put("pid", Process.myPid())
        }
        db.transaction {
            insertOrThrow("plays", null, values)
            execSQL("DELETE FROM plays WHERE rowid IN (SELECT rowid FROM plays ORDER BY rowid DESC LIMIT -1 OFFSET 500)")
        }
    }

    fun setTags(id: String, tags: Map<String, String>) {
        val values = ContentValues().apply {
            put("label", tags["label"])
            put("tags", JSONObject(tags - "label").toString())
        }
        db.update("plays", values, "id = ?", arrayOf(id))
    }

    fun progress(id: String, position: Long, time: Long) {
        db.execSQL(
            "UPDATE plays SET position_ms = ?, updated_at_ms = ? WHERE id = ? AND ended_at_ms IS NULL",
            arrayOf<Any>(position, time, id)
        )
    }

    fun pause(id: String, position: Long, time: Long, reason: PauseReason) {
        db.transaction {
            progress(id, position, time)
            // Если статистику очистили во время воспроизведения, запись уже удалена.
            execSQL(
                """INSERT INTO pauses (play_id, started_at_ms, position_ms, reason)
                    SELECT id, ?, ?, ? FROM plays WHERE id = ? AND ended_at_ms IS NULL
                    AND NOT EXISTS (SELECT 1 FROM pauses WHERE play_id = ? AND ended_at_ms IS NULL)""",
                arrayOf<Any>(time, position, reason.name, id, id)
            )
        }
    }

    fun resume(id: String, position: Long, time: Long) {
        db.transaction {
            endPause(id, time)
            progress(id, position, time)
        }
    }

    private fun endPause(id: String, time: Long) {
        db.execSQL(
            "UPDATE pauses SET ended_at_ms = ? WHERE play_id = ? AND ended_at_ms IS NULL",
            arrayOf<Any>(time, id)
        )
    }

    fun finish(id: String, position: Long, time: Long, reason: PlaybackEnd, androidReason: Int? = null) {
        db.transaction {
            endPause(id, time)
            execSQL(
                """UPDATE plays SET position_ms = CASE WHEN ? AND duration_ms > 0 THEN duration_ms ELSE ? END,
                    ended_at_ms = ?, end_reason = ?, android_exit_reason = ? WHERE id = ? AND ended_at_ms IS NULL""",
                arrayOf<Any?>(if (reason == PlaybackEnd.COMPLETED) 1 else 0, position, time, reason.name, androidReason, id)
            )
        }
    }

    fun recover(exit: (Int, String, Long) -> ProcessExit?) {
        db.rawQuery("SELECT id, pid, session_id, updated_at_ms, position_ms FROM plays WHERE ended_at_ms IS NULL", null).use {
            while (it.moveToNext()) {
                val lastUpdate = it.getLong(3)
                val result = exit(it.getInt(1), it.getString(2), lastUpdate)
                    ?: ProcessExit(PlaybackEnd.PROCESS_INTERRUPTED, lastUpdate)
                finish(it.getString(0), it.getLong(4), result.time, result.reason, result.androidReason)
            }
        }
    }

    fun clear() {
        db.delete("plays", null, null)
    }

    fun export(now: Long): JSONArray {
        val pauses = mutableMapOf<String, JSONArray>()
        db.rawQuery("SELECT * FROM pauses ORDER BY rowid", null).use { cursor ->
            while (cursor.moveToNext()) {
                val pause = cursor.jsonRow()
                val id = pause.remove("play_id") as String
                pauses.getOrPut(id) { JSONArray() }.put(pause)
            }
        }
        val records = JSONArray()
        db.rawQuery("SELECT * FROM plays ORDER BY rowid", null).use { cursor ->
            while (cursor.moveToNext()) {
                val play = cursor.jsonRow()
                val intervals = pauses[play.getString("id")] ?: JSONArray()
                var paused = 0L
                for (i in 0 until intervals.length()) {
                    val pause = intervals.getJSONObject(i)
                    paused += (pause.optLong("ended_at_ms", now) - pause.getLong("started_at_ms")).coerceAtLeast(0)
                }
                play.put("pauses", intervals)
                play.put("paused_ms", paused)
                play.put("tags", JSONObject(play.getString("tags")))
                val duration = play.getLong("duration_ms")
                val position = play.getLong("position_ms")
                play.put("listening_percentage", if (duration > 0) (100 * position / duration).coerceIn(0, 100) else 0)
                records.put(play)
            }
        }
        return records
    }

    private fun Cursor.jsonRow() = JSONObject().also { row ->
        for (i in 0 until columnCount) {
            when (getType(i)) {
                Cursor.FIELD_TYPE_NULL -> row.put(getColumnName(i), JSONObject.NULL)
                Cursor.FIELD_TYPE_INTEGER -> row.put(getColumnName(i), getLong(i))
                else -> row.put(getColumnName(i), getString(i))
            }
        }
    }

    companion object {
        const val NAME = "listening_history.db"
        private const val VERSION = 1
        private val schema = setOf(
            """CREATE TABLE plays (
                id TEXT PRIMARY KEY NOT NULL, track_id TEXT NOT NULL, track_title TEXT NOT NULL,
                artist TEXT NOT NULL, album TEXT NOT NULL, label TEXT, tags TEXT NOT NULL DEFAULT '{}',
                file_name TEXT NOT NULL, file_size INTEGER NOT NULL, last_modified_ms INTEGER NOT NULL,
                date_added_ms INTEGER NOT NULL, duration_ms INTEGER NOT NULL, date TEXT NOT NULL,
                started_at_ms INTEGER NOT NULL, updated_at_ms INTEGER NOT NULL, ended_at_ms INTEGER,
                start_position_ms INTEGER NOT NULL, position_ms INTEGER NOT NULL, end_reason TEXT,
                pid INTEGER NOT NULL, session_id TEXT NOT NULL, android_exit_reason INTEGER
            )""",
            """CREATE TABLE pauses (
                play_id TEXT NOT NULL REFERENCES plays(id) ON DELETE CASCADE,
                started_at_ms INTEGER NOT NULL, ended_at_ms INTEGER, position_ms INTEGER NOT NULL,
                reason TEXT NOT NULL
            )""",
            "CREATE INDEX pauses_by_play ON pauses(play_id)"
        )

        fun open(context: Context): ListeningHistory {
            val path = context.getDatabasePath(NAME)
            if (path.exists()) {
                val compatible = context.openOrCreateDatabase(NAME, Context.MODE_PRIVATE, null).use { db ->
                    db.version == VERSION && db.rawQuery(
                        "SELECT sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' AND name != 'android_metadata'", null
                    ).use { cursor ->
                        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } == schema
                    }
                }
                if (!compatible) {
                    check(context.deleteDatabase(NAME)) { "Не удалось удалить несовместимую базу истории" }
                }
            }
            val db = context.openOrCreateDatabase(NAME, Context.MODE_PRIVATE, null)
            try {
                db.setForeignKeyConstraintsEnabled(true)
                if (db.version == 0) db.transaction {
                    schema.forEach { execSQL(it) }
                    version = VERSION
                }
                return ListeningHistory(db)
            } catch (e: Exception) {
                db.close()
                throw e
            }
        }
    }
}

internal fun previousExit(context: Context, pid: Int, session: String, lastUpdate: Long): ProcessExit? {
    if (Build.VERSION.SDK_INT >= 30) {
        val info = runCatching {
            context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(null, pid, 1)?.firstOrNull { it.timestamp >= lastUpdate }
        }.getOrNull()
        if (info != null) {
            val reason = when (info.reason) {
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> PlaybackEnd.APP_CRASH
                ApplicationExitInfo.REASON_ANR -> PlaybackEnd.ANR
                ApplicationExitInfo.REASON_LOW_MEMORY -> PlaybackEnd.LOW_MEMORY
                ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> PlaybackEnd.USER_REQUESTED
                else -> PlaybackEnd.PROCESS_INTERRUPTED
            }
            return ProcessExit(reason, info.timestamp, info.reason)
        }
    }
    return Logger.crashTime(session)?.takeIf { it >= lastUpdate }?.let { ProcessExit(PlaybackEnd.APP_CRASH, it) }
}
