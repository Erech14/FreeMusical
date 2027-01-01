package com.example.player

import android.content.Context
import android.os.SystemClock
import com.example.data.Track
import com.example.ui.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** События датируются в плеере, а записываются по порядку вне главного потока. */
internal object ListeningStatsManager {
    private const val CHECKPOINT_MS = 5_000L
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val metadata = Dispatchers.IO.limitedParallelism(1)
    private lateinit var context: Context
    private var history: ListeningHistory? = null
    private var lastSave = 0L
    private var pending: Sample? = null

    private data class Sample(val id: String, val position: Long, val time: Long)

    fun init(app: Context) {
        val application = app.applicationContext
        scope.launch {
            if (::context.isInitialized && context === application) return@launch
            history?.close()
            history = null
            pending = null
            context = application
            try {
                val legacy = File(context.filesDir, "listening_stats.json")
                if (legacy.exists() && !legacy.delete()) {
                    Logger.warn("Не удалось удалить старую историю", tag = "Stats")
                }
                database()
            } catch (e: Exception) {
                Logger.error("Не удалось открыть историю", e, "Stats")
            }
        }
    }

    private fun database(): ListeningHistory = history ?: ListeningHistory.open(context).also { db ->
        try {
            db.recover { pid, session, time -> previousExit(context, pid, session, time) }
            history = db
        } catch (e: Exception) {
            db.close()
            throw e
        }
    }

    private fun record(event: ListeningHistory.(Long) -> Unit) {
        val time = System.currentTimeMillis()
        scope.launch {
            try {
                database().event(time)
            } catch (e: Exception) {
                Logger.error("Не удалось записать историю", e, "Stats")
            }
        }
    }

    fun started(id: String, track: Track, duration: Long, position: Long) = record { time ->
        start(id, track, duration, position, time)
        lastSave = SystemClock.elapsedRealtime()
        val app = context
        // Медленный SAF не должен задерживать фиксацию пауз и конца трека.
        scope.launch(metadata) {
            val tags = readTrackTags(app, track)
            if (tags.isNotEmpty()) record { setTags(id, tags) }
        }
    }

    fun progressUpdated(id: String, position: Long, seek: Boolean = false) {
        val elapsed = SystemClock.elapsedRealtime()
        record { time ->
            pending = Sample(id, position, time)
            if (seek || elapsed - lastSave >= CHECKPOINT_MS) {
                flush()
                lastSave = elapsed
            }
        }
    }

    private fun ListeningHistory.flush() {
        pending?.let { progress(it.id, it.position, it.time) }
        pending = null
    }

    fun paused(id: String, position: Long, reason: PauseReason) = record { time ->
        pending = null
        pause(id, position, time, reason)
    }

    fun resumed(id: String, position: Long) = record { time ->
        resume(id, position, time)
    }

    fun ended(id: String, position: Long, reason: PlaybackEnd) = record { time ->
        pending = null
        finish(id, position, time, reason)
    }

    suspend fun exportJson(): String? = withContext(io) {
        val db = database()
        db.flush()
        db.export(System.currentTimeMillis()).takeIf { it.length() > 0 }?.toString(2)
    }

    suspend fun clearStats() = withContext(io) {
        pending = null
        database().clear()
    }
}
