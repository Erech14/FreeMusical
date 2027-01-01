package com.example.player

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.MusicDatabase
import com.example.data.Track
import com.example.data.TrackEmbedding
import com.example.data.fileFingerprint
import com.example.player.localai.EmbeddingIndex
import com.example.player.localai.MusicnnEncoder
import com.example.util.ArtworkDiskCache
import com.example.util.SmartImageLoader
import com.example.util.artworkKey
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowMediaPlayer.State
import org.robolectric.shadows.ShadowMediaSession
import org.robolectric.shadows.util.DataSource
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class PlaybackTransitionsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val engine get() = MusicPlayerEngine
    private val main get() = shadowOf(Looper.getMainLooper())
    private val players = mutableListOf<ShadowMediaPlayer>()
    private val tracks = (1..3).map { id ->
        Track(
            uriString = "content://test.music/tracks/$id",
            title = "Трек $id",
            artist = "Исполнитель $id",
            album = "Альбом",
            duration = 4_000L,
            fileName = "$id.mp3"
        )
    }

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        shadowOf(app).clearStartedServices()
        val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
        shadowOf(audio).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        // Движок сам создаёт MediaPlayer и устанавливает все обработчики.
        ShadowMediaPlayer.setCreateListener { _, shadow -> players.add(shadow) }
        tracks.forEach { track ->
            ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(app, Uri.parse(track.uriString)),
                ShadowMediaPlayer.MediaInfo(track.duration.toInt(), PREPARE_MS.toInt())
            )
        }
        if (engine.isShuffleEnabled.value) engine.toggleShuffle()
        engine.setPlaylist(tracks)
    }

    @After
    fun tearDown() {
        EmbeddingIndex.update(app, emptyList(), enabled = false)
        engine.stopAiPlayback()
        if (RecommenderManager.aiModeEnabled.value) RecommenderManager.setAiModeEnabled(false)
        engine.release()
        engine.setPlaylist(emptyList())
        main.idle()
        ShadowMediaPlayer.setCreateListener(null)
    }

    @Test
    fun playTrackStartsAfterPreparationAndResumesFromPausedPosition() {
        engine.playTrack(app, tracks[1])
        assertEquals(State.PREPARING, players.single().state)
        assertFalse(engine.isPlaying.value)
        advance(PREPARE_MS)
        assertPlaying(tracks[1], 1)

        advance(600)
        val player = players.single()
        assertTrue(engine.currentPosition.value > 0)
        engine.pause()
        assertEquals(State.PAUSED, player.state)
        assertFalse(engine.isPlaying.value)
        val pausedAt = player.currentPositionRaw
        advance(tracks[1].duration)
        assertEquals(pausedAt, player.currentPositionRaw)
        assertEquals(tracks[1], engine.currentTrack.value)

        engine.play(app)
        advance(200)
        assertSame(player, players.single())
        assertPlaying(tracks[1], 1)
        assertTrue(player.currentPositionRaw > pausedAt)
    }

    @Test
    fun allModeChangesKeepTheSamePlayerPositionAndPauseState() {
        RecommenderManager.setAiModeEnabled(true)
        start(1)
        advance(600)
        val player = players.single()
        val position = player.currentPositionRaw
        assertTrue(position > 0)

        fun checkMode(ai: Boolean, shuffle: Boolean, playing: Boolean) {
            assertEquals(ai, RecommenderManager.isAiSessionActive())
            assertEquals(shuffle, engine.isShuffleEnabled.value)
            assertSame(player, players.single())
            assertEquals(tracks[1], engine.currentTrack.value)
            assertEquals(position, player.currentPositionRaw)
            assertEquals(playing, engine.isPlaying.value)
            assertEquals(playing, player.isReallyPlaying)
        }

        for (playing in listOf(true, false)) {
            if (!playing) engine.pause()
            engine.selectQueueMode(app, shuffle = true)
            checkMode(ai = false, shuffle = true, playing = playing)
            engine.startAiPlayback(app)
            checkMode(ai = true, shuffle = true, playing = playing)
            engine.selectQueueMode(app, shuffle = false)
            checkMode(ai = false, shuffle = false, playing = playing)
            engine.startAiPlayback(app)
            checkMode(ai = true, shuffle = false, playing = playing)
            engine.selectQueueMode(app, shuffle = true)
            checkMode(ai = false, shuffle = true, playing = playing)
            engine.selectQueueMode(app, shuffle = false)
            checkMode(ai = false, shuffle = false, playing = playing)
        }
        engine.playNext(app)
        advance(PREPARE_MS)
        assertPlaying(tracks[2], 2)
    }

    @Test
    fun switchingModesDuringFirstPreparationKeepsTheRequestedTrack() {
        RecommenderManager.setAiModeEnabled(true)
        engine.playTrack(app, tracks[1])
        engine.selectQueueMode(app, shuffle = true)
        engine.startAiPlayback(app)
        engine.selectQueueMode(app, shuffle = false)
        advance(PREPARE_MS)
        assertEquals(1, players.size)
        assertPlaying(tracks[1], 1)
    }

    @Test
    fun switchingToOrderedDuringAiSkipFinishesTheSkipOnce() {
        RecommenderManager.setAiModeEnabled(true)
        start(1)
        engine.startAiPlayback(app)
        engine.playNext(app)
        engine.selectQueueMode(app, shuffle = false)
        advance(PREPARE_MS)
        assertEquals(2, players.size)
        assertPlaying(tracks[2], 2)
    }

    @Test
    fun nextAndPreviousWrapAroundAndReleaseOldPlayers() {
        start(2)
        engine.playNext(app)
        advance(PREPARE_MS)
        assertPlaying(tracks[0], 0)
        engine.playPrevious(app)
        advance(PREPARE_MS)
        assertPlaying(tracks[2], 2)
        engine.playPrevious(app)
        advance(PREPARE_MS)
        assertPlaying(tracks[1], 1)
        assertEquals(4, players.size)
    }

    @Test
    fun historyFollowsPlaybackIncludingPauseResumeAndRepeatedSelection() {
        runBlocking { ListeningStatsManager.clearStats() }
        engine.playTrack(app, tracks[2])
        advance(PREPARE_MS / 2)
        start(0)
        advance(1100)
        engine.pause()
        engine.play(app)
        advance(200)
        engine.playNext(app)
        advance(PREPARE_MS)
        engine.playPrevious(app)
        advance(PREPARE_MS)
        start(0)
        advance(tracks[0].duration + PREPARE_MS)
        engine.release()

        val plays = JSONArray(runBlocking { ListeningStatsManager.exportJson() })
        assertEquals(5, plays.length())
        assertEquals(
            listOf("NEXT", "PREVIOUS", "TRACK_SELECTED", "COMPLETED", "MANUAL_STOP"),
            (0 until plays.length()).map { plays.getJSONObject(it).getString("end_reason") }
        )
        val first = plays.getJSONObject(0)
        assertEquals(tracks[0].uriString, first.getString("track_id"))
        assertTrue(first.getLong("position_ms") in 1000L..1500L)
        val pauses = first.getJSONArray("pauses")
        assertEquals(1, pauses.length())
        assertEquals("MANUAL", pauses.getJSONObject(0).getString("reason"))
        assertFalse(pauses.getJSONObject(0).isNull("ended_at_ms"))
        assertEquals(tracks[0].duration, plays.getJSONObject(3).getLong("position_ms"))
    }

    @Test
    fun historyStartsOnlyAfterFocusAndRecordsPlaybackFailure() {
        runBlocking { ListeningStatsManager.clearStats() }
        val audio = shadowOf(requireNotNull(app.getSystemService(AudioManager::class.java)))
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        engine.playTrack(app, tracks[0])
        advance(PREPARE_MS)
        assertNull(runBlocking { ListeningStatsManager.exportJson() })
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        engine.play(app)
        advance(1100)
        players.single().invokeErrorListener(1, -1004)
        engine.release()
        val plays = JSONArray(runBlocking { ListeningStatsManager.exportJson() })
        assertEquals(1, plays.length())
        assertEquals("PLAYBACK_ERROR", plays.getJSONObject(0).getString("end_reason"))
        assertTrue(plays.getJSONObject(0).getLong("position_ms") > 0)
    }

    @Test
    fun naturalCompletionAdvancesExactlyOnce() {
        start(0)
        // Событие завершения планирует сам ShadowMediaPlayer на конце аудиозаписи.
        advance(tracks[0].duration - 1)
        assertPlaying(tracks[0], 0)
        advance(1 + PREPARE_MS)
        assertPlaying(tracks[1], 1)
        assertEquals(2, players.size)
    }

    @Test
    fun replacingQueueKeepsCurrentPlayerAndUsesNewPositionForNext() {
        start(1)
        val current = players.single()
        engine.setPlaylist(listOf(tracks[1], tracks[0]))
        main.idle()
        assertEquals(2, engine.playlistSize)
        assertSame(current, players.single())
        assertPlaying(tracks[1], 0)
        engine.playNext(app)
        advance(PREPARE_MS)
        assertPlaying(tracks[0], 1)

        // Текущего трека больше нет в очереди. Старый индекс нельзя переносить.
        engine.setPlaylist(listOf(tracks[2], tracks[1]))
        assertPlaying(tracks[0], -1)
        engine.playNext(app)
        advance(PREPARE_MS)
        assertPlaying(tracks[2], 0)
    }

    @Test
    fun newSelectionSupersedesTrackStillPreparing() {
        engine.playTrack(app, tracks[0])
        advance(PREPARE_MS / 2)
        engine.playTrack(app, tracks[2])
        advance(PREPARE_MS / 2)
        assertFalse(engine.isPlaying.value)
        assertEquals(State.END, players.first().state)
        advance(PREPARE_MS / 2)
        assertPlaying(tracks[2], 2)
    }

    @Test
    fun serviceTracksPlaybackPausesAndStopsWhenEngineIsReleased() {
        start(0)
        // Robolectric регистрирует запуск сервиса, жизненный цикл запускаем явно.
        val intent = requireNotNull(shadowOf(app).nextStartedService)
        assertEquals(PlaybackService::class.java.name, intent.component?.className)
        val controller = Robolectric.buildService(PlaybackService::class.java, intent).create()
        try {
            controller.startCommand(0, 1)
            val service = shadowOf(controller.get())
            main.idle()
            assertFalse(service.isForegroundStopped)
            val first = service.lastForegroundNotification.extras
            assertEquals(tracks[0].title, first.getString(Notification.EXTRA_TITLE))

            engine.pause()
            main.idle()
            assertTrue(service.isForegroundStopped)
            assertFalse(service.isLastForegroundNotificationAttached)
            assertFalse(service.isStoppedBySelf)

            engine.play(app)
            main.idle()
            assertFalse(service.isForegroundStopped)
            assertTrue(service.isLastForegroundNotificationAttached)
            engine.playNext(app)
            advance(PREPARE_MS)
            assertPlaying(tracks[1], 1)
            val extras = service.lastForegroundNotification.extras
            assertEquals(tracks[1].title, extras.getString(Notification.EXTRA_TITLE))
            assertEquals(tracks[1].artist, extras.getString(Notification.EXTRA_TEXT))

            engine.release()
            main.idle()
            assertTrue(service.isStoppedBySelf)
            assertTrue(service.isForegroundStopped)
            assertNull(engine.currentTrack.value)
            assertEquals(State.END, players.last().state)
        } finally {
            controller.destroy()
        }
    }

    // У Robolectric нет системной службы MediaSession. Проверяем данные,
    // которые движок передал Android, до пересылки через Binder.
    @Implements(MediaSession::class)
    class RecordingSession : ShadowMediaSession() {
        var lastMetadata: MediaMetadata? = null
            private set
        var playback: PlaybackState? = null
            private set

        @Implementation
        fun setMetadata(value: MediaMetadata?) { lastMetadata = value }

        @Implementation
        fun setPlaybackState(value: PlaybackState?) { playback = value }
    }

    @Test
    @Config(shadows = [RecordingSession::class])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun notificationFetchesUnseenArtworkFromDiskAndDropsItOnTrackChange() {
        // У каждого теста свой каталог приложения, а статические поля могут пережить тест.
        ReflectionHelpers.setStaticField(SmartImageLoader::class.java, "instance", null)
        val loader = SmartImageLoader.getInstance(app)
        val disk = ArtworkDiskCache(File(app.cacheDir, "artwork_cache"))
        val bytes = ByteArrayOutputStream().use {
            Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            it.toByteArray()
        }
        disk.write(tracks[2].artworkKey, bytes)
        disk.write(tracks[0].artworkKey, null)
        assertNull(loader.getFromRam(tracks[2]))
        start(2)
        val intent = requireNotNull(shadowOf(app).nextStartedService)
        val controller = Robolectric.buildService(PlaybackService::class.java, intent).create()
        try {
            controller.startCommand(0, 1)
            val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
            val session = shadowOf(requireNotNull(engine.mediaSession)) as RecordingSession
            runBlocking {
                withTimeout(5_000) {
                    while (notifications.getNotification(1)?.getLargeIcon() == null) {
                        main.idle()
                        delay(5)
                    }
                }
            }
            assertEquals(72, session.lastMetadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)?.width)
            engine.playNext(app)
            advance(PREPARE_MS)
            assertPlaying(tracks[0], 0)
            assertEquals(tracks[0].title, session.lastMetadata?.getString(MediaMetadata.METADATA_KEY_TITLE))
            assertNull(session.lastMetadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
            assertNull(shadowOf(controller.get()).lastForegroundNotification.getLargeIcon())
        } finally {
            controller.destroy()
        }
    }

    @Test
    @Config(shadows = [RecordingSession::class])
    fun aiRestrictsManualAndSystemControlsEvenInFallbackAndRestoresThemOnExit() {
        RecommenderManager.setAiModeEnabled(true)
        start(0)
        val session = shadowOf(requireNotNull(engine.mediaSession)) as RecordingSession
        val basic = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT
        val all = basic or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
        assertEquals(all, session.playback?.actions)
        engine.startAiPlayback(app)
        assertEquals(basic, session.playback?.actions)

        engine.togglePlayPause(app)
        assertFalse(engine.isPlaying.value)
        engine.togglePlayPause(app)
        assertPlaying(tracks[0], 0)
        engine.playNext(app)
        awaitPlayerCount(2)
        advance(PREPARE_MS + 600)
        assertTrue(RecommenderManager.fallbackActive.value)
        assertEquals(basic, session.playback?.actions)

        val position = engine.currentPosition.value
        engine.seekTo(3_000)
        engine.toggleShuffle()
        engine.playPrevious(app)
        engine.playTrack(app, tracks[2].copy(uriString = "content://test.music/other"))
        assertEquals(2, players.size)
        assertEquals(tracks.size, engine.playlistSize)
        assertEquals(position, engine.currentPosition.value)
        assertFalse(engine.isShuffleEnabled.value)
        assertPlaying(tracks[1], 1)

        engine.stopAiPlayback()
        assertEquals(all, session.playback?.actions)
        assertPlaying(tracks[1], 1)
        assertEquals(position, engine.currentPosition.value)
        engine.seekTo(2_000)
        assertEquals(2_000L, engine.currentPosition.value)
        engine.playPrevious(app)
        advance(PREPARE_MS)
        assertPlaying(tracks[0], 0)
    }

    @Test
    fun aiWithoutEmbeddingsPreservesCurrentTrackAndFallsBackOnNext() {
        start(0)
        val current = players.single()
        RecommenderManager.setAiModeEnabled(true)
        assertFalse(RecommenderManager.sessionActive.value)
        engine.startAiPlayback(app)
        advance(PREPARE_MS)
        assertTrue(RecommenderManager.sessionActive.value)
        assertSame(current, players.single())
        assertPlaying(tracks[0], 0)

        // У тестовых URI нет эмбеддингов. Выбор должен продолжить обычную очередь.
        engine.playNext(app)
        awaitPlayerCount(2)
        advance(PREPARE_MS)
        assertPlaying(tracks[1], 1)
        assertEquals(2, players.size)
        assertTrue(RecommenderManager.sessionActive.value)
        assertTrue(RecommenderManager.fallbackActive.value)
        engine.stopAiPlayback()
        main.idle()
        assertFalse(RecommenderManager.sessionActive.value)
        assertFalse(RecommenderManager.fallbackActive.value)
        assertPlaying(tracks[1], 1)
    }

    @Test
    fun aiPlaysReadyTrackChosenOutsideSequentialOrder() {
        val indexed = tracks.last()
        val db = MusicDatabase.getDatabase(app)
        runBlocking {
            db.trackDao().insertTracks(listOf(indexed))
            db.embeddingDao().save(listOf(
                TrackEmbedding(indexed.uriString, indexed.fileFingerprint(), MusicnnEncoder.VERSION)
                    .ready(FloatArray(200).apply { this[0] = 1f })
            ))
            EmbeddingIndex.update(app, listOf(indexed), enabled = true)
            withTimeout(5_000) {
                while (EmbeddingIndex.progress.value.ready != 1) {
                    main.idle()
                    delay(5)
                }
            }
        }
        RecommenderManager.setAiModeEnabled(true)
        start(0)
        engine.startAiPlayback(app)
        engine.playNext(app)
        awaitPlayerCount(2)
        advance(PREPARE_MS)
        assertPlaying(indexed, 2)
        assertFalse(RecommenderManager.fallbackActive.value)
    }

    private fun awaitPlayerCount(count: Int) = runBlocking {
        withTimeout(5_000) {
            main.idle()
            while (players.size < count) {
                delay(5)
                main.idle()
            }
        }
    }

    private fun start(index: Int) {
        engine.playTrack(app, tracks[index])
        advance(PREPARE_MS)
        assertPlaying(tracks[index], index)
    }

    private fun advance(ms: Long) = main.idleFor(ms, TimeUnit.MILLISECONDS)

    private fun assertPlaying(track: Track, index: Int) {
        assertNull(engine.hasMediaError.value)
        assertEquals(track, engine.currentTrack.value)
        assertEquals(index, engine.playlistIndex)
        assertTrue(engine.isPlaying.value)
        assertEquals(track.duration, engine.duration.value)
        val current = players.last()
        assertEquals(Uri.parse(track.uriString), current.sourceUri)
        assertEquals(State.STARTED, current.state)
        assertTrue(current.isReallyPlaying)
        players.dropLast(1).forEach { assertEquals(State.END, it.state) }
    }

    private companion object {
        const val PREPARE_MS = 20L
    }
}
