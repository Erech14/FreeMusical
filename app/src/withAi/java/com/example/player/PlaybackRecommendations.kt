package com.example.player

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.Track
import com.example.player.localai.Choice
import com.example.player.localai.EmbeddingIndex
import com.example.player.localai.EmbeddingIndexService
import com.example.ui.Logger
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import music.ai.v4.RLRecommender.Outcome

internal object PlaybackRecommendations {
    private val ticks = MutableStateFlow<PlaybackTick?>(null)

    val aiModeEnabled = RecommenderManager.aiModeEnabled
    val sessionActive = RecommenderManager.sessionActive
    val fallbackActive = RecommenderManager.fallbackActive

    fun init(context: Context) {
        try {
            RecommenderManager.init(context)
        } catch (error: Exception) {
            Logger.error("Не удалось инициализировать AI-рекомендатель", error, "App")
        }
    }

    fun observeActivity(activity: ComponentActivity) {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                EmbeddingIndex.foregroundRequest.filterNotNull().collect { requiresPower ->
                    EmbeddingIndexService.start(activity, requiresPower)
                }
            }
        }
    }

    fun isSessionActive() = RecommenderManager.isAiSessionActive()
    fun setAiModeEnabled(enabled: Boolean) = RecommenderManager.setAiModeEnabled(enabled)
    fun startSession() = RecommenderManager.startSession()
    fun stopSession() = RecommenderManager.stopSession()
    fun reset() = RecommenderManager.reset()
    fun markFallback(value: Boolean) = RecommenderManager.markFallback(value)

    fun updateLibrary(context: Context, tracks: List<Track>, enabled: Boolean) =
        EmbeddingIndex.update(context, tracks, enabled)

    fun isAvailable(track: Track) = EmbeddingIndex.entries.value[track.uriString]?.track == track
    fun unavailable(uri: String) = EmbeddingIndex.unavailable(uri)
    fun retryUnavailable() = EmbeddingIndex.retryUnavailable()

    fun tick(track: Track?, position: Long) {
        ticks.value = track?.let { PlaybackTick(it, position, System.nanoTime()) }
    }

    fun beatWindows(context: Context, track: Track) = playbackBeats(context, track, ticks)

    fun started(uuid: String, track: Track, choice: PlaybackSelection?) =
        RecommenderManager.started(uuid, track, choice as? Choice)

    fun advance(uuid: String?, track: Track?, end: PlaybackEnd?, position: Long): Deferred<PlaybackSelection?>? {
        val outcome = when (end) {
            PlaybackEnd.COMPLETED -> Outcome.COMPLETED
            PlaybackEnd.NEXT -> Outcome.SKIPPED
            else -> null
        }
        return RecommenderManager.advance(uuid, track, outcome, position)
    }
}
