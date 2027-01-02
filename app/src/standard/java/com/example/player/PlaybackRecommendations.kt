package com.example.player

import android.content.Context
import androidx.activity.ComponentActivity
import com.example.data.Track
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@Suppress("UNUSED_PARAMETER")
internal object PlaybackRecommendations {
    private val inactive = MutableStateFlow(false).asStateFlow()
    val aiModeEnabled = inactive
    val sessionActive = inactive
    val fallbackActive = inactive

    fun init(context: Context) = Unit
    fun observeActivity(activity: ComponentActivity) = Unit
    fun isSessionActive() = false
    fun setAiModeEnabled(enabled: Boolean) = Unit
    fun startSession() = Unit
    fun stopSession() = Unit
    fun reset() = Unit
    fun markFallback(value: Boolean) = Unit
    fun updateLibrary(context: Context, tracks: List<Track>, enabled: Boolean) = Unit
    fun isAvailable(track: Track) = false
    fun unavailable(uri: String) = Unit
    fun retryUnavailable() = Unit
    fun tick(track: Track?, position: Long) = Unit
    fun started(uuid: String, track: Track, choice: PlaybackSelection?) = Unit
    fun advance(uuid: String?, track: Track?, end: PlaybackEnd?, position: Long): Deferred<PlaybackSelection?>? = null
}
