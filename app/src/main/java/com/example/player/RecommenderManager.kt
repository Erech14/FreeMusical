package com.example.player

import android.content.Context
import android.content.SharedPreferences
import com.example.data.Track
import com.example.player.localai.Choice
import com.example.player.localai.EmbeddingIndex
import com.example.player.localai.MusicnnEncoder
import com.example.player.localai.PlaybackFeedbackTracker
import com.example.ui.Logger
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import music.ai.v4.AndroidRLMusic
import music.ai.v4.RLRecommender as RL

object RecommenderManager {
    private const val ENABLED = "local_ai_enabled"
    private const val SESSION = "local_ai_session"
    private val enabled = MutableStateFlow(false)
    private val active = MutableStateFlow(false)
    private val fallback = MutableStateFlow(false)
    val aiModeEnabled = enabled.asStateFlow()
    val sessionActive = active.asStateFlow()
    val fallbackActive = fallback.asStateFlow()
    private lateinit var prefs: SharedPreferences
    private lateinit var store: AndroidRLMusic
    private var tracker: PlaybackFeedbackTracker? = null
    private val worker = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher())

    fun init(context: Context) {
        prefs = context.getSharedPreferences("music_player_prefs", Context.MODE_PRIVATE)
        enabled.value = isIndexingEnabled(context)
        active.value = enabled.value && prefs.getBoolean(SESSION, false)
        prefs.edit().remove("recommender_token").remove("recommender_base_url")
            .remove("recommender_token_valid").remove("recommender_history").remove("ai_mode_enabled").apply()
        store = AndroidRLMusic(context, MusicnnEncoder.DIMENSION, MusicnnEncoder.VERSION, 31414L)
        tracker = null
    }

    internal fun isIndexingEnabled(context: Context): Boolean =
        context.getSharedPreferences("music_player_prefs", Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setAiModeEnabled(value: Boolean) {
        if (!value) stopSession()
        prefs.edit().putBoolean(ENABLED, value).apply()
        enabled.value = value
        if (!value) worker.async { tracker = null }
    }

    fun isAiSessionActive() = active.value

    fun startSession() {
        if (!enabled.value) return
        prefs.edit().putBoolean(SESSION, true).apply()
        active.value = true
    }

    fun stopSession() {
        if (active.value) prefs.edit().putBoolean(SESSION, false).apply()
        active.value = false
        fallback.value = false
    }

    internal fun markFallback(value: Boolean) { fallback.value = value }

    private fun <Result> submit(action: () -> Result): Deferred<Result?> = worker.async {
        try {
            action()
        } catch (error: Exception) {
            tracker = null
            Logger.error("Ошибка локального подбора", error, "LocalAI")
            null
        }
    }

    private fun prepared(): PlaybackFeedbackTracker {
        val current = tracker ?: PlaybackFeedbackTracker(store).also { tracker = it }
        current.prepare(EmbeddingIndex.entries.value)
        return current
    }

    internal fun started(uuid: String, track: Track, choice: Choice?) {
        if (!enabled.value) return
        val time = RL.TimeFeatures.now()
        submit { prepared().started(uuid, track, choice, time) }
    }

    internal fun advance(uuid: String?, track: Track?, outcome: RL.Outcome?, position: Long): Deferred<Choice?>? {
        val recommend = active.value
        if (!enabled.value || (!recommend && uuid == null)) return null
        return submit { prepared().advance(uuid, track, outcome, position, recommend) }
    }

    internal fun reset() {
        submit {
            tracker = null
            store.reset()
            fallback.value = false
        }
    }
}
