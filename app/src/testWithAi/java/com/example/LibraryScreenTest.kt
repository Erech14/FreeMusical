package com.example

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.*
import com.example.player.MusicPlayerEngine
import com.example.player.MusicViewModel
import com.example.player.MusicViewModelFactory
import com.example.player.RecommenderManager
import com.example.player.localai.EmbeddingIndex
import com.example.player.localai.MusicnnEncoder
import com.example.ui.MainScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.util.ArtworkDiskCache
import com.example.util.SmartImageLoader
import com.example.util.artworkKey
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Реальные Room, ViewModel и MainScreen. Подменён только ответ папки SAF. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi", sdk = [36])
class LibraryScreenTest {
    @get:Rule val rule = createComposeRule()

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(file: String) {
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$file.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private fun awaitLibrary(vm: MusicViewModel) {
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.startup.value == null && !vm.isScanning.value
        }
    }

    @Test fun cachedLibraryOpensWithArtworkAndAllModes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ReflectionHelpers.setStaticField(SmartImageLoader::class.java, "instance", null)
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val folder = "primary:Media/Музыка"
        val tree = DocumentsContract.buildTreeDocumentUri("test.documents", folder)
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.getSharedPreferences("music_player_prefs", Context.MODE_PRIVATE).edit()
            .putString("selected_folder_uri", tree.toString()).putString("app_language", "Russian").putInt("app_theme", 0)
            .putBoolean("coach_tour_completed", true).putBoolean("onboarding_completed", true)
            .putBoolean("local_ai_enabled", true).putBoolean("local_ai_session", true).commit()
        RecommenderManager.init(context)
        val tracks = listOf("Октябрь", "Полночь", "Рассвет над городом", "Свет в окне", "Север",
            "Ветер", "Издалека", "Дорога домой", "Ночной поезд", "Отражение", "Линия горизонта",
            "Тёплый дождь", "На берегу", "Долгая запись", "Первый снег").mapIndexed { i, title ->
            val name = "${i + 1}_$title.mp3"
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, "$folder/$name")
            Track(uri.toString(), title, if (i % 3 == 0) "" else "Тестовый исполнитель", "Альбом",
                if (i == 13) 3_735_000 else (120L + i * 7) * 1000, name, fileSize = 100L, lastModified = 500L)
        }
        val releaseScan = CountDownLatch(1)
        val releaseOfflineScan = CountDownLatch(1)
        val provider = object : ContentProvider() {
            var lastCursor: MatrixCursor? = null
            override fun onCreate() = true
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               args: Array<out String>?, sort: String?): MatrixCursor? {
                val parent = DocumentsContract.getTreeDocumentId(uri)
                if (parent == "slow") check(releaseScan.await(10, TimeUnit.SECONDS))
                if (parent == "offline") {
                    check(releaseOfflineScan.await(10, TimeUnit.SECONDS))
                    return null
                }
                val result = MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED))
                if (parent == folder) for (track in tracks) {
                    result.addRow(arrayOf<Any>("$folder/${track.fileName}", track.fileName, "audio/mpeg",
                        track.fileSize, track.lastModified))
                }
                lastCursor = result
                return result
            }
        }
        ShadowContentResolver.registerProviderInternal("test.documents", provider)
        val db = MusicDatabase.getDatabase(context)
        runBlocking {
            db.trackDao().replaceAll(tracks)
            db.embeddingDao().save(tracks.map {
                TrackEmbedding(it.uriString, it.fileFingerprint(), MusicnnEncoder.VERSION)
                    .ready(FloatArray(MusicnnEncoder.DIMENSION) { 1f })
            })
        }
        val disk = ArtworkDiskCache(File(context.cacheDir, "artwork_cache"))
        val artwork = context.resources.openRawResource(R.drawable.ic_app_logo).use { it.readBytes() }
        tracks.forEach { disk.write(it.artworkKey, if (it == tracks.last()) artwork else null) }
        val factory = MusicViewModelFactory(context, TrackRepository(context, db.trackDao()))
        var scale by mutableFloatStateOf(1f)
        lateinit var vm: MusicViewModel
        lateinit var back: OnBackPressedDispatcher
        rule.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            vm = viewModel(factory = factory)
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MyApplicationTheme(appTheme = if (scale == 1f) 0 else 1) { MainScreen(vm) }
            }
        }
        assertEquals(tree.toString(), vm.selectedFolderUri.value)
        awaitLibrary(vm)
        assertTrue(provider.lastCursor?.isClosed == true)
        assertEquals(tracks.reversed(), vm.tracksState.value)
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            EmbeddingIndex.entries.value.size == tracks.size
        }
        val keys = tracks.map { it.uriString }
        val failedUri = keys.first()
        EmbeddingIndex.unavailable(failedUri)
        assertFalse(failedUri in EmbeddingIndex.entries.value)
        runBlocking {
            val saved = db.embeddingDao().load(listOf(failedUri)).single()
            assertNotNull(saved.readFor(tracks.first(), MusicnnEncoder.VERSION))
        }
        rule.onNodeWithTag("library_startup").assertDoesNotExist()
        // Сохранённая сессия открывается без автозапуска и ручной очереди.
        rule.onNodeWithTag("ai_player").assertIsDisplayed()
        rule.onNodeWithTag("search_input").assertDoesNotExist()
        rule.onNodeWithTag("play_button").assertIsDisplayed()
        assertNull(vm.currentTrack.value)
        capture("ai_restored")
        rule.onNodeWithTag("ai_collapse").performClick()
        assertTrue(vm.isAiSessionActive.value)
        rule.onNodeWithContentDescription("Остановить").performClick()
        assertFalse(vm.isAiSessionActive.value)
        rule.onNodeWithTag("mini_player").assertDoesNotExist()
        rule.onNodeWithTag("ai_button").assertIsEnabled().assertIsNotSelected()
        rule.onNodeWithTag("play_in_order").assertIsNotSelected()
        rule.onNodeWithTag("play_shuffle").assertIsNotSelected()
        rule.onNodeWithText("Первый снег").assertIsDisplayed()
        rule.onNodeWithText("1:02:15").assertIsDisplayed()
        assertNotNull(SmartImageLoader.getInstance(context).getFromRam(tracks.last()))
        capture("library_ru")
        val cursor = provider.lastCursor
        rule.onNodeWithTag("scan_button").performClick()
        assertNull(vm.startup.value)
        awaitLibrary(vm)
        assertNotSame(cursor, provider.lastCursor)
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            EmbeddingIndex.entries.value.keys == keys.toSet()
        }
        rule.onNodeWithTag("search_input").performTextInput("окт")
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithText("Октябрь").assertIsDisplayed()
        rule.onNodeWithText("Первый снег").assertDoesNotExist()
        tracks.forEach { track ->
            ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(context, Uri.parse(track.uriString)),
                ShadowMediaPlayer.MediaInfo(track.duration.toInt(), 10)
            )
        }
        try {
            rule.onNodeWithTag("ai_button").performClick()
            rule.waitUntil(5_000) {
                shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
                vm.isPlaying.value
            }
            rule.onNodeWithTag("ai_collapse").performClick()
            rule.onNodeWithTag("ai_button").assertIsSelected()
            assertTrue(vm.isPlaying.value)
            val playingTrack = vm.currentTrack.value
            rule.onNodeWithTag("mini_player").performClick()
            rule.onNodeWithTag("ai_player").assertIsDisplayed()
            assertEquals(playingTrack, vm.currentTrack.value)
            rule.onNodeWithTag("pause_button").assertIsDisplayed().performClick()
            rule.onNodeWithTag("play_button").assertIsDisplayed()
            val picked = checkNotNull(vm.currentTrack.value)
            rule.runOnIdle {
                vm.changeFolder()
                assertTrue(vm.isAiSessionActive.value)
                assertEquals(picked, vm.currentTrack.value)
                assertFalse(vm.isPlaying.value)
            }
            rule.onNodeWithTag("next_button").assertIsDisplayed()
            rule.onNodeWithTag("play_shuffle").assertDoesNotExist()
            rule.onNodeWithTag("search_input").assertDoesNotExist()
            rule.onNodeWithText("Плейлисты").assertDoesNotExist()
            rule.runOnIdle { back.onBackPressed() }
            rule.onNodeWithTag("ai_player").assertDoesNotExist()
            rule.onNodeWithTag("search_input").assertTextContains("окт")
            assertTrue(vm.isAiSessionActive.value)
            assertEquals(picked, vm.currentTrack.value)
            assertFalse(vm.isPlaying.value)
            rule.onNodeWithTag("play_shuffle").performClick().assertIsSelected()
            rule.onNodeWithTag("ai_button").assertIsNotSelected()
            assertFalse(vm.isAiSessionActive.value)
            rule.onNodeWithTag("play_in_order").performClick().assertIsSelected()
            assertEquals(picked, vm.currentTrack.value)
            assertFalse(vm.isPlaying.value)
            rule.onNodeWithTag("ai_button").performClick()
            rule.onNodeWithTag("ai_collapse").performClick()
            rule.onNodeWithTag("ai_button").assertIsSelected().performClick()
            rule.onNodeWithTag("play_button").assertIsDisplayed().performClick()
            rule.onNodeWithTag("ai_collapse").performClick()
            assertTrue(vm.isPlaying.value)
            rule.onNodeWithContentDescription("Остановить").performClick()
            assertFalse(vm.isPlaying.value)
            assertFalse(vm.isAiSessionActive.value)
            assertTrue(vm.aiModeEnabled.value)
            assertNull(vm.currentTrack.value)
            rule.onNodeWithTag("mini_player").assertDoesNotExist()
            rule.onNodeWithTag("play_in_order").performClick()
            rule.waitUntil(5_000) {
                shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
                vm.isPlaying.value
            }
            rule.runOnIdle { vm.togglePlayPause() }
            // Пауза сохраняет текущий трек и подсветку режима до полной остановки.
            val order = rule.onNodeWithTag("play_in_order")
            val shuffle = rule.onNodeWithTag("play_shuffle")
            order.assertIsSelected()
            shuffle.assertIsNotSelected()
            rule.onNodeWithTag("ai_button").assertIsNotSelected()
            rule.runOnIdle { vm.togglePlayPause() }
            assertTrue(vm.isPlaying.value)
            order.assertIsSelected()
            shuffle.assertIsNotSelected()
            val orderedTrack = vm.currentTrack.value
            rule.onNodeWithTag("mini_player").performClick()
            val drops = rule.onNodeWithTag("playback_drops", useUnmergedTree = true)
            drops.assertIsDisplayed()
            capture("player_ordered")
            rule.onNodeWithTag("shuffle_button").assertIsOff().performClick().assertIsOn()
            drops.assertIsDisplayed()
            assertEquals(orderedTrack, vm.currentTrack.value)
            assertTrue(vm.isPlaying.value)
            rule.onNodeWithContentDescription("Свернуть плеер").performClick()
            drops.assertDoesNotExist()
            order.assertIsNotSelected()
            shuffle.assertIsSelected()
            rule.runOnIdle { vm.togglePlayPause() }
            assertFalse(vm.isPlaying.value)
            order.assertIsNotSelected()
            shuffle.assertIsSelected()
            rule.runOnIdle { vm.setAiModeEnabled(false) }
            rule.onNodeWithTag("ai_button").assertDoesNotExist()
            shuffle.assertIsSelected()
            rule.runOnIdle { vm.togglePlayPause() }
            assertTrue(vm.isPlaying.value)
            shuffle.assertIsSelected()
            rule.runOnIdle { vm.togglePlayPause() }
            assertFalse(vm.isPlaying.value)
            shuffle.assertIsSelected()
            rule.runOnIdle { vm.stopPlayback() }
            assertNull(vm.currentTrack.value)
            order.assertIsNotSelected()
            shuffle.assertIsNotSelected()
            rule.runOnIdle { vm.setAiModeEnabled(true) }
            rule.onNodeWithTag("ai_button").assertIsNotSelected()
            rule.runOnIdle { vm.toggleShuffle() }
        } finally {
            rule.runOnIdle {
                MusicPlayerEngine.stopAiPlayback()
                MusicPlayerEngine.release()
            }
        }
        rule.onNodeWithTag("search_input").performTextClearance()
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithText("Плейлисты").performClick()
        rule.onNodeWithText("Музыка").assertIsDisplayed()
        capture("playlists_ru")
        rule.runOnIdle { vm.setAppTheme(1); scale = 1.5f }
        rule.onNodeWithText("Настройки").performClick()
        rule.onNodeWithText("Язык").assertIsDisplayed()
        capture("settings_large")
        rule.onNodeWithText("ИИ-подбор").performScrollTo().performClick()
        rule.onNodeWithText("Индексация на устройстве").assertIsDisplayed()
        capture("settings_ai")
        rule.onNodeWithContentDescription("Назад").performClick()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Логи приложения и API"))
        rule.onNodeWithText("Логи приложения и API").performScrollTo().performClick()
        rule.onNodeWithText("Все").assertIsDisplayed()
        capture("logs_large")
        rule.onNodeWithContentDescription("Закрыть").performClick()
        rule.runOnIdle { vm.setAppTheme(0); scale = 1f }
        rule.onNodeWithText("Главная").performClick()

        val offline = DocumentsContract.buildTreeDocumentUri("test.documents", "offline")
        // Проверяем быстрый возврат в исходную папку до ответа второго провайдера.
        rule.runOnIdle {
            vm.selectFolder(offline)
            assertTrue(EmbeddingIndex.entries.value.isEmpty())
            assertTrue(vm.tracksState.value.isEmpty())
            vm.selectFolder(tree)
            releaseOfflineScan.countDown()
        }
        awaitLibrary(vm)
        rule.onNodeWithText("Первый снег").assertIsDisplayed()
        val offlineUri = DocumentsContract.buildDocumentUriUsingTree(offline, "unavailable").toString()
        val offlineKeys = listOf(offlineUri)
        runBlocking {
            db.embeddingDao().save(listOf(TrackEmbedding(offlineUri, "1:2:3", MusicnnEncoder.VERSION)
                .ready(FloatArray(200) { 1f })))
        }
        for (next in listOf(offline, DocumentsContract.buildTreeDocumentUri("test.documents", "empty"))) {
            rule.runOnIdle { vm.selectFolder(next) }
            awaitLibrary(vm)
            rule.waitUntil(5_000) {
                shadowOf(Looper.getMainLooper()).idle()
                vm.tracksState.value.isEmpty()
            }
            rule.onNodeWithText("Библиотека пуста").assertIsDisplayed()
            rule.onNodeWithTag("play_in_order").assertIsNotEnabled()
            rule.onNodeWithTag("play_shuffle").assertIsNotEnabled()
            rule.onNodeWithTag("ai_button").assertIsNotEnabled()
            rule.onNodeWithTag("library_startup").assertDoesNotExist()
            rule.onNodeWithText("Первый снег").assertDoesNotExist()
            rule.waitUntil(5_000) {
                shadowOf(Looper.getMainLooper()).idle()
                EmbeddingIndex.entries.value.isEmpty()
            }
            if (next == offline) {
                rule.runOnIdle {
                    vm.addPlaylist("Недоступная папка", offline)
                    vm.deletePlaylist(vm.playlists.value.last().id)
                }
                // Пока папка открыта, даже после удаления плейлиста индекс остаётся.
                runBlocking { assertEquals(1, db.embeddingDao().load(offlineKeys).size) }
            }
        }
        rule.waitUntil(5_000) {
            runBlocking { db.embeddingDao().load(offlineKeys).isEmpty() }
        }
        // Обе смены папки сохранили готовые векторы. Удаление дубликата
        // плейлиста не должно затрагивать дерево, которое использует основной.
        rule.runOnIdle {
            vm.addPlaylist("Дубликат", tree.buildUpon().appendQueryParameter("mode", "read").build())
            vm.deletePlaylist(vm.playlists.value.last().id)
        }
        runBlocking { assertEquals(keys.size, db.embeddingDao().load(keys).size) }
        capture("empty_library")
        try {
            rule.runOnIdle {
                vm.selectFolder(DocumentsContract.buildTreeDocumentUri("test.documents", "slow"))
                assertNotNull(vm.startup.value)
            }
            rule.onNodeWithTag("library_startup").assertIsDisplayed()
            // Снимаем конкретный кадр вращения пластинки, не ждём конца анимации.
            rule.mainClock.autoAdvance = false
            shadowOf(Looper.getMainLooper()).idleFor(2_100, TimeUnit.MILLISECONDS)
            rule.mainClock.advanceTimeBy(64)
            assertTrue(vm.isScanning.value)
            assertNull(vm.startup.value)
            rule.onNodeWithTag("library_startup").assertDoesNotExist()
            capture("slow_folder")
            rule.onNodeWithText("Сканирование…").assertIsDisplayed()
            rule.onNodeWithText("Настройки").assertIsDisplayed()
        } finally {
            releaseScan.countDown()
            rule.mainClock.autoAdvance = true
        }
        awaitLibrary(vm)
    }
}
