package com.example.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.Track
import com.example.data.TrackRepository
import com.example.data.documentPrefix
import com.example.player.localai.EmbeddingIndex
import com.example.ui.Logger
import com.example.util.SmartImageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val DELETED_FOLDER = "deleted_playlist_folder"

data class LibraryStartup(val prepared: Int = 0, val total: Int = 0)

// Фабрика всегда передаёт applicationContext, поэтому утечки Activity здесь нет.
@SuppressLint("StaticFieldLeak")
class MusicViewModel(
    private val context: Context,
    private val repository: TrackRepository
) : ViewModel() {

    private val prefs: SharedPreferences = context.getSharedPreferences("music_player_prefs", Context.MODE_PRIVATE)

    init {
        // Удалённый каталог больше не используется — убираем оставшийся на устройстве токен.
        if (prefs.contains("api_token")) {
            prefs.edit().remove("api_token").apply()
        }
    }

    // Folder selection state
    private val _selectedFolderUri = MutableStateFlow<String?>(null)
    val selectedFolderUri = _selectedFolderUri.asStateFlow()

    // Scan progress state
    private val _isScanning = MutableStateFlow(false)
    val isScanning = _isScanning.asStateFlow()

    private val _scanCount = MutableStateFlow(0)
    val scanCount = _scanCount.asStateFlow()

    private val _startup = MutableStateFlow<LibraryStartup?>(null)
    val startup = _startup.asStateFlow()
    private var startupTimeout: Job? = null
    private var coverJob: Job? = null
    private var scanJob: Job? = null
    private var scanningUri: Uri? = null

    // В Room при смене плейлиста ещё может лежать предыдущая папка. Не показываем
    // и не прогреваем её под новым заголовком. SAF строит URI от выбранного tree.
    private val folderTracks = combine(repository.allTracks, selectedFolderUri) { list, folder ->
        if (folder == null) return@combine null to emptyList<Track>()
        val prefix = documentPrefix(Uri.parse(folder))
        folder to list.filter { it.uriString.startsWith(prefix) }.sortedByDescending { track ->
            track.fileName.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }
        .flowOn(Dispatchers.Default)

    private var lastLibrary: Pair<String?, List<Track>>? = null
    private val _tracksState = MutableStateFlow<List<Track>>(emptyList())
    val tracksState = _tracksState.asStateFlow()

    // Bridge player engine states
    val currentTrack = MusicPlayerEngine.currentTrack
    val isPlaying = MusicPlayerEngine.isPlaying
    val currentPosition = MusicPlayerEngine.currentPosition
    internal fun beatWindows(track: Track) = playbackBeats(context, track, MusicPlayerEngine.playbackTick)
    val duration = MusicPlayerEngine.duration
    val isShuffleEnabled = MusicPlayerEngine.isShuffleEnabled
    val mediaError = MusicPlayerEngine.hasMediaError

    // Settings states
    private val _appTheme = MutableStateFlow(prefs.getInt("app_theme", 2)) // Default to 2 (System theme)
    val appTheme = _appTheme.asStateFlow()

    private val _appStyle = MutableStateFlow(2) // Locked to Glassmorphism (2)
    val appStyle = _appStyle.asStateFlow()

    private val _appLanguage = MutableStateFlow(prefs.getString("app_language", "Cute Russian") ?: "Cute Russian")
    val appLanguage = _appLanguage.asStateFlow()

    val aiModeEnabled = RecommenderManager.aiModeEnabled
    val isAiSessionActive = RecommenderManager.sessionActive
    val isAiFallbackActive = RecommenderManager.fallbackActive

    fun resetAiLearning() = MusicPlayerEngine.resetAiLearning()

    fun setAiModeEnabled(enabled: Boolean) {
        if (!enabled) MusicPlayerEngine.stopAiPlayback()
        RecommenderManager.setAiModeEnabled(enabled)
    }

    fun startAiPlayback() = MusicPlayerEngine.startAiPlayback(context)

    // Onboarding: shown once on first launch, re-openable from Settings.
    private val _onboardingCompleted = MutableStateFlow(prefs.getBoolean("onboarding_completed", false))
    val onboardingCompleted = _onboardingCompleted.asStateFlow()

    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean("onboarding_completed", completed).apply()
        _onboardingCompleted.value = completed
        Logger.info("Онбординг: completed=$completed", tag = "UI")
    }

    // Interactive on-screen manual (coach marks): auto-shown once after the first setup,
    // re-openable from Settings.
    private val _coachTourCompleted = MutableStateFlow(prefs.getBoolean("coach_tour_completed", false))
    val coachTourCompleted = _coachTourCompleted.asStateFlow()

    fun setCoachTourCompleted(completed: Boolean) {
        prefs.edit().putBoolean("coach_tour_completed", completed).apply()
        _coachTourCompleted.value = completed
        Logger.info("Интерактивный мануал: completed=$completed", tag = "UI")
    }

    fun setAppTheme(theme: Int) {
        prefs.edit().putInt("app_theme", theme).apply()
        _appTheme.value = theme
        Logger.info("Тема оформления изменена: режим $theme", tag = "Settings")
    }

    fun setAppStyle(style: Int) {
        prefs.edit().putInt("app_style", style).apply()
        _appStyle.value = style
    }

    fun setAppLanguage(lang: String) {
        prefs.edit().putString("app_language", lang).apply()
        _appLanguage.value = lang
        Logger.info("Язык приложения изменён: $lang", tag = "Settings")
    }

    fun playSequential() = MusicPlayerEngine.selectQueueMode(context, shuffle = false)

    fun playRandomly() = MusicPlayerEngine.selectQueueMode(context, shuffle = true)

    data class SimplePlaylist(
        val id: String,
        val name: String,
        val uri: String,
        val isMain: Boolean = false
    )

    private val _playlists = MutableStateFlow<List<SimplePlaylist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    private val _defaultPlaylistId = MutableStateFlow(prefs.getString("default_playlist_id", null))
    val defaultPlaylistId = _defaultPlaylistId.asStateFlow()

    fun loadPlaylists() {
        val jsonStr = prefs.getString("playlists_json", "[]") ?: "[]"
        try {
            val arr = org.json.JSONArray(jsonStr)
            val list = mutableListOf<SimplePlaylist>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val name = obj.getString("name")
                val legacyMain = name == "Main" || name == "Главный" || name == "Главный :3"
                list.add(
                    SimplePlaylist(
                        id = obj.getString("id"),
                        name = name,
                        uri = obj.getString("uri"),
                        isMain = obj.optBoolean("isMain", false) || legacyMain
                    )
                )
            }
            _playlists.value = list
        } catch (e: Exception) {
            Logger.error("Не удалось прочитать плейлисты из настроек", e, "Playlist")
        }
    }

    fun savePlaylists(list: List<SimplePlaylist>) {
        val arr = org.json.JSONArray()
        list.forEach { 
            val obj = org.json.JSONObject()
            obj.put("id", it.id)
            obj.put("name", it.name)
            obj.put("uri", it.uri)
            obj.put("isMain", it.isMain)
            arr.put(obj)
        }
        prefs.edit().putString("playlists_json", arr.toString()).apply()
        _playlists.value = list
    }

    fun addPlaylist(name: String, uri: Uri) {
        val newList = _playlists.value.toMutableList()
        val id = java.util.UUID.randomUUID().toString()
        newList.add(SimplePlaylist(id, name, uri.toString()))
        savePlaylists(newList)
        Logger.info("Плейлист создан: '$name' ($uri)", tag = "Playlist")
    }

    fun deletePlaylist(id: String) {
        val removed = _playlists.value.find { it.id == id } ?: return
        val newList = _playlists.value.filter { it.id != id }
        savePlaylists(newList)
        if (_defaultPlaylistId.value == id) {
            setDefaultPlaylist(null)
        }
        val prefix = documentPrefix(Uri.parse(removed.uri))
        if (newList.none { documentPrefix(Uri.parse(it.uri)) == prefix }) {
            if (selectedPrefix() == prefix) {
                // Удаление активного плейлиста не закрывает открытую библиотеку.
                prefs.edit().putString(DELETED_FOLDER, prefix).apply()
            } else {
                forgetFolder(prefix)
            }
        }
        Logger.info("Плейлист удалён: id=$id (осталось ${newList.size})", tag = "Playlist")
    }

    private fun selectedPrefix() = selectedFolderUri.value?.let { documentPrefix(Uri.parse(it)) }

    private fun cleanupDeletedFolder() {
        val prefix = prefs.getString(DELETED_FOLDER, null) ?: return
        if (selectedPrefix() == prefix) return
        prefs.edit().remove(DELETED_FOLDER).apply()
        if (_playlists.value.none { documentPrefix(Uri.parse(it.uri)) == prefix }) forgetFolder(prefix)
    }

    private fun forgetFolder(prefix: String) {
        viewModelScope.launch {
            try {
                repository.forgetFolder(prefix)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.error("Не удалось удалить индекс плейлиста", e, "Playlist")
            }
        }
    }

    fun setDefaultPlaylist(id: String?) {
        prefs.edit().putString("default_playlist_id", id).apply()
        _defaultPlaylistId.value = id
        Logger.debug("Плейлист по умолчанию: $id", tag = "Playlist")
    }

    init {
        loadPlaylists()
        Logger.info("ViewModel инициализирован: загружено ${_playlists.value.size} плейлистов", tag = "App")
        
        val defaultId = _defaultPlaylistId.value
        val defaultPlaylist = _playlists.value.find { it.id == defaultId }
        
        var startupUriStr: String? = null
        if (defaultPlaylist != null) {
            startupUriStr = defaultPlaylist.uri
        } else {
            startupUriStr = prefs.getString("selected_folder_uri", null)
        }

        if (startupUriStr != null) {
            val uri = Uri.parse(startupUriStr)
            if (hasPersistedPermission(uri)) {
                beginStartup()
                _selectedFolderUri.value = startupUriStr
                Logger.info("Восстановлена папка из настроек: $startupUriStr", tag = "Storage")
                scanDirectory(uri)
            }
        }

        cleanupDeletedFolder()
        viewModelScope.launch {
            // Ждём фактический ответ Room и отбрасываем запоздалый результат другой папки.
            combine(folderTracks, aiModeEnabled) { library, enabled -> library to enabled }
                .collect { (library, enabled) ->
                    val (folder, tracks) = library
                    if (folder != selectedFolderUri.value) return@collect
                    val initial = lastLibrary == null
                    lastLibrary = library
                    publishLibrary(tracks, enabled && folder != null, initial)
                }
        }
    }

    private fun publishLibrary(tracks: List<Track>, enabled: Boolean, initial: Boolean = false) {
        EmbeddingIndex.update(context, tracks, enabled)
        if (!initial && _tracksState.value == tracks) return
        _tracksState.value = tracks
        MusicPlayerEngine.setPlaylist(tracks)
        coverJob?.cancel()
        if (tracks.isNotEmpty()) prepareCovers(tracks)
    }

    private fun beginStartup() {
        startupTimeout?.cancel()
        _startup.value = LibraryStartup()
        // Если провайдер папки долго не отвечает, оставляем сканирование
        // на экране библиотеки и открываем доступ к навигации.
        startupTimeout = viewModelScope.launch {
            delay(2_000)
            _startup.value = null
        }
    }

    private fun prepareCovers(tracks: List<Track>) {
        coverJob = viewModelScope.launch {
            // Не задерживаем открытие готового списка из-за медленного SAF.
            // При попадании в кэш открываем его сразу после первого окна.
            val limit = if (_startup.value != null) launch {
                delay(600)
                _startup.value = null
            } else null
            try {
                SmartImageLoader.getInstance(context).preloadCovers(tracks) { done, total ->
                    _startup.update { current ->
                        if (!isActive || current == null) current
                        else if (done == total) null else LibraryStartup(done, total)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.warn("Прогрев обложек прерван: ${e.message}", tag = "Covers")
            } finally {
                limit?.cancel()
                if (isActive) _startup.value = null
            }
        }
    }

    fun dismissStartup() { _startup.value = null }

    private fun hasPersistedPermission(uri: Uri): Boolean {
        val persistedPermissions = context.contentResolver.persistedUriPermissions
        return persistedPermissions.any { it.uri == uri && (it.isReadPermission || it.isWritePermission) }
    }

    fun selectFolder(uri: Uri) {
        if (isAiSessionActive.value && _selectedFolderUri.value != null) return
        Logger.info("Выбрана папка: $uri", tag = "Storage")
        try {
            // Take dynamic persistent permissions so SAF works across restarts
            val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, takeFlags)

            // Save in prefs
            val uriString = uri.toString()
            prefs.edit().putString("selected_folder_uri", uriString).apply()
            if (_selectedFolderUri.value != uriString) {
                _selectedFolderUri.value = uriString
                beginStartup()
                // Сразу исключаем старую очередь. При быстром A → B → A StateFlow
                // может объединить события, поэтому восстанавливаем последний ответ Room.
                val cached = lastLibrary?.takeIf { it.first == uriString }?.second.orEmpty()
                publishLibrary(cached, aiModeEnabled.value)
            }
            cleanupDeletedFolder()

            // Trigger scanner
            scanDirectory(uri)
        } catch (e: Exception) {
            Logger.error("Не удалось открыть выбранную папку $uri", e, "Storage")
        }
    }

    private fun createMainPlaylistIfNeeded(uri: Uri) {
        val hasMain = _playlists.value.any { it.isMain }
        if (!hasMain) {
            val name = when (_appLanguage.value) {
                "Russian" -> "Главный"
                "Cute Russian" -> "Главный :3"
                else -> "Main"
            }
            // Add playlist
            val newList = _playlists.value.toMutableList()
            val id = java.util.UUID.randomUUID().toString()
            val newPlaylist = SimplePlaylist(id, name, uri.toString(), isMain = true)
            newList.add(newPlaylist)
            savePlaylists(newList)

            // Set as default if we don't have one
            if (_defaultPlaylistId.value == null) {
                setDefaultPlaylist(id)
            }
        }
    }

    fun scanDirectory(uri: Uri): Job {
        scanJob?.takeIf { it.isActive && scanningUri == uri }?.let { return it }
        scanJob?.cancel()
        scanningUri = uri
        Logger.info("Сканирование каталога: $uri", tag = "Scanner")
        return viewModelScope.launch {
            _isScanning.value = true
            val start = Logger.now()
            var count = 0
            try {
                val scan = repository.scanAndStore(uri)
                count = scan.tracks.size
                if (scan.isComplete) EmbeddingIndex.retryUnavailable()
                _scanCount.value = count
                Logger.info("Сканирование завершено: найдено $count треков", tag = "Scanner")
                Logger.logTiming("Scanner", "Обход каталога", start)

                createMainPlaylistIfNeeded(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.error("Ошибка сканирования каталога $uri", e, "Scanner")
            } finally {
                if (isActive) {
                    _isScanning.value = false
                    if (count == 0) _startup.value = null
                }
            }
        }.also { scanJob = it }
    }

    fun changeFolder() {
        if (isAiSessionActive.value) return
        scanJob?.cancel()
        coverJob?.cancel()
        _isScanning.value = false
        _startup.value = null
        // Clear prefs, Room database, and stop active music standard releases
        val savedUri = _selectedFolderUri.value
        if (savedUri != null) {
            try {
                val uri = Uri.parse(savedUri)
                val releaseFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.releasePersistableUriPermission(uri, releaseFlags)
            } catch (e: Exception) {
                Logger.warn("Не удалось освободить разрешение на папку: ${e.message}", tag = "Storage")
            }
        }
        
        MusicPlayerEngine.release(PlaybackEnd.LIBRARY_RESET)
        Logger.info("Сброс папки, библиотека очищена", tag = "Storage")
        
        prefs.edit().remove("selected_folder_uri").apply()
        _selectedFolderUri.value = null
        publishLibrary(emptyList(), enabled = false)
        cleanupDeletedFolder()
        
        viewModelScope.launch {
            repository.clearLibrary()
        }
    }

    fun playTrack(track: Track) {
        Logger.debug("UI: выбран трек '${track.title}' — ${track.artist}", tag = "Player")
        MusicPlayerEngine.playTrack(context, track)
    }

    fun togglePlayPause() {
        Logger.debug("UI: play/pause", tag = "Player")
        MusicPlayerEngine.togglePlayPause(context)
    }

    fun playNext() {
        Logger.debug("UI: следующий трек", tag = "Player")
        MusicPlayerEngine.playNext(context)
    }

    fun playPrevious() {
        Logger.debug("UI: предыдущий трек", tag = "Player")
        MusicPlayerEngine.playPrevious(context)
    }

    fun toggleShuffle() {
        MusicPlayerEngine.toggleShuffle()
    }
    
    fun stopPlayback() {
        MusicPlayerEngine.stopAiPlayback()
        Logger.info("Остановка воспроизведения (из UI)", tag = "Player")
        MusicPlayerEngine.release()
    }

    fun seekTo(positionMs: Long) {
        MusicPlayerEngine.seekTo(positionMs)
    }

    override fun onCleared() {
        super.onCleared()
        // Note: we keeping player instances connected, but we can call general releases if necessary.
    }

}

// ViewModel factory for simple injection
class MusicViewModelFactory(
    private val context: Context,
    private val repository: TrackRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MusicViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MusicViewModel(context, repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
