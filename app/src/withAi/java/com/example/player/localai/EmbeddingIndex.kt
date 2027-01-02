package com.example.player.localai

import android.content.Context
import android.os.BatteryManager
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.example.data.MusicDatabase
import com.example.data.Track
import com.example.data.fileFingerprint
import com.example.data.needsAnalysis
import com.example.ui.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class IndexedTrack(val track: Track, val embedding: FloatArray)

data class IndexProgress(
    val total: Int = 0,
    val ready: Int = 0,
    val failed: Int = 0,
    val waitingForPower: Boolean = false
)

object EmbeddingIndex {
    private class Library(val context: Context, val tracks: List<Track>, val enabled: Boolean) {
        val unavailable = MutableStateFlow<Set<String>>(emptySet())
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val library = MutableStateFlow<Library?>(null)
    private val catalog = MutableStateFlow<Map<String, IndexedTrack>>(emptyMap())
    private val status = MutableStateFlow(IndexProgress())
    private val foregroundPowerRequirement = MutableStateFlow<Boolean?>(null)
    val entries = catalog.asStateFlow()
    val progress = status.asStateFlow()
    internal val foregroundRequest = foregroundPowerRequirement.asStateFlow()

    init {
        scope.launch {
            var previous: Library? = null
            library.filterNotNull().collectLatest { selected ->
                val changed = previous?.let { old ->
                    !old.enabled || old.tracks.fingerprints() != selected.tracks.fingerprints()
                } == true
                previous = selected
                try {
                    val active = selected.enabled && selected.tracks.isNotEmpty()
                    if (changed || !active) EmbeddingIndexService.stop(selected.context)
                    if (active) observe(selected, changed)
                    else IndexJobs.cancel(selected.context)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.error("Не удалось запланировать индексацию", error, "LocalAI")
                }
            }
        }
    }

    @Synchronized
    fun update(context: Context, tracks: List<Track>, enabled: Boolean) {
        val previous = library.value
        if (previous?.enabled == enabled && previous.tracks == tracks) return
        catalog.value = emptyMap()
        status.value = IndexProgress()
        foregroundPowerRequirement.value = null
        library.value = Library(context.applicationContext, tracks, enabled)
    }

    fun forceIndexing() {
        val selected = library.value ?: return
        if (!selected.enabled || !status.value.waitingForPower) return
        EmbeddingIndexService.start(selected.context, requiresPower = false)
        scope.launch {
            try {
                IndexJobs.schedule(selected.context, requiresPower = false, replace = true) {
                    library.value == selected
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.error("Не удалось запустить индексацию от батареи", error, "LocalAI")
            }
        }
    }

    // Ошибка MediaPlayer не подтверждает удаление файла. До пересканирования
    // исключаем трек только из подбора, не меняя сохранённый вектор.
    @Synchronized
    fun unavailable(uri: String) {
        val selected = library.value ?: return
        if (uri !in catalog.value) return
        selected.unavailable.update { it + uri }
        catalog.update { it - uri }
    }

    fun retryUnavailable() {
        library.value?.unavailable?.value = emptySet()
    }

    private suspend fun observe(selected: Library, replace: Boolean) {
        val dao = MusicDatabase.getDatabase(selected.context).embeddingDao()
        val cached = dao.observeLibrary()
        val version = MusicnnEncoder.VERSION
        if (replace) dao.clearLibraryFailures()
        val current = cached.first().associateBy { it.uriString }
        val pending = selected.tracks.count { track ->
            current[track.uriString].needsAnalysis(track, version)
        }
        if (pending > 0) {
            IndexJobs.schedule(selected.context, requiresPower = pending >= LARGE_QUEUE, replace = replace) {
                library.value == selected
            }
        } else if (replace) {
            IndexJobs.cancel(selected.context)
        }

        combine(cached, IndexJobs.observe(selected.context), selected.unavailable) { rows, work, excluded ->
            Triple(rows, work, excluded)
        }.collect { (rows, work, excluded) ->
            val byUri = rows.associateBy { it.uriString }
            val previous = catalog.value
            var failed = 0
            val ready = buildMap {
                for (track in selected.tracks) {
                    val row = byUri[track.uriString] ?: continue
                    val vector = row.readFor(track, version)
                    if (track.uriString in excluded) {
                        failed++
                    } else if (vector != null) {
                        val old = previous[track.uriString]
                        put(track.uriString, if (old?.track == track && old.embedding.contentEquals(vector)) old
                            else IndexedTrack(track, vector))
                    } else if (!row.needsAnalysis(track, version)) {
                        failed++
                    }
                }
            }
            val activeWork = work.firstOrNull { it.state == WorkInfo.State.RUNNING }
                ?: work.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
            val requiresPower = activeWork?.tags?.contains(IndexJobs.POWER_TAG)
            val waiting = requiresPower == true &&
                selected.context.getSystemService(BatteryManager::class.java)?.isCharging != true
            if (work.all { it.state.isFinished } && work.any { it.state == WorkInfo.State.FAILED }) {
                failed = selected.tracks.size - ready.size
            }
            synchronized(this) {
                if (library.value !== selected || excluded != selected.unavailable.value) return@collect
                catalog.value = ready
                status.value = IndexProgress(selected.tracks.size, ready.size, failed, waiting)
                foregroundPowerRequirement.value =
                    requiresPower.takeIf { !waiting && ready.size + failed < selected.tracks.size }
            }
        }
    }

    private fun List<Track>.fingerprints() = associate { it.uriString to it.fileFingerprint() }
}

internal const val LARGE_QUEUE = 100

internal object IndexJobs {
    const val NAME = "music-embedding-index"
    const val POWER_TAG = "music-embedding-index-charging"
    private val lock = Mutex()

    fun observe(context: Context) = manager(context).getWorkInfosForUniqueWorkFlow(NAME)

    suspend fun schedule(context: Context, requiresPower: Boolean, replace: Boolean, isCurrent: () -> Boolean) {
        lock.withLock {
            if (!isCurrent()) return
            manager(context).enqueueUniqueWork(
                NAME,
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request(requiresPower)
            ).await()
        }
    }

    suspend fun cancel(context: Context) {
        lock.withLock { manager(context).cancelUniqueWork(NAME).await() }
    }

    suspend fun continueAfter(context: Context, workerId: UUID, requiresPower: Boolean) {
        lock.withLock {
            val workManager = manager(context)
            if (workManager.getWorkInfoByIdFlow(workerId).first()?.state != WorkInfo.State.RUNNING) return
            workManager.enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND, request(requiresPower)).await()
        }
    }

    private fun manager(context: Context) = WorkManager.getInstance(context)

    private fun request(requiresPower: Boolean) = OneTimeWorkRequestBuilder<EmbeddingIndexWorker>()
        .setInputData(workDataOf(EmbeddingIndexWorker.REQUIRES_POWER to requiresPower))
        .setConstraints(Constraints.Builder().setRequiresCharging(requiresPower).build())
        .apply { if (requiresPower) addTag(POWER_TAG) }
        .build()
}
