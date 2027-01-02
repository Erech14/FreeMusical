package com.example.player.localai

import android.content.Context
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.EmbeddingDao
import com.example.data.IndexStatus
import com.example.data.MusicDatabase
import com.example.data.Track
import com.example.data.TrackEmbedding
import com.example.data.fileFingerprint
import com.example.data.needsAnalysis
import com.example.player.RecommenderManager
import com.example.ui.Logger
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class EmbeddingIndexWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            if (!RecommenderManager.isIndexingEnabled(applicationContext)) return@withContext Result.success()
            if (IndexAnalysis.foregroundActive) return@withContext Result.retry()
            val moreFiles = IndexAnalysis.runBatch(applicationContext) {
                !IndexAnalysis.foregroundActive && RecommenderManager.isIndexingEnabled(applicationContext)
            }
            if (moreFiles && RecommenderManager.isIndexingEnabled(applicationContext)) {
                if (IndexAnalysis.foregroundActive) return@withContext Result.retry()
                IndexJobs.continueAfter(applicationContext, id, inputData.getBoolean(REQUIRES_POWER, false))
            }
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: LinkageError) {
            Logger.error("Недоступен нативный энкодер", error, "LocalAI")
            Result.failure()
        } catch (error: Exception) {
            Logger.error("Фоновая индексация прервана", error, "LocalAI")
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        internal const val REQUIRES_POWER = "requires_power"
    }
}

internal object IndexAnalysis {
    private const val BATCH_WINDOW_MS = 4 * 60_000L
    internal const val WAKE_TIMEOUT_MS = 7 * 60_000L
    private val encoderLock = Mutex()
    @Volatile var foregroundActive = false

    suspend fun runBatch(context: Context, canContinue: () -> Boolean): Boolean = withContext(Dispatchers.IO) {
        encoderLock.withLock {
            if (!canContinue()) return@withLock true
            val db = MusicDatabase.getDatabase(context)
            val tracks = db.trackDao().snapshot()
            val endAt = SystemClock.elapsedRealtime() + BATCH_WINDOW_MS
            val batch = EmbeddingBatch(
                db.embeddingDao(),
                MusicnnEncoder.VERSION,
                { MusicnnEncoder(context) },
                MusicnnEncoder::encode
            ) { error ->
                Logger.warn("Ошибка индексации файла (${error.javaClass.simpleName})", tag = "LocalAI")
            }
            batch.run(tracks) { canContinue() && SystemClock.elapsedRealtime() < endAt }
        }
    }
}

internal class EmbeddingBatch<Encoder : Closeable>(
    private val dao: EmbeddingDao,
    private val version: String,
    private val openEncoder: () -> Encoder,
    private val encode: suspend Encoder.(Track) -> FloatArray,
    private val reportError: (Exception) -> Unit
) {
    suspend fun run(tracks: List<Track>, canContinue: () -> Boolean): Boolean {
        val queue = tracks.chunked(400).flatMap { batch ->
            val cached = dao.load(batch.map { it.uriString }).associateBy { it.uriString }
            batch.filter { track -> cached[track.uriString].needsAnalysis(track, version) }
        }
        if (queue.isEmpty()) return false
        if (!canContinue()) return true
        openEncoder().use { encoder ->
            for (track in queue) {
                currentCoroutineContext().ensureActive()
                if (!canContinue()) return true
                val pending = TrackEmbedding(track.uriString, track.fileFingerprint(), version)
                val result = try {
                    val vector = withTimeoutOrNull(120_000L) { encoder.encode(track) }
                    if (vector == null) pending.copy(indexStatus = IndexStatus.FAILED)
                    else pending.ready(vector)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    reportError(error)
                    pending.copy(indexStatus = IndexStatus.FAILED)
                }
                currentCoroutineContext().ensureActive()
                // Очередь устарела. Следующий пакет заново прочитает текущую библиотеку.
                if (!dao.saveIfCurrent(result)) return true
            }
        }
        return false
    }
}
