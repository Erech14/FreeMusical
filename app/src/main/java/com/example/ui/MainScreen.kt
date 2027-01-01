package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Track
import com.example.data.formatDuration
import com.example.player.MusicViewModel
import com.example.player.PlaybackService
import com.example.player.localai.EmbeddingIndex
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.util.SmartImageLoader
import com.example.util.rememberSmartCover
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MusicViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val language by viewModel.appLanguage.collectAsStateWithLifecycle()
    val appTheme by viewModel.appTheme.collectAsStateWithLifecycle()
    val isDark = when (appTheme) {
        0 -> true
        1 -> false
        else -> isSystemInDarkTheme()
    }
    val selectedFolderUri by viewModel.selectedFolderUri.collectAsStateWithLifecycle()
    val tracks by viewModel.tracksState.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val startup by viewModel.startup.collectAsStateWithLifecycle()
    val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val duration by viewModel.duration.collectAsStateWithLifecycle()
    val isShuffleEnabled by viewModel.isShuffleEnabled.collectAsStateWithLifecycle()
    val aiModeEnabled by viewModel.aiModeEnabled.collectAsStateWithLifecycle()
    val sessionActive by viewModel.isAiSessionActive.collectAsStateWithLifecycle()
    val isAiSessionActive = aiModeEnabled && sessionActive
    val focusManager = LocalFocusManager.current
    val mediaError by viewModel.mediaError.collectAsStateWithLifecycle()
    // Единая палитра «Tidal Prism» для всех ручных стеклянных поверхностей.
    val glass = glassPalette(isDark)
    val reduceMotion = LocalGlassAccessibility.current.reduceMotion
    val contentColor = glass.textPrimary
    val mutedColor = glass.textSecondary
    val accentColor = glass.accent
    val dialogFieldColor = glass.inputFill
    val dialogHintColor = glass.textMuted
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val defaultPlaylistId by viewModel.defaultPlaylistId.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var settingsSubmenuOpen by remember { mutableStateOf(false) }
    // Height of the floating mini-player/navigation capsule. Content paddings are
    // derived from it instead of a hardcoded 160dp that broke with big fonts or
    // three-button navigation.
    var bottomBarHeightPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val keyboardOpen = WindowInsets.ime.getBottom(density) > 0
    val showFloatingChrome = !settingsSubmenuOpen && selectedFolderUri != null && !keyboardOpen
    val bottomContentPadding = if (showFloatingChrome) {
        with(density) { bottomBarHeightPx.toDp() } + 16.dp
    } else {
        0.dp
    }
    var showExitConfirmation by remember { mutableStateOf(false) }
    var playlistToDeleteId by remember { mutableStateOf<String?>(null) }
    // Onboarding wizard: auto-shown until completed by the user, re-openable from Settings.
    val onboardingCompleted by viewModel.onboardingCompleted.collectAsStateWithLifecycle()
    var showOnboardingManually by remember { mutableStateOf(false) }
    val showOnboarding = !onboardingCompleted || showOnboardingManually
    var aiCollapsed by rememberSaveable(isAiSessionActive) { mutableStateOf(false) }
    val showAiPlayer = isAiSessionActive && !aiCollapsed && selectedFolderUri != null && !showOnboarding
    // Interactive on-screen manual (coach marks): live map of element -> bounds on screen.
    val coachTargets = remember { mutableStateMapOf<String, Rect>() }
    val coachTourCompleted by viewModel.coachTourCompleted.collectAsStateWithLifecycle()
    var showCoachTour by remember { mutableStateOf(false) }
    // Auto-run the manual once, right after the library is set up for the first time.
    val starting = startup != null && selectedFolderUri != null && !showOnboarding
    val waitingForTracks = isScanning && tracks.isEmpty()
    LaunchedEffect(onboardingCompleted, selectedFolderUri, coachTourCompleted, starting, waitingForTracks, showAiPlayer) {
        if (!showAiPlayer && !starting && !waitingForTracks && onboardingCompleted && selectedFolderUri != null && !coachTourCompleted) {
            showCoachTour = true
        }
    }
    var searchQuery by rememberSaveable(selectedFolderUri) { mutableStateOf("") }
    // Debounce filtering so a large library is not re-filtered on every keystroke
    var debouncedSearchQuery by remember(selectedFolderUri) { mutableStateOf(searchQuery) }
    LaunchedEffect(searchQuery) {
        delay(200)
        debouncedSearchQuery = searchQuery
    }
    var isPlayerDetailedOpened by rememberSaveable { mutableStateOf(false) }
    // Состояние скролла списка живёт на уровне экрана, чтобы не сбрасываться
    // при переключении вкладок (AnimatedContent пересоздаёт содержимое вкладки).
    val homeListState = key(selectedFolderUri, debouncedSearchQuery) { rememberLazyListState() }
    // Back navigation: close overlays first, then return to the Home tab. The app
    // itself is only closed after explicit confirmation.
    BackHandler {
        when {
            starting -> viewModel.dismissStartup()
            showOnboarding && showOnboardingManually -> showOnboardingManually = false
            showOnboarding -> showExitConfirmation = true
            showAiPlayer -> aiCollapsed = true
            showCoachTour -> {
                showCoachTour = false
                viewModel.setCoachTourCompleted(true)
            }
            isPlayerDetailedOpened -> isPlayerDetailedOpened = false
            selectedTab != 0 -> selectedTab = 0
            else -> showExitConfirmation = true
        }
    }
    LaunchedEffect(selectedTab) {
        if (selectedTab !in 0..2) {
            selectedTab = 0
            return@LaunchedEffect
        }
        Logger.debug("Открыта вкладка #$selectedTab", tag = "UI")
        if (selectedTab != 2) {
            settingsSubmenuOpen = false
        }
    }
    LaunchedEffect(isPlayerDetailedOpened) {
        Logger.debug("Полноэкранный плеер: ${if (isPlayerDetailedOpened) "открыт" else "закрыт"}", tag = "UI")
    }
    var showPlaylistNameDialog by remember { mutableStateOf(false) }
    var pendingPlaylistUri by remember { mutableStateOf<Uri?>(null) }
    var newPlaylistName by remember { mutableStateOf("") }
    
    val playlistCreatorLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val takeFlags: Int = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (e: Exception) {
                Logger.warn("Не удалось получить доступ к папке плейлиста: ${e.message}", tag = "Playlist")
            }
            
            pendingPlaylistUri = uri
            showPlaylistNameDialog = true
        }
    }
    // Launcher for general directory picker
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            Logger.info("Пользователь выбрал папку: $uri", tag = "UI")
            viewModel.selectFolder(uri)
        } else {
            Logger.warn("Выбор папки отменён", tag = "UI")
        }
    }
    // Identify if current folder is the main playlist
    val isCurrentMainPlaylist = remember(playlists, selectedFolderUri) {
        playlists.any { it.isMain && it.uri == selectedFolderUri }
    }
    if (showPlaylistNameDialog) {
        AlertDialog(
            onDismissRequest = {
                showPlaylistNameDialog = false
                pendingPlaylistUri = null
            },
            confirmButton = {
                TextButton(
                    enabled = newPlaylistName.isNotBlank() && pendingPlaylistUri != null,
                    onClick = {
                        pendingPlaylistUri?.let { viewModel.addPlaylist(newPlaylistName.trim(), it) }
                        showPlaylistNameDialog = false
                        pendingPlaylistUri = null
                    }
                ) {
                    Text(Strings.get("create", language), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPlaylistNameDialog = false
                    pendingPlaylistUri = null
                }) {
                    Text(Strings.get("cancel", language), color = mutedColor, fontSize = 16.sp)
                }
            },
            modifier = Modifier.glassDialog(glass),
            containerColor = Color.Transparent,
            shape = RoundedCornerShape(28.dp),
            title = { Text(Strings.get("playlist_name", language), color = contentColor, fontWeight = FontWeight.Bold) },
            text = {
                TextField(
                    value = newPlaylistName,
                    singleLine = true,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text(Strings.get("enter_name", language), color = dialogHintColor) },
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = contentColor,
                        unfocusedTextColor = contentColor,
                        focusedContainerColor = dialogFieldColor,
                        unfocusedContainerColor = dialogFieldColor,
                        focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                        unfocusedIndicatorColor = Color.Transparent
                    )
                )
            },
        )
    }
    if (playlistToDeleteId != null) {
        AlertDialog(
            onDismissRequest = { playlistToDeleteId = null },
            modifier = Modifier.glassDialog(glass),
            containerColor = Color.Transparent,
            shape = RoundedCornerShape(28.dp),
            title = { Text(Strings.get("playlist_delete_title", language), color = contentColor, fontWeight = FontWeight.Bold) },
            text = { Text(Strings.get("playlist_delete_text", language), color = mutedColor) },
            confirmButton = {
                TextButton(
                    onClick = {
                        playlistToDeleteId?.let { viewModel.deletePlaylist(it) }
                        playlistToDeleteId = null
                    }
                ) {
                    Text(Strings.get("delete", language), color = glass.danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { playlistToDeleteId = null }) {
                    Text(Strings.get("cancel", language), color = mutedColor)
                }
            }
        )
    }
    if (showExitConfirmation) {
        ExitConfirmationDialog(
            language = language,
            isDark = isDark,
            onDismiss = { showExitConfirmation = false },
            onConfirm = {
                showExitConfirmation = false
                viewModel.stopPlayback()
                context.stopService(android.content.Intent(context, PlaybackService::class.java))
                (context as? android.app.Activity)?.finishAffinity()
            }
        )
    }
    if (starting) {
        LibraryLoadingScreen(checkNotNull(startup), language, glass, modifier)
        return
    }
    val libraryOpen = selectedTab == 0 && selectedFolderUri != null
    val overlayLibrary = libraryOpen && tracks.isNotEmpty()
    ListeningModeTransition(showAiPlayer, glass, aiPlayer = { artMotion ->
        val fallback by viewModel.isAiFallbackActive.collectAsStateWithLifecycle()
        val progress = EmbeddingIndex.progress.collectAsStateWithLifecycle()
        val noReadyTracks by remember(progress) { derivedStateOf { progress.value.ready == 0 } }
        AiListeningScreen(
            track = currentTrack,
            artwork = rememberSmartCover(currentTrack, detailed = true),
            isPlaying = isPlaying,
            position = viewModel.currentPosition,
            beats = remember(viewModel, currentTrack) {
                currentTrack?.let(viewModel::beatWindows) ?: emptyFlow()
            },
            duration = duration,
            hasTracks = tracks.isNotEmpty(),
            fallback = if (fallback || noReadyTracks) aiFallbackLabel(language, isShuffleEnabled) else null,
            error = mediaError,
            glass = glass,
            language = language,
            onPlayPause = viewModel::togglePlayPause,
            onNext = viewModel::playNext,
            onCollapse = { aiCollapsed = true },
            modifier = modifier,
            artMotion = artMotion
        )
    }) {
        val backdrop = rememberLiquidBackdrop(showFloatingChrome || overlayLibrary)
        val tracksUnderHeader by remember(homeListState) {
            derivedStateOf { homeListState.canScrollBackward }
        }
        Scaffold(
            modifier = modifier.fillMaxSize(),
            topBar = {
                if (libraryOpen) {
                    Box(Modifier.fillMaxWidth()) {
                        if (overlayLibrary && tracksUnderHeader) {
                            LibraryHeaderBackdrop(backdrop, glass)
                        }
                        Column(Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
                        )) {
                            mediaError?.let { error ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = error,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(12.dp),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                            LibraryHeader(
                                glass = glass,
                                language = language,
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                onChangeFolder = if (isCurrentMainPlaylist) null else viewModel::changeFolder,
                                isScanning = isScanning,
                                hasTracks = tracks.isNotEmpty(),
                                onRefresh = { selectedFolderUri?.let { viewModel.scanDirectory(Uri.parse(it)) } },
                                aiEnabled = aiModeEnabled,
                                activeMode = when {
                                    currentTrack == null -> null
                                    isAiSessionActive -> PlaybackMode.AI
                                    isShuffleEnabled -> PlaybackMode.SHUFFLE
                                    else -> PlaybackMode.ORDERED
                                },
                                onOrdered = viewModel::playSequential,
                                onShuffle = viewModel::playRandomly,
                                onAi = {
                                    focusManager.clearFocus()
                                    aiCollapsed = false
                                    viewModel.startAiPlayback()
                                },
                                onTarget = { key, bounds -> coachTargets[key] = bounds }
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                    }
                }
            },
            containerColor = Color.Transparent
        ) { innerPadding ->
            // Отступ в начале списка прокручивается вместе с треками.
            // Верхняя и нижняя панели получают один слой без самих контролов.
            val direction = LocalLayoutDirection.current
            val contentInsets = if (overlayLibrary) PaddingValues(
                start = innerPadding.calculateStartPadding(direction),
                end = innerPadding.calculateEndPadding(direction),
                bottom = innerPadding.calculateBottomPadding()
            ) else innerPadding
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .backdropSource(backdrop)
                    .aurora(isDark)
                    .padding(contentInsets)
                    .consumeWindowInsets(contentInsets)
                    .imePadding(),
                color = Color.Transparent
            ) {
                when {
                    selectedFolderUri == null -> {
                        FolderSelectionOnboarding(
                            onSelectFolderClick = { folderPickerLauncher.launch(null) },
                            language = language
                        )
                    }
                    else -> {
                        // Smooth Sliding Telegram Tab Transitions
                        AnimatedContent(
                            targetState = selectedTab,
                            transitionSpec = {
                                // Disable the default size animation: full-screen tabs do not
                                // change size, and animating it causes needless relayout jank.
                                val sizeTransform = SizeTransform(clip = false)
                                val slideSpec = glassSpringSpec<IntOffset>(reduceMotion, 0.9f, 420f)
                                val fadeSpec = glassSpringSpec<Float>(reduceMotion, 1f, 500f)
                                if (targetState > initialState) {
                                    (slideInHorizontally(animationSpec = slideSpec) { width -> width } + fadeIn(animationSpec = fadeSpec))
                                        .togetherWith(slideOutHorizontally(animationSpec = slideSpec) { width -> -width } + fadeOut(animationSpec = fadeSpec))
                                        .using(sizeTransform)
                                } else {
                                    (slideInHorizontally(animationSpec = slideSpec) { width -> -width } + fadeIn(animationSpec = fadeSpec))
                                        .togetherWith(slideOutHorizontally(animationSpec = slideSpec) { width -> width } + fadeOut(animationSpec = fadeSpec))
                                        .using(sizeTransform)
                                }
                            },
                            label = "tab_transition",
                            modifier = Modifier.fillMaxSize()
                        ) { tab ->
                            when (tab) {
                                0 -> {
                                    // ТАБ 0: ГЛАВНАЯ (Tracks list with search)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Transparent)
                                    ) {
                                        if (tracks.isEmpty()) {
                                            Box(
                                                modifier = Modifier.fillMaxSize()
                                                    .padding(bottom = bottomContentPadding),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp)
                                                ) {
                                                    RotatingVinyl(isScanning, Modifier.size(100.dp))
                                                    Spacer(modifier = Modifier.height(16.dp))
                                                    Text(
                                                        text = Strings.get(if (isScanning) "scanning" else "library_empty", language),
                                                        textAlign = TextAlign.Center,
                                                        fontWeight = FontWeight.Bold,
                                                        color = contentColor,
                                                        fontSize = 18.sp
                                                    )
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    if (!isScanning) Text(
                                                        text = Strings.get("add_folder", language),
                                                        color = mutedColor,
                                                        fontSize = 14.sp,
                                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                    )
                                                }
                                            }
                                        } else {
                                            val filteredList = remember(tracks, debouncedSearchQuery) {
                                                if (debouncedSearchQuery.isBlank()) {
                                                    tracks
                                                } else {
                                                    tracks.filter {
                                                        it.fileName.contains(debouncedSearchQuery, ignoreCase = true) ||
                                                                it.title.contains(debouncedSearchQuery, ignoreCase = true) ||
                                                                it.artist.contains(debouncedSearchQuery, ignoreCase = true)
                                                    }
                                                }
                                            }
                                            // Во время флинга разрешён только быстрый путь
                                            // (RAM/диск). Извлечение обложек из аудио ждёт
                                            // остановки списка, чтобы не конкурировать с UI.
                                            val trackListState = homeListState
                                            val coverLoader = remember(context) { SmartImageLoader.getInstance(context) }
                                            LaunchedEffect(trackListState, coverLoader) {
                                                try {
                                                    snapshotFlow { trackListState.isScrollInProgress }
                                                        .collectLatest { coverLoader.setScrolling(it) }
                                                } finally {
                                                    coverLoader.setScrolling(false)
                                                }
                                            }
                                            // Держим обложки готовыми чуть впереди экрана: prefetch
                                            // декодирует их из RAM/диска заранее, поэтому строки
                                            // появляются уже с картинками.
                                            LaunchedEffect(trackListState, filteredList, coverLoader) {
                                                snapshotFlow {
                                                    val info = trackListState.layoutInfo
                                                    val first = info.visibleItemsInfo.firstOrNull()?.index ?: -1
                                                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                                                    first to last
                                                }
                                                    .distinctUntilChanged()
                                                    .collectLatest { (first, last) ->
                                                        if (first >= 0 && last >= first) {
                                                            val from = (first - 4).coerceAtLeast(0)
                                                            val to = (last + 8).coerceAtMost(filteredList.lastIndex)
                                                            if (to >= from) {
                                                                coverLoader.prefetchCovers(filteredList.subList(from, to + 1))
                                                            }
                                                        }
                                                    }
                                            }
                                            LazyColumn(
                                                state = trackListState,
                                                modifier = Modifier.weight(1f),
                                                contentPadding = PaddingValues(
                                                    top = if (overlayLibrary) innerPadding.calculateTopPadding() else 0.dp,
                                                    bottom = bottomContentPadding
                                                )
                                            ) {
                                                if (filteredList.isEmpty()) {
                                                    item {
                                                        Text(
                                                            text = Strings.get("no_tracks_found", language),
                                                            color = mutedColor, textAlign = TextAlign.Center,
                                                            modifier = Modifier.fillMaxWidth().padding(24.dp)
                                                        )
                                                    }
                                                }
                                                items(
                                                    items = filteredList,
                                                    key = { it.uriString },
                                                    contentType = { "track_row" }
                                                ) { track ->
                                                    // Stable callbacks so unchanged rows can be skipped
                                                    // during recomposition instead of being rebuilt.
                                                    val onTrackClick = remember(track) { { viewModel.playTrack(track) } }
                                                    TrackItemRow(
                                                        track = track,
                                                        isCurrent = currentTrack?.uriString == track.uriString,
                                                        isPlaying = isPlaying && currentTrack?.uriString == track.uriString,
                                                        onClick = onTrackClick,
                                                        style = 2, // Lock to Glassmorphism
                                                        language = language
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                1 -> {
                                    // ТАБ 1: ПЛЕЙЛИСТЫ (Playlists screen)
                                    BackHandler { selectedTab = 0 }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 16.dp, vertical = 8.dp)
                                    ) {
                                        GlassActionButton(
                                            text = Strings.get("create_playlist", language),
                                            icon = Icons.Default.Add,
                                            onClick = {
                                                newPlaylistName = ""
                                                playlistCreatorLauncher.launch(null)
                                            },
                                            palette = glass,
                                            primary = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onGloballyPositioned { coachTargets["playlists_add"] = it.boundsInRoot() }
                                        )
                                        Spacer(modifier = Modifier.height(16.dp))
                                        LazyColumn(
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(bottom = bottomContentPadding)
                                        ) {
                                            items(playlists, key = { it.id }) { playlist ->
                                                val isMainPlaylist = playlist.isMain
                                                val isActive = selectedFolderUri == playlist.uri
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 6.dp)
                                                        .solidSurface(
                                                            shape = RoundedCornerShape(24.dp),
                                                            fill = if (isActive) glass.contentCardSelected else glass.contentCard,
                                                            border = if (isActive) glass.accent.copy(alpha = 0.6f) else glass.contentCardBorder
                                                        )
                                                        .glassPress(glowColor = glass.accent)
                                                        .clickable {
                                                            viewModel.selectFolder(Uri.parse(playlist.uri))
                                                            selectedTab = 0 // Transition beautifully back to tracks screen
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(16.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(46.dp)
                                                                .clip(RoundedCornerShape(16.dp))
                                                                .background(
                                                                    if (isActive) glass.accentBrush
                                                                    else Brush.linearGradient(
                                                                        listOf(glass.matteFill, glass.matteFill)
                                                                    )
                                                                ),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Folder,
                                                                contentDescription = null,
                                                                tint = if (isActive) glass.onAccentDark else accentColor,
                                                                modifier = Modifier.size(24.dp)
                                                            )
                                                        }
                                                        Spacer(modifier = Modifier.width(16.dp))
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = playlist.name,
                                                                color = contentColor,
                                                                style = MaterialTheme.typography.titleMedium,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Spacer(modifier = Modifier.height(2.dp))
                                                            Text(
                                                                text = remember(playlist.uri) {
                                                                    val folder = Uri.parse(playlist.uri).lastPathSegment.orEmpty()
                                                                    folder.substringAfter(':').trimEnd('/').substringAfterLast('/')
                                                                        .ifBlank { folder.removeSuffix(":") }
                                                                },
                                                                fontSize = 12.sp,
                                                                lineHeight = 16.sp,
                                                                color = mutedColor,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        
                                                        // Star icon for default playlist
                                                        IconButton(onClick = {
                                                            if (defaultPlaylistId == playlist.id) viewModel.setDefaultPlaylist(null)
                                                            else viewModel.setDefaultPlaylist(playlist.id)
                                                        }) {
                                                            Icon(
                                                                imageVector = if (defaultPlaylistId == playlist.id) Icons.Default.Star else Icons.Outlined.StarOutline,
                                                                contentDescription = Strings.get("default", language),
                                                                tint = if (defaultPlaylistId == playlist.id) glass.amber else mutedColor,
                                                                modifier = Modifier.size(24.dp)
                                                            )
                                                        }
                                                        // HIDE delete button completely on the Playlists Tab for "Главный" / "Main" playlist
                                                        if (!isMainPlaylist) {
                                                            IconButton(onClick = { playlistToDeleteId = playlist.id }) {
                                                                Icon(
                                                                    imageVector = Icons.Default.Delete,
                                                                    contentDescription = Strings.get("delete", language),
                                                                    tint = glass.danger,
                                                                    modifier = Modifier.size(24.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    // ТАБ 2: НАСТРОЙКИ (Settings screen)
                                    SettingsScreen(
                                        viewModel = viewModel,
                                        language = language,
                                        isDark = isDark,
                                        coachTargets = coachTargets,
                                        onOpenPlaylists = { selectedTab = 1 },
                                        onOpenManual = { showCoachTour = true },
                                        onOpenOnboarding = { showOnboardingManually = true },
                                        onSubmenuOpenChanged = { settingsSubmenuOpen = it },
                                        onBackToHome = { selectedTab = 0 },
                                        bottomContentPadding = bottomContentPadding
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showFloatingChrome) {
            GlassDock(
                modifier = Modifier.align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                    ))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .onSizeChanged { bottomBarHeightPx = it.height },
                backdrop = backdrop,
                glass = glass,
                language = language,
                selectedTab = selectedTab,
                onSelect = { selectedTab = it },
                onNavBounds = { coachTargets["nav_bar"] = it },
                track = currentTrack,
                isPlaying = isPlaying,
                position = viewModel.currentPosition,
                duration = duration,
                onPlayPause = { viewModel.togglePlayPause() },
                aiActive = isAiSessionActive,
                onStop = viewModel::stopPlayback,
                onExpand = {
                    if (isAiSessionActive) aiCollapsed = false
                    else isPlayerDetailedOpened = true
                }
            )
        }

        AnimatedVisibility(
            visible = showOnboarding,
            enter = fadeIn(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 420f)),
            exit = fadeOut(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 500f))
        ) {
            OnboardingScreen(
                language = language,
                isDark = isDark,
                onBackRequest = {
                    if (showOnboardingManually) showOnboardingManually = false else showExitConfirmation = true
                },
                onFinish = {
                    showOnboardingManually = false
                    viewModel.setOnboardingCompleted(true)
                }
            )
        }
        // Interactive on-screen manual: dims the screen, spotlights one element at a time.
        AnimatedVisibility(
            visible = showCoachTour,
            enter = fadeIn(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 420f)),
            exit = fadeOut(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 500f))
        ) {
            CoachMarkTour(
                targets = coachTargets,
                language = language,
                isDark = isDark,
                onSelectTab = { selectedTab = it },
                onFinish = {
                    showCoachTour = false
                    viewModel.setCoachTourCompleted(true)
                }
            )
        }
        // Cheap dim scrim that fades in with the player (replaces the old full-screen blur)
        AnimatedVisibility(
            visible = isPlayerDetailedOpened,
            enter = fadeIn(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 420f)),
            exit = fadeOut(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 500f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
            )
        }
        // Expanded full-screen sliding vinyl turntable player sheet
        AnimatedVisibility(
            visible = isPlayerDetailedOpened,
            enter = slideInVertically(
                animationSpec = glassSpringSpec<IntOffset>(reduceMotion, 0.9f, 380f),
                initialOffsetY = { it }
            ) + fadeIn(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 420f)),
            exit = slideOutVertically(
                animationSpec = glassSpringSpec<IntOffset>(reduceMotion, 1f, 460f),
                targetOffsetY = { it }
            ) + fadeOut(animationSpec = glassSpringSpec<Float>(reduceMotion, 1f, 500f))
        ) {
            BackHandler { isPlayerDetailedOpened = false }
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(glass.bgTop, glass.bgBottom)))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            ) {
                val art = rememberSmartCover(currentTrack, detailed = true)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Slide-down handle header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .height(56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(
                            onClick = { isPlayerDetailedOpened = false },
                            modifier = Modifier
                                .size(48.dp)
                                .glassSurface(CircleShape, glass, emphasis = 1.15f)
                                .glassPress(glowColor = glass.accent)
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = Strings.get("collapse_player", language),
                                tint = contentColor,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Text(
                            text = Strings.get("now_playing", language),
                            color = contentColor,
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconToggleButton(
                            checked = isShuffleEnabled,
                            onCheckedChange = { viewModel.toggleShuffle() },
                            modifier = Modifier.size(48.dp)
                                .glassSurface(CircleShape, glass, accentTint = if (isShuffleEnabled) glass.cyan else glass.iris)
                                .glassPress(glowColor = glass.accent)
                                .testTag("shuffle_button")
                        ) {
                            Icon(Icons.Default.Shuffle, Strings.get("shuffle_mode", language),
                                tint = if (isShuffleEnabled) glass.accent else glass.textSecondary)
                        }
                    }
                    // detailed Turntable component, растянутый на весь экран
                    PlaybackTurntableDeck(
                        currentTrack = currentTrack,
                        isPlaying = isPlaying,
                        currentPositionFlow = viewModel.currentPosition,
                        duration = duration,
                        isShuffleEnabled = isShuffleEnabled,
                        onPlayPauseClick = { viewModel.togglePlayPause() },
                        onNextClick = { viewModel.playNext() },
                        onPrevClick = { viewModel.playPrevious() },
                        artworkBitmap = art,
                        onSeek = { position -> viewModel.seekTo(position) },
                        language = language,
                        isDark = isDark,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}
@Composable
private fun ExitConfirmationDialog(
    language: String,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val glass = glassPalette(isDark)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.glassDialog(glass),
        containerColor = Color.Transparent,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = Strings.get("exit_title", language),
                color = glass.textPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = Strings.get("exit_text", language),
                color = glass.textSecondary
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = Strings.get("exit_confirm", language),
                    color = glass.danger,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = Strings.get("cancel", language),
                    color = glass.textSecondary
                )
            }
        }
    )
}

@Composable
fun FolderSelectionOnboarding(
    onSelectFolderClick: () -> Unit,
    language: String
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val glass = glassPalette(isDark)
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(184.dp), contentAlignment = Alignment.TopCenter) {
            RotatingVinyl(false, Modifier.size(144.dp))
            Box(
                Modifier.align(Alignment.BottomCenter).size(width = 172.dp, height = 100.dp)
                    .shadow(12.dp, RoundedCornerShape(24.dp))
                    .background(glass.dialog.copy(.55f))
                    .glassSurface(RoundedCornerShape(24.dp), glass),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.FolderOpen, null, Modifier.size(46.dp), tint = glass.accent)
            }
        }
        Spacer(Modifier.height(32.dp))
        Text(
            text = Strings.get("select_folder_title", language),
            style = MaterialTheme.typography.headlineMedium,
            color = glass.textPrimary, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = Strings.get("select_folder_desc", language),
            style = MaterialTheme.typography.bodyLarge,
            color = glass.textSecondary, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 360.dp)
        )
        Spacer(Modifier.height(30.dp))
        GlassActionButton(
            text = Strings.get("select_folder_btn", language),
            icon = Icons.Default.FolderOpen,
            onClick = onSelectFolderClick,
            palette = glass,
            primary = true,
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth()
                .heightIn(min = 54.dp).testTag("select_folder_button")
        )
    }
}

@Composable
fun PlaybackTurntableDeck(
    currentTrack: Track?,
    isPlaying: Boolean,
    currentPositionFlow: StateFlow<Long>,
    duration: Long,
    isShuffleEnabled: Boolean,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPrevClick: () -> Unit,
    artworkBitmap: Bitmap?,
    onSeek: (Long) -> Unit,
    language: String,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val glass = glassPalette(isDark)
    val allowDrops = currentTrack != null && !LocalGlassAccessibility.current.reduceTransparency
    val cover: @Composable (Modifier, Boolean) -> Unit = { bounds, wide ->
        BoxWithConstraints(
            modifier = bounds,
            contentAlignment = Alignment.Center
        ) {
            val side = minOf(maxWidth, maxHeight, 640.dp)
            val showDrops = allowDrops && side >= 96.dp
            val animate = showDrops && isPlaying && !LocalGlassAccessibility.current.reduceMotion
            // Оригинал обновляет картинку в том же слое, не прерывая переход
            // с предыдущего трека, даже если пришёл сразу после миниатюры.
            val incoming = key(currentTrack?.uriString) {
                artworkBitmap?.let { rememberUpdatedState(it) }
            }
            val artwork by produceState(incoming, incoming, animate) {
                // Даём кэшу загрузить следующую миниатюру без вспышки пластинки между обложками.
                if (incoming == null && value != null && animate) delay(240)
                value = incoming
            }
            if (showDrops) {
                ArtworkDrops(artwork?.value, animate, isDark, wide, Modifier.matchParentSize())
            }
            val coverSide = if (showDrops) side * .66f else minOf(side, 440.dp)
            val shape = RoundedCornerShape(28.dp)
            // Рамка и тень остаются общими для обеих картинок при переходе.
            val frame = if (artwork == null) Modifier else Modifier
                .shadow(20.dp, shape, clip = false)
                .border(1.dp, Color.White.copy(.46f), shape)
            AnimatedContent(
                targetState = artwork,
                modifier = frame,
                transitionSpec = {
                    when {
                        !animate -> EnterTransition.None togetherWith ExitTransition.None
                        targetState == null -> fadeIn(tween(460)) togetherWith fadeOut(tween(360))
                        else -> fadeIn(tween(460)) togetherWith ExitTransition.KeepUntilTransitionsFinished
                    }.using(null)
                },
                label = "Обложка"
            ) { art ->
                if (art != null) {
                    Image(
                        bitmap = art.value.asImageBitmap(),
                        contentDescription = if (art == artwork) Strings.get("cover_art", language) else null,
                        modifier = Modifier.size(coverSide).clip(shape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    RotatingVinyl(isPlaying && currentTrack != null, Modifier.size(coverSide))
                }
            }
        }
    }
    val controls: @Composable (Modifier) -> Unit = { bounds ->
        Column(bounds, horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = currentTrack?.let { it.title.ifBlank { it.fileName } } ?: Strings.get("deck_empty", language),
                style = MaterialTheme.typography.headlineMedium,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = currentTrack?.let { track ->
                    track.artist.ifBlank { Strings.get("artist_unknown", language) }
                } ?: Strings.get("choose_audio", language),
                style = MaterialTheme.typography.bodyMedium,
                color = glass.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            PlaybackTimeline(currentPositionFlow, duration, currentTrack?.uriString, onSeek, glass)
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.widthIn(max = 350.dp).fillMaxWidth()
                    .shadow(12.dp, RoundedCornerShape(50))
                    .glassPill(glass)
                    .padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onPrevClick,
                    modifier = Modifier
                        .size(52.dp)
                        .glassPress(glowColor = glass.accent)
                        .testTag("prev_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = Strings.get("previous_track", language),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(glass.accentBrush)
                        .glassPress(glowColor = glass.cyan)
                        .clickable { onPlayPauseClick() }
                        .testTag(if (isPlaying) "pause_button" else "play_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = Strings.get("play_pause", language),
                        tint = glass.onAccentDark,
                        modifier = Modifier.size(38.dp)
                    )
                }
                IconButton(
                    onClick = onNextClick,
                    modifier = Modifier
                        .size(52.dp)
                        .glassPress(glowColor = glass.accent)
                        .testTag("next_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = Strings.get("next_track", language),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            Text(
                text = Strings.get(if (isShuffleEnabled) "play_shuffle" else "play_in_order", language),
                modifier = Modifier.padding(top = 8.dp),
                textAlign = TextAlign.Center,
                color = glass.textSecondary,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth > maxHeight && maxWidth >= 500.dp) {
            Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                cover(Modifier.weight(1f).fillMaxHeight().padding(end = 20.dp), true)
                controls(Modifier.weight(1.15f).verticalScroll(rememberScrollState()))
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                cover(Modifier.fillMaxWidth().weight(1f).padding(horizontal = if (allowDrops) 0.dp else 20.dp), false)
                controls(Modifier.padding(horizontal = 20.dp).widthIn(max = 480.dp)
                    .fillMaxWidth().verticalScroll(rememberScrollState()))
            }
        }
    }
}

@Composable
private fun PlaybackTimeline(
    currentPositionFlow: StateFlow<Long>,
    duration: Long,
    trackUri: String?,
    onSeek: (Long) -> Unit,
    glass: GlassPalette
) {
    // Collect the high-frequency position here instead of in MainScreen so player
    // ticks only recompose this deck, never the whole screen / track list.
    val currentPosition by currentPositionFlow.collectAsStateWithLifecycle()
    var isDragging by remember(trackUri) { mutableStateOf(false) }
    var dragPosition by remember(trackUri) { mutableFloatStateOf(0f) }
    val reduceMotion = LocalGlassAccessibility.current.reduceMotion
    // Интерполируем только соседние тики. После перемотки и смены трека
    // не ведём бегунок через всю шкалу от прежнего положения.
    val position = remember(trackUri, isDragging) { Animatable(currentPositionFlow.value.toFloat()) }
    LaunchedEffect(position, currentPosition, reduceMotion) {
        val target = currentPosition.toFloat()
        if (!reduceMotion && target - position.value in 1f..1000f) {
            position.animateTo(target, tween(480, easing = LinearEasing))
        } else {
            position.snapTo(target)
        }
    }
    val displayPosition = position.value.toLong().coerceIn(0L, duration.coerceAtLeast(0L))
    val sliderPosition = if (duration > 0) displayPosition.toFloat() / duration else 0f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatDuration(if (isDragging) (dragPosition * duration).toLong() else displayPosition),
            fontSize = 11.sp,
            color = glass.textMuted,
            modifier = Modifier.widthIn(min = 40.dp)
        )
        Slider(
            enabled = duration > 0,
            value = if (isDragging) dragPosition else sliderPosition,
            onValueChange = {
                isDragging = true
                dragPosition = it
            },
            onValueChangeFinished = {
                onSeek((dragPosition * duration).toLong())
                isDragging = false
            },
            colors = SliderDefaults.colors(
                activeTrackColor = glass.accent,
                inactiveTrackColor = glass.uncheckedTrack,
                thumbColor = glass.accent
            ),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = formatDuration(duration),
            fontSize = 11.sp,
            color = glass.textMuted,
            modifier = Modifier.widthIn(min = 40.dp),
            textAlign = TextAlign.End
        )
    }
}

@Composable
fun BottomPlayBar(
    track: Track?,
    isPlaying: Boolean,
    onPlayPauseClick: () -> Unit,
    onStopClick: () -> Unit,
    onBarClick: () -> Unit,
    isDark: Boolean = true,
    language: String = "Russian"
) {
    val glass = glassPalette(isDark)
    val titleColor = glass.textPrimary
    val artistColor = glass.textSecondary
    val iconColor = glass.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 70.dp)
            .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
            .testTag("mini_player")
            .clickable { onBarClick() }
            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(glass.matteFill),
            contentAlignment = Alignment.Center
        ) {
            if (track != null) ArtworkImage(track, Modifier.fillMaxSize())
            else Icon(Icons.Default.AutoAwesome, null, tint = glass.amber)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = track?.let { it.title.ifBlank { it.fileName } } ?: Strings.get("ai_button", language),
                color = titleColor,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = track?.artist?.ifBlank { Strings.get("artist_unknown", language) } ?: Strings.get("ai_ready", language),
                color = artistColor,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(glass.accentBrush)
                .glassPress(glowColor = glass.cyan)
                .clickable { onPlayPauseClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = Strings.get("play_pause", language),
                tint = glass.onAccentDark,
                modifier = Modifier.size(26.dp)
            )
        }
        IconButton(
            onClick = onStopClick,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Stop,
                contentDescription = Strings.get("stop_playback", language),
                tint = iconColor,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
fun TrackItemRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    style: Int,
    language: String = "Russian"
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val glass = glassPalette(isDark)
    val duration = remember(track.duration) { track.getFormattedDuration() }
    val durationBelow = LocalDensity.current.fontScale > 1.3f
    var details by remember(track.uriString) { mutableStateOf(false) }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            modifier = Modifier.glassDialog(glass),
            containerColor = Color.Transparent,
            title = { Text(track.title.ifBlank { track.fileName }, color = glass.textPrimary, maxLines = 2,
                overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (track.artist.isNotBlank()) Text(track.artist, color = glass.textPrimary)
                    if (track.album.isNotBlank()) Text(track.album, color = glass.textSecondary)
                    Text(track.fileName, color = glass.textPrimary)
                    Text(listOf(duration, track.getFormattedFileSize(), track.getFormattedDate())
                        .joinToString("  ·  "), color = glass.textSecondary)
                }
            },
            confirmButton = {
                TextButton(onClick = { details = false }) {
                    Text(Strings.get("close", language), color = glass.accent)
                }
            }
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
            .solidSurface(
                shape = RoundedCornerShape(if (style == 2) 20.dp else 12.dp),
                fill = if (isCurrent) glass.contentCardSelected else glass.contentCard,
                border = if (isCurrent) glass.accent.copy(.55f) else Color.Transparent
            )
            .glassPress(glowColor = glass.accent)
            .clickable(onClick = onClick)
            .testTag("track_item_card")
            .padding(start = 9.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            ArtworkImage(track, Modifier.fillMaxSize())
            if (isPlaying) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(.44f)),
                    contentAlignment = Alignment.Center) { LineEqualizerGlowingSmall() }
            }
        }
        Column(Modifier.weight(1f).padding(start = 10.dp, end = 6.dp)) {
            Text(
                text = track.title.ifBlank { track.fileName },
                color = if (isCurrent) glass.accent else glass.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = track.artist.ifBlank { Strings.get("artist_unknown", language) },
                color = glass.textSecondary, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (durationBelow) Text(duration, color = glass.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (!durationBelow) Text(duration, color = glass.textMuted, fontSize = 12.sp, maxLines = 1)
        IconButton(onClick = { details = true }) {
            Icon(Icons.Default.MoreHoriz, Strings.get("track_details", language),
                tint = glass.textSecondary, modifier = Modifier.size(21.dp))
        }
    }
}

/** У плавающих кнопок стеклянный фон, у главного действия — акцентный градиент. */
@Composable
fun GlassActionButton(
    text: String,
    onClick: () -> Unit,
    palette: GlassPalette,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    primary: Boolean = false,
    floating: Boolean = false,
    compact: Boolean = false,
    showLabel: Boolean = true,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    enabled: Boolean = true
) {
    val shape = RoundedCornerShape(50)
    val baseModifier = if (primary) {
        modifier.clip(shape).background(palette.accentBrush)
    } else if (floating) {
        modifier.glassPill(palette)
    } else {
        // Вторичная кнопка — плотная матовая/тонированная, без стекла.
        modifier.solidSurface(
            shape = shape,
            fill = palette.matteFill,
            border = palette.matteBorder
        )
    }
    val contentColor = if (!enabled) {
        palette.textSecondary.copy(alpha = .58f)
    } else if (primary) {
        palette.onAccentDark
    } else {
        palette.textPrimary
    }
    Row(
        modifier = baseModifier
            .glassPress(enabled = enabled, glowColor = if (primary) contentColor else palette.accent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = if (compact) 4.dp else 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = if (showLabel) null else text,
                tint = contentColor,
                modifier = Modifier.size(if (showLabel) 18.dp else 22.dp)
            )
            if (showLabel) Spacer(Modifier.width(if (compact) 4.dp else 8.dp))
        }
        if (showLabel) Text(
            text = text,
            color = contentColor,
            style = textStyle,
            textAlign = TextAlign.Center,
            maxLines = if (compact) 1 else Int.MAX_VALUE
        )
    }
}

@Composable
fun LineEqualizerGlowingSmall() {
    if (LocalGlassAccessibility.current.reduceMotion) {
        Icon(Icons.Default.Equalizer, null, tint = Color.White, modifier = Modifier.size(22.dp))
        return
    }
    val infiniteTransition = rememberInfiniteTransition(label = "eq_small")
    
    val bar1Height by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(450, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b1"
    )
    val bar2Height by infiniteTransition.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(350, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b2"
    )
    val bar3Height by infiniteTransition.animateFloat(
        initialValue = 0.1f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b3"
    )
    Row(
        modifier = Modifier.size(20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar1Height
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .background(Color.White)
        )
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar2Height
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .background(Color.White)
        )
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar3Height
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .background(Color.White)
        )
    }
}
@Composable
fun LineEqualizerGlowing() {
    val infiniteTransition = rememberInfiniteTransition(label = "eq")
    
    val bar1Height by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b1"
    )
    val bar2Height by infiniteTransition.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(300, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b2"
    )
    val bar3Height by infiniteTransition.animateFloat(
        initialValue = 0.1f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "b3"
    )
    Row(
        modifier = Modifier.size(18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar1Height
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .background(PrimaryAmber, RoundedCornerShape(1.dp))
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar2Height
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .background(PrimaryAmber, RoundedCornerShape(1.dp))
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar3Height
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .background(PrimaryAmber, RoundedCornerShape(1.dp))
        )
    }
}
@Composable
private fun ArtworkImage(track: Track, modifier: Modifier) {
    val bitmap = rememberSmartCover(track)
    val cover = remember(bitmap) { bitmap?.asImageBitmap() }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (cover != null) {
            Image(
                bitmap = cover,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            RotatingVinyl(false, Modifier.fillMaxSize(.88f), seed = track.uriString.hashCode())
        }
    }
}
