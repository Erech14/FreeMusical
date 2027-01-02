package com.example.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Track
import com.example.player.MusicViewModel
import com.example.player.PlaybackRecommendations
import com.example.player.localai.EmbeddingIndex
import com.example.ui.components.AiListeningScreen
import com.example.ui.components.ListeningModeTransition
import com.example.ui.components.aiFallbackLabel
import com.example.ui.theme.GlassPalette
import com.example.util.rememberSmartCover
import kotlinx.coroutines.flow.emptyFlow

@Composable
internal fun PlaybackModeContent(
    visible: Boolean,
    viewModel: MusicViewModel,
    currentTrack: Track?,
    isPlaying: Boolean,
    duration: Long,
    hasTracks: Boolean,
    isShuffleEnabled: Boolean,
    mediaError: String?,
    glass: GlassPalette,
    language: String,
    onCollapse: () -> Unit,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current.applicationContext
    ListeningModeTransition(visible, glass, aiPlayer = { artMotion ->
        val fallback by viewModel.isAiFallbackActive.collectAsStateWithLifecycle()
        val progress = EmbeddingIndex.progress.collectAsStateWithLifecycle()
        val noReadyTracks by remember(progress) { derivedStateOf { progress.value.ready == 0 } }
        AiListeningScreen(
            track = currentTrack,
            artwork = rememberSmartCover(currentTrack, detailed = true),
            isPlaying = isPlaying,
            position = viewModel.currentPosition,
            beats = remember(viewModel, currentTrack) {
                currentTrack?.let { PlaybackRecommendations.beatWindows(context, it) } ?: emptyFlow()
            },
            duration = duration,
            hasTracks = hasTracks,
            fallback = if (fallback || noReadyTracks) aiFallbackLabel(language, isShuffleEnabled) else null,
            error = mediaError,
            glass = glass,
            language = language,
            onPlayPause = viewModel::togglePlayPause,
            onNext = viewModel::playNext,
            onCollapse = onCollapse,
            modifier = modifier,
            artMotion = artMotion
        )
    }, library = content)
}
