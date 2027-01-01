
package com.example.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.media.session.PlaybackState
import android.net.Uri
import com.example.data.Track
import com.example.player.localai.Choice
import com.example.player.localai.EmbeddingIndex
import com.example.ui.Logger
import com.example.util.SmartImageLoader
import java.util.UUID
import music.ai.v4.RLRecommender.Outcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

object MusicPlayerEngine {
    private var mediaPlayer: MediaPlayer? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var progressJob: Job? = null
    var mediaSession: android.media.session.MediaSession? = null

    // Player state flows
    private val _currentTrack = MutableStateFlow<Track?>(null)
    val currentTrack: StateFlow<Track?> = _currentTrack.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()
    private val _playbackTick = MutableStateFlow<PlaybackTick?>(null)
    internal val playbackTick = _playbackTick.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    private val _hasMediaError = MutableStateFlow<String?>(null)
    val hasMediaError: StateFlow<String?> = _hasMediaError.asStateFlow()

    // Playback playlist structures
    private var originalList: List<Track> = emptyList()
    private var playingList: List<Track> = emptyList()
    private var currentPlayingIndex: Int = -1

    private var episodeId: String? = null
    private var selectedChoice: Choice? = null
    private var prepared = false
    private var transition: Job? = null

    /** Текущий индекс трека в плейлисте воспроизведения (-1, если не задан). */
    val playlistIndex: Int get() = currentPlayingIndex

    /** Размер текущего плейлиста воспроизведения. */
    val playlistSize: Int get() = playingList.size

    fun setPlaylist(tracks: List<Track>) {
        originalList = tracks
        rebuildPlayingList(maintainPlayback = true)
        Logger.debug("Плейлист обновлён: ${tracks.size} треков, shuffle=${_isShuffleEnabled.value}", "Player")
    }

    fun selectQueueMode(context: Context, shuffle: Boolean) {
        if (originalList.isEmpty()) return
        // Если «Далее» или конец трека уже запустили подбор, завершаем этот переход в новой очереди.
        val advancePending = transition != null && mediaPlayer != null
        stopAiPlayback()
        if (_isShuffleEnabled.value != shuffle) toggleShuffle()
        when {
            advancePending -> playInOrder(context)
            mediaPlayer == null || _hasMediaError.value != null ->
                playTrack(context, if (shuffle) originalList.random() else originalList.first())
        }
    }

    fun toggleShuffle() {
        if (RecommenderManager.isAiSessionActive()) return
        _isShuffleEnabled.value = !_isShuffleEnabled.value
        rebuildPlayingList(maintainPlayback = true)
        Logger.info("Режим воспроизведения: ${if (_isShuffleEnabled.value) "SHUFFLE" else "SEQUENTIAL"}", "Player")
    }

    private fun rebuildPlayingList(maintainPlayback: Boolean) {
        val currTrack = _currentTrack.value
        if (maintainPlayback) currentPlayingIndex = -1
        if (_isShuffleEnabled.value) {
            // Keep current track at the beginning or shuffle all and find its index
            playingList = originalList.shuffled()
            if (maintainPlayback && currTrack != null) {
                val indexInShuffled = playingList.indexOfFirst { it.uriString == currTrack.uriString }
                if (indexInShuffled != -1) {
                    currentPlayingIndex = indexInShuffled
                }
            }
        } else {
            playingList = originalList
            if (maintainPlayback && currTrack != null) {
                val indexInOriginal = playingList.indexOfFirst { it.uriString == currTrack.uriString }
                if (indexInOriginal != -1) {
                    currentPlayingIndex = indexInOriginal
                }
            }
        }
    }

    fun playTrack(context: Context, track: Track) {
        if (RecommenderManager.isAiSessionActive()) return
        initMediaSessionIfNeeded(context)
        // Ensure track is in playing catalog
        _hasMediaError.value = null
        val index = playingList.indexOfFirst { it.uriString == track.uriString }
        if (index != -1) {
            currentPlayingIndex = index
        } else {
            // Rebuild with track
            originalList = originalList + track
            rebuildPlayingList(maintainPlayback = false)
            currentPlayingIndex = playingList.indexOfFirst { it.uriString == track.uriString }
            Logger.debug("Трек добавлен в плейлист, новый размер=${playingList.size}", "Player")
        }

        Logger.info("playTrack: '${track.title}' — ${track.artist} (index=$currentPlayingIndex, playlist=${playingList.size})", "Player")
        startPlayback(context, track)
    }

    private fun startPlayback(
        context: Context, track: Track, choice: Choice? = null,
        reason: PlaybackEnd = PlaybackEnd.TRACK_SELECTED
    ) {
        endListening(reason)
        cancelTransition()
        stopProgressTracker()
        prepared = false
        selectedChoice = choice
        _hasMediaError.value = null
        initMediaSessionIfNeeded(context)
        val focusGranted = requestAudioFocus(context)
        Logger.debug("startPlayback: '${track.title}', audioFocus=$focusGranted", "Player")

        // Освобождаем старый плеер до создания нового, чтобы не держать два
        // декодера одновременно.
        mediaPlayer?.release()
        mediaPlayer = null

        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setDataSource(context, Uri.parse(track.uriString))

            player.setOnPreparedListener { mp ->
                // Пока готовился асинхронно, пользователь мог выбрать другой трек
                // или остановить плеер — устаревший callback игнорируем.
                if (mediaPlayer !== mp) return@setOnPreparedListener
                prepared = true
                _currentTrack.value = track
                currentPlayingIndex = playingList.indexOfFirst { it.uriString == track.uriString }

                wasPlayingBeforeFocusLoss = !focusGranted
                _duration.value = mp.duration.toLong()
                _currentPosition.value = 0L
                Logger.info(
                    "Трек подготовлен: '${track.title}', duration=${mp.duration} ms",
                    "Player"
                )

                if (focusGranted) {
                    try {
                        mp.start()
                        recordStart()
                        _isPlaying.value = true
                        startPlaybackService(context)
                    } catch (e: Exception) {
                        Logger.error("Не удалось запустить воспроизведение", e, "Player")
                        _hasMediaError.value = "Не удалось воспроизвести файл: ${e.localizedMessage}"
                        _isPlaying.value = false
                    }
                } else {
                    _isPlaying.value = false
                    Logger.warn("Аудиофокус не получен — воспроизведение отложено", "AudioFocus")
                }

                startProgressTracker()
                updateMediaSessionMetadata(track, SmartImageLoader.getInstance(context).getFromRam(track))
                updateMediaSessionState(
                    if (_isPlaying.value) PlaybackState.STATE_PLAYING
                    else PlaybackState.STATE_PAUSED
                )

            }

            player.setOnCompletionListener { mp ->
                if (mediaPlayer !== mp || episodeId == null) return@setOnCompletionListener
                advance(context, Outcome.COMPLETED)
            }

            player.setOnErrorListener { mp, what, extra ->
                Logger.error("Ошибка MediaPlayer: what=$what extra=$extra", "Player")
                if (mediaPlayer === mp) {
                    playbackFailed(context, track, choice)
                    if (mediaPlayer !== mp) return@setOnErrorListener true
                    _hasMediaError.value = "Ошибка проигрывателя: $what ($extra)"
                    _isPlaying.value = false
                    stopProgressTracker()
                    updateMediaSessionState(PlaybackState.STATE_ERROR)
                }
                true
            }

            // prepareAsync не блокирует главный поток даже на медленном SAF-файле.
            player.prepareAsync()
        } catch (e: Exception) {
            Logger.error("Не удалось воспроизвести '${track.title}'", e, "Player")
            if (mediaPlayer === player) {
                mediaPlayer = null
            }
            runCatching { player.release() }
            playbackFailed(context, track, choice)
            if (mediaPlayer != null) return
            _hasMediaError.value = "Не удалось воспроизвести файл: ${e.localizedMessage}"
            _isPlaying.value = false
        }
    }

    fun togglePlayPause(context: Context) {
        if (transition != null) {
            pause()
            return
        }
        val player = mediaPlayer
        if (player != null) {
            if (!prepared) return
            if (player.isPlaying) pause() else play(context)
        } else {
            // Nothing loaded, try playing first track
            Logger.debug("togglePlayPause: плеер пуст, запускаю первый трек", "Player")
            play(context)
        }
    }

    /** Запускает/возобновляет воспроизведение (не переключает состояние). */
    fun play(context: Context) {
        if (transition != null) return
        val player = mediaPlayer
        if (player == null) {
            if (playingList.isNotEmpty()) {
                if (RecommenderManager.isAiSessionActive()) advance(context, null)
                else playTrack(context, playingList.first())
            }
            return
        }
        if (!prepared || player.isPlaying) return
        val focusGranted = requestAudioFocus(context)
        if (focusGranted) {
            try {
                player.start()
                recordStart()
                _isPlaying.value = true
                _hasMediaError.value = null
                startPlaybackService(context)
                startProgressTracker()
                updateMediaSessionState(PlaybackState.STATE_PLAYING)
                Logger.info("Возобновление воспроизведения", "Player")
            } catch (e: Exception) {
                endListening(PlaybackEnd.PLAYBACK_ERROR, _currentPosition.value)
                Logger.error("Не удалось возобновить воспроизведение", e, "Player")
                _hasMediaError.value = "Не удалось возобновить воспроизведение"
            }
        } else {
            wasPlayingBeforeFocusLoss = true
            Logger.warn("Возобновление отложено: нет аудиофокуса", "AudioFocus")
        }
    }

    /** Ставит воспроизведение на паузу (не запускает его, если оно уже на паузе). */
    fun pause() = pause(PauseReason.MANUAL)

    private fun pause(reason: PauseReason) {
        val switchingTracks = transition != null
        cancelTransition()
        wasPlayingBeforeFocusLoss = false
        val player = mediaPlayer
        val playing = prepared && player?.isPlaying == true
        if (!playing && !switchingTracks) return
        if (playing) player?.pause()
        _isPlaying.value = false
        stopProgressTracker()
        recordPause(reason)
        updateMediaSessionState(PlaybackState.STATE_PAUSED)
        abandonAudioFocus()
        Logger.info("Пауза на позиции ${_currentPosition.value} ms", "Player")
    }

    private fun playbackPosition(): Long = runCatching {
        mediaPlayer?.currentPosition?.toLong()?.takeIf { it >= 0 } ?: _currentPosition.value
    }.getOrDefault(_currentPosition.value)

    private fun recordPause(reason: PauseReason) {
        episodeId?.let { ListeningStatsManager.paused(it, playbackPosition(), reason) }
    }

    private fun endListening(reason: PlaybackEnd, position: Long? = null) {
        episodeId?.let { ListeningStatsManager.ended(it, position ?: playbackPosition(), reason) }
        episodeId = null
    }

    private fun recordStart() {
        episodeId?.let {
            ListeningStatsManager.resumed(it, playbackPosition())
            return
        }
        val track = _currentTrack.value ?: return
        val uuid = UUID.randomUUID().toString()
        episodeId = uuid
        ListeningStatsManager.started(uuid, track, _duration.value, playbackPosition())
        RecommenderManager.started(uuid, track, selectedChoice)
        selectedChoice = null
    }

    private fun cancelTransition() {
        transition?.cancel()
        transition = null
    }

    fun playNext(context: Context) = advance(context, Outcome.SKIPPED)

    private fun advance(context: Context, outcome: Outcome?) {
        if (transition != null) return
        val uuid = episodeId
        val current = _currentTrack.value.takeIf { prepared }
        val position = if (uuid == null) 0L else playbackPosition()
        endListening(if (outcome == Outcome.COMPLETED) PlaybackEnd.COMPLETED else PlaybackEnd.NEXT, position)
        val request = RecommenderManager.advance(uuid, current, outcome, position)
        if (playingList.isEmpty()) {
            if (prepared && mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
            stopProgressTracker()
            _isPlaying.value = false
            wasPlayingBeforeFocusLoss = false
            updateMediaSessionState(PlaybackState.STATE_PAUSED)
            return
        }
        if (request == null || !RecommenderManager.isAiSessionActive()) {
            playInOrder(context)
            return
        }
        val player = mediaPlayer
        if (prepared && player?.isPlaying == true) player.pause()
        stopProgressTracker()
        wasPlayingBeforeFocusLoss = false
        transition = scope.launch {
            val choice = request.await()
            transition = null
            if (mediaPlayer !== player || !RecommenderManager.isAiSessionActive()) return@launch
            val candidate = choice?.track
            val index = if (candidate == null || EmbeddingIndex.entries.value[candidate.uriString]?.track != candidate)
                -1 else playingList.indexOf(candidate)
            RecommenderManager.markFallback(index < 0)
            if (index >= 0) {
                currentPlayingIndex = index
                startPlayback(context, playingList[index], choice)
            } else {
                playInOrder(context)
            }
        }
    }

    private fun playInOrder(context: Context, exclude: String? = null) {
        if (playingList.isEmpty()) return
        val index = (1..playingList.size).asSequence()
            .map { (currentPlayingIndex + it) % playingList.size }
            .firstOrNull { playingList[it].uriString != exclude } ?: return
        currentPlayingIndex = index
        startPlayback(context, playingList[index])
    }

    private fun playbackFailed(context: Context, track: Track, choice: Choice?) {
        endListening(PlaybackEnd.PLAYBACK_ERROR, _currentPosition.value)
        prepared = false
        selectedChoice = null
        EmbeddingIndex.unavailable(track.uriString)
        if (choice != null && RecommenderManager.isAiSessionActive()) {
            RecommenderManager.markFallback(true)
            playInOrder(context, exclude = track.uriString)
        }
    }

    fun playPrevious(context: Context) {
        if (RecommenderManager.isAiSessionActive() || playingList.isEmpty()) return

        currentPlayingIndex = if (currentPlayingIndex <= 0) {
            playingList.size - 1
        } else {
            currentPlayingIndex - 1
        }

        val prevTrack = playingList.getOrNull(currentPlayingIndex)
        if (prevTrack != null) {
            Logger.info("Предыдущий трек (index=$currentPlayingIndex): '${prevTrack.title}'", "Player")
            startPlayback(context, prevTrack, reason = PlaybackEnd.PREVIOUS)
        }
    }

    fun seekTo(positionMs: Long) {
        if (RecommenderManager.isAiSessionActive()) return
        mediaPlayer?.let { player ->
            try {
                player.seekTo(positionMs.toInt())
                _currentPosition.value = positionMs
                episodeId?.let { ListeningStatsManager.progressUpdated(it, positionMs, seek = true) }
                updateMediaSessionState()
                Logger.debug("Seek -> $positionMs ms", "Player")
            } catch (e: Exception) {
                Logger.error("Ошибка seek на $positionMs ms", e, "Player")
            }
        }
    }

    private fun startProgressTracker() {
        progressJob?.cancel()
        Logger.debug("Трекер прогресса запущен", "Player")
        progressJob = scope.launch {
            while (true) {
                mediaPlayer?.let { player ->
                    if (player.isPlaying) {
                        val pos = player.currentPosition.toLong()
                        _playbackTick.value = _currentTrack.value?.let { PlaybackTick(it, pos, System.nanoTime()) }
                        _currentPosition.value = pos
                        episodeId?.let { ListeningStatsManager.progressUpdated(it, pos) }
                    }
                }
                delay(500)
            }
        }
    }

    private fun stopProgressTracker() {
        progressJob?.cancel()
        progressJob = null
        _playbackTick.value = null
    }

    fun startAiPlayback(context: Context) {
        if (RecommenderManager.isAiSessionActive()) return
        RecommenderManager.startSession()
        if (!RecommenderManager.isAiSessionActive()) return
        updateMediaSessionState()
        if (mediaPlayer == null && playingList.isNotEmpty()) {
            advance(context, null)
        }
    }

    fun stopAiPlayback() {
        if (!RecommenderManager.isAiSessionActive()) return
        if (transition != null) pause()
        RecommenderManager.stopSession()
        updateMediaSessionState()
    }

    fun resetAiLearning() {
        if (transition != null) pause()
        selectedChoice = null
        RecommenderManager.reset()
    }

    private var appContext: Context? = null
    private var noisyAudioReceiver: android.content.BroadcastReceiver? = null
    private var audioManager: android.media.AudioManager? = null
    private var focusRequest: android.media.AudioFocusRequest? = null
    private var wasPlayingBeforeFocusLoss = false
    private var hasAudioFocus = false

    private val focusChangeListener = android.media.AudioManager.OnAudioFocusChangeListener { focusChange ->
        val context = appContext ?: return@OnAudioFocusChangeListener
        when (focusChange) {
            android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                Logger.info("Аудиофокус получен (GAIN), возобновляем=${wasPlayingBeforeFocusLoss}", "AudioFocus")
                if (wasPlayingBeforeFocusLoss && prepared && transition == null) {
                    wasPlayingBeforeFocusLoss = false
                    mediaPlayer?.let { player ->
                        if (!player.isPlaying) {
                            try {
                                player.start()
                                recordStart()
                                startPlaybackService(context)
                                _isPlaying.value = true
                                startProgressTracker()
                                updateMediaSessionState(PlaybackState.STATE_PLAYING)
                            } catch (e: Exception) {
                                endListening(PlaybackEnd.PLAYBACK_ERROR, _currentPosition.value)
                                Logger.error("Не удалось возобновить воспроизведение при получении фокуса", e, "AudioFocus")
                            }
                        }
                    }
                }
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                wasPlayingBeforeFocusLoss = false
                Logger.info("Аудиофокус потерян (LOSS) — пауза", "AudioFocus")
                mediaPlayer?.let { player ->
                    if (player.isPlaying) {
                        player.pause()
                        _isPlaying.value = false
                        stopProgressTracker()
                        recordPause(PauseReason.AUDIO_FOCUS_LOSS)
                        updateMediaSessionState(PlaybackState.STATE_PAUSED)
                    }
                }
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                hasAudioFocus = false
                wasPlayingBeforeFocusLoss = transition == null && prepared && _isPlaying.value
                Logger.info("Аудиофокус временно потерян (type=$focusChange), играло=${wasPlayingBeforeFocusLoss}", "AudioFocus")
                if (wasPlayingBeforeFocusLoss) {
                    mediaPlayer?.let { player ->
                        if (player.isPlaying) {
                            player.pause()
                            _isPlaying.value = false
                            stopProgressTracker()
                            recordPause(PauseReason.TRANSIENT_FOCUS_LOSS)
                            updateMediaSessionState(PlaybackState.STATE_PAUSED)
                        }
                    }
                }
            }
        }
    }

    private fun requestAudioFocus(context: Context): Boolean {
        if (hasAudioFocus) return true
        if (appContext == null) {
            appContext = context.applicationContext
        }
        if (audioManager == null) {
            audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        }
        val am = audioManager ?: return false

        val granted = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val playbackAttributes = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

            val request = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            
            focusRequest = request
            am.requestAudioFocus(request) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                focusChangeListener,
                android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.AUDIOFOCUS_GAIN
            ) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        if (granted) {
            hasAudioFocus = true
        }
        Logger.debug("requestAudioFocus -> $granted", "AudioFocus")
        return granted
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusChangeListener)
        }
        hasAudioFocus = false
    }

    private fun initMediaSessionIfNeeded(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
        // Применяем сохранённые настройки интеграций (broadcast + HTTP-сервер).
        TrackApiConfig.apply(context)
        if (mediaSession == null) {
            Logger.debug("Инициализация MediaSession и регистрация приёмника наушников", "Player")
            mediaSession = android.media.session.MediaSession(context, "MusicPlayerEngine").apply {
                setCallback(object : android.media.session.MediaSession.Callback() {
                    override fun onPlay() { Logger.debug("MediaSession onPlay", "Player"); play(context) }
                    override fun onStop() { MusicPlayerEngine.release() }
                    override fun onPause() { Logger.debug("MediaSession onPause", "Player"); pause() }
                    override fun onSkipToNext() { Logger.debug("MediaSession onSkipToNext", "Player"); playNext(context) }
                    override fun onSkipToPrevious() { Logger.debug("MediaSession onSkipToPrevious", "Player"); playPrevious(context) }
                    override fun onSeekTo(pos: Long) { Logger.debug("MediaSession onSeekTo($pos)", "Player"); seekTo(pos) }
                })
                isActive = true
            }

            // Register Noisy Audio Receiver (headphone disconnect)
            if (noisyAudioReceiver == null) {
                val receiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
                        if (intent.action == android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                            Logger.info("Наушники отключены — пауза", "Player")
                            if (_isPlaying.value) {
                                pause(PauseReason.HEADPHONES_DISCONNECTED)
                            }
                        }
                    }
                }
                appContext?.let { ctx ->
                    androidx.core.content.ContextCompat.registerReceiver(
                        ctx,
                        receiver,
                        android.content.IntentFilter(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                        androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
                    )
                }
                noisyAudioReceiver = receiver
            }
        }
    }

    internal fun updateMediaSessionMetadata(track: Track, artwork: Bitmap?) {
        val metadataBuilder = android.media.MediaMetadata.Builder()
            .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, track.title)
            .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, track.artist)
            .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, track.duration)
        if (artwork != null) metadataBuilder.putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)

        mediaSession?.setMetadata(metadataBuilder.build())
    }

    private fun updateMediaSessionState(state: Int? = null) {
        val session = mediaSession ?: return
        val currentState = state ?: if (_isPlaying.value) {
            PlaybackState.STATE_PLAYING
        } else {
            PlaybackState.STATE_PAUSED
        }
        // Гарнитура может прислать и не объявленную команду. Проверки в самих
        // методах плеера нужны и при обычной очереди на время подготовки индекса.
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT
        if (!RecommenderManager.isAiSessionActive()) {
            actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(currentState, _currentPosition.value, 1f)
                .build()
        )
    }

    internal fun release(reason: PlaybackEnd = PlaybackEnd.MANUAL_STOP) {
        cancelTransition()
        endListening(reason)
        prepared = false
        selectedChoice = null
        stopProgressTracker()
        abandonAudioFocus()
        wasPlayingBeforeFocusLoss = false
        audioManager = null
        
        noisyAudioReceiver?.let {
            try {
                appContext?.unregisterReceiver(it)
            } catch (e: Exception) {
                Logger.warn("Не удалось снять регистрацию приёмника наушников: ${e.message}", "Player")
            }
            noisyAudioReceiver = null
        }
        
        mediaSession?.release()
        mediaSession = null
        mediaPlayer?.release()
        mediaPlayer = null
        _isPlaying.value = false
        _currentTrack.value = null
        _currentPosition.value = 0L
        _duration.value = 0L
        _hasMediaError.value = null
        Logger.info("Плеер освобождён", "Player")
    }

    private fun startPlaybackService(context: Context) {
        try {
            val serviceIntent = android.content.Intent(context, PlaybackService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            Logger.warn("Не удалось запустить PlaybackService: ${e.message}", "Service")
        }
    }
}
