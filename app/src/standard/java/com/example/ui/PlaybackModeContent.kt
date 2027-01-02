package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.data.Track
import com.example.player.MusicViewModel
import com.example.ui.theme.GlassPalette

@Suppress("UNUSED_PARAMETER")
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
    Box(Modifier.fillMaxSize().background(glass.bgTop), content = content)
}
