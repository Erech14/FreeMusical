package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.example.data.Track
import com.example.ui.Logger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * L1 — готовые Bitmap, L2 — сжатые миниатюры, L3 — файлы между запусками.
 * При старте в память попадает только начало списка, затем — окно прокрутки.
 */
class SmartImageLoader internal constructor(
    private val disk: ArtworkDiskCache,
    private val readPicture: (String) -> ByteArray?
) {
    companion object {
        const val THUMBNAIL_SIZE = 200
        internal const val FIRST_PAGE = 10
        private const val FAILED_RETRY_DELAY_MS = 30_000L

        @Volatile private var instance: SmartImageLoader? = null

        fun getInstance(context: Context): SmartImageLoader =
            instance ?: synchronized(this) {
                val app = context.applicationContext
                instance ?: SmartImageLoader(ArtworkDiskCache(File(app.cacheDir, "artwork_cache"))) {
                    readEmbeddedPicture(app, it)
                }.also { instance = it }
            }

        // Ограничиваем число одновременных декодирований при флинге.
        private val decodeDispatcher = Executors.newFixedThreadPool(2) { task ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                task.run()
            }, "cover-decode").apply { isDaemon = true }
        }.asCoroutineDispatcher()

        /** null только после успешного чтения файла без встроенной картинки. */
        private fun readEmbeddedPicture(context: Context, uriString: String): ByteArray? {
            val retriever = MediaMetadataRetriever()
            try {
                val uri = Uri.parse(uriString)
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IOException("Не удалось открыть аудиофайл")
                return pfd.use {
                    retriever.setDataSource(it.fileDescriptor)
                    retriever.embeddedPicture
                }
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    private val memoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val decoded = object : LruCache<ArtworkKey, Bitmap>((memoryKb / 8).coerceAtMost(24 * 1024)) {
        override fun sizeOf(key: ArtworkKey, value: Bitmap) = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }
    private val compressed = object : LruCache<ArtworkKey, ByteArray>((memoryKb / 8).coerceAtMost(48 * 1024)) {
        override fun sizeOf(key: ArtworkKey, value: ByteArray) = (value.size / 1024).coerceAtLeast(1)
    }
    private val noArtwork = ConcurrentHashMap.newKeySet<ArtworkKey>()
    private val failedUntil = ConcurrentHashMap<ArtworkKey, Long>()
    // Один крупный оригинал для раскрытого плеера, отдельно от миниатюр списка.
    @Volatile private var detailed: Pair<ArtworkKey, Bitmap>? = null
    val cacheVersion = mutableIntStateOf(0)

    // Строка, прогрев и prefetch могут встретиться на одном треке. Ожидающий
    // повторно проверит кэш даже при отмене первого запроса из-за скролла.
    private val locks = Array(64) { Mutex() }
    private fun lockFor(key: ArtworkKey) = locks[key.hashCode() and (locks.size - 1)]
    private val prefetchGeneration = AtomicInteger()
    private val storageScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _isScrolling = MutableStateFlow(false)
    val isScrolling: StateFlow<Boolean> = _isScrolling.asStateFlow()

    fun setScrolling(scrolling: Boolean) { _isScrolling.value = scrolling }

    suspend fun awaitScrollIdle() {
        if (_isScrolling.value) _isScrolling.first { !it }
    }

    fun getFromRam(track: Track): Bitmap? = decoded.get(track.artworkKey)

    /** Быстрый путь не открывает аудиофайлы, в том числе при прокрутке. */
    private suspend fun loadFast(key: ArtworkKey, version: Int): Bitmap? {
        decoded.get(key)?.let { return it }
        if (key in noArtwork) return null
        return withContext(decodeDispatcher) {
            lockFor(key).withLock {
                decoded.get(key)?.let { return@withLock it }
                if (key in noArtwork || version != cacheVersion.intValue) return@withLock null
                val bytes = compressed.get(key) ?: disk.read(key) ?: return@withLock null
                val bitmap = if (bytes.isEmpty()) null else decode(bytes, THUMBNAIL_SIZE)
                synchronized(disk) {
                    if (version != cacheVersion.intValue) return@withLock null
                    when {
                        bytes.isEmpty() -> noArtwork.add(key)
                        bitmap == null -> {
                            compressed.remove(key)
                            disk.invalidate(key)
                        }
                        else -> {
                            compressed.put(key, bytes)
                            decoded.put(key, bitmap)
                        }
                    }
                }
                bitmap
            }
        }
    }

    suspend fun loadCover(track: Track): Bitmap? {
        val key = track.artworkKey
        val version = cacheVersion.intValue
        loadFast(key, version)?.let { return it }
        return extractIfMissing(key, version)
    }

    private suspend fun extractIfMissing(key: ArtworkKey, version: Int): Bitmap? {
        if (key in noArtwork || retryLater(key)) return null
        return withContext(decodeDispatcher) {
            awaitScrollIdle()
            lockFor(key).withLock {
                decoded.get(key)?.let { return@withLock it }
                if (key in noArtwork || retryLater(key) || version != cacheVersion.intValue) return@withLock null
                awaitScrollIdle()
                try {
                    val picture = readPicture(key.uri)
                    val bitmap = picture?.let {
                        val original = decode(it, THUMBNAIL_SIZE) ?: throw IOException("Повреждённая обложка")
                        scaleToThumbnail(original)
                    }
                    val bytes = bitmap?.let(::encodeJpeg)
                    store(key, version, bitmap, bytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    synchronized(disk) {
                        if (version == cacheVersion.intValue) {
                            failedUntil[key] = android.os.SystemClock.elapsedRealtime() + FAILED_RETRY_DELAY_MS
                        }
                    }
                    Logger.warn("Не удалось извлечь обложку: ${e.message}", tag = "Covers")
                    null
                }
            }
        }
    }

    // Очистка из настроек не должна возвращать в кэш результат старого запроса.
    private fun store(key: ArtworkKey, version: Int, bitmap: Bitmap?, bytes: ByteArray?): Bitmap? = synchronized(disk) {
        if (version != cacheVersion.intValue) return@synchronized null
        failedUntil.remove(key)
        if (bitmap == null) {
            noArtwork.add(key)
            disk.write(key, null)
        } else {
            decoded.put(key, bitmap)
            if (bytes != null) {
                compressed.put(key, bytes)
                disk.write(key, bytes)
            }
        }
        bitmap
    }

    private fun retryLater(key: ArtworkKey): Boolean =
        (failedUntil[key] ?: 0L) > android.os.SystemClock.elapsedRealtime()

    internal suspend fun loadDetailed(track: Track): Bitmap? {
        val key = track.artworkKey
        val version = cacheVersion.intValue
        detailed?.takeIf { it.first == key }?.let { return it.second }
        awaitScrollIdle()
        return withContext(decodeDispatcher) {
            try {
                val bitmap = readPicture(key.uri)?.let { decode(it, 1024) }
                synchronized(disk) {
                    if (!isActive || cacheVersion.intValue != version) return@synchronized null
                    if (bitmap != null) detailed = key to bitmap
                    bitmap
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.warn("Не удалось открыть крупную обложку: ${e.message}", tag = "Covers")
                null
            }
        }
    }

    /** Только RAM/диск. Устаревший пакет не задерживает новое окно при флинге. */
    fun prefetchCovers(tracks: List<Track>) {
        val generation = prefetchGeneration.incrementAndGet()
        val version = cacheVersion.intValue
        storageScope.launch {
            for (track in tracks) {
                if (generation != prefetchGeneration.get()) return@launch
                loadFast(track.artworkKey, version)
            }
        }
    }

    /**
     * Сначала готовим первое окно списка. Для остальных треков проверяем только
     * имена файлов и заполняем пропуски в фоне, не декодируя всю медиатеку.
     */
    suspend fun preloadCovers(
        tracks: List<Track>,
        onFirstPage: (done: Int, total: Int) -> Unit = { _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val version = cacheVersion.intValue
        val total = minOf(FIRST_PAGE, tracks.size)
        val pending = ArrayList<ArtworkKey>(total)
        repeat(total) { index ->
            ensureActive()
            if (version != cacheVersion.intValue) return@withContext
            val key = tracks[index].artworkKey
            if (loadFast(key, version) == null && key !in noArtwork && !retryLater(key)) pending.add(key)
        }
        // Готовые JPEG и отметки об отсутствии обложки не попадают в счётчик.
        // На повторном запуске не мелькает ложный прогресс от 0 до 10.
        onFirstPage(0, pending.size)
        pending.forEachIndexed { index, key ->
            ensureActive()
            if (version != cacheVersion.intValue) return@withContext
            extractIfMissing(key, version)
            onFirstPage(index + 1, pending.size)
        }
        if (total == tracks.size) return@withContext

        val names = disk.snapshot()
        var skipped = 0
        for (index in total until tracks.size) {
            ensureActive()
            if (version != cacheVersion.intValue) return@withContext
            val track = tracks[index]
            val key = track.artworkKey
            if (key in noArtwork || disk.contains(names, key)) {
                skipped++
                continue
            }
            awaitScrollIdle()
            if (version != cacheVersion.intValue) return@withContext
            loadCover(track)
        }
        Logger.debug("Обложки: первое окно $total, уже в кэше за его пределами $skipped", tag = "Covers")
    }

    private fun scaleToThumbnail(bitmap: Bitmap): Bitmap {
        if (bitmap.width <= THUMBNAIL_SIZE && bitmap.height <= THUMBNAIL_SIZE) return bitmap
        // Сохраняем пропорции: раньше обложка растягивалась в квадрат 200x200.
        val ratio = minOf(
            THUMBNAIL_SIZE.toFloat() / bitmap.width.toFloat(),
            THUMBNAIL_SIZE.toFloat() / bitmap.height.toFloat()
        )
        val targetWidth = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val targetHeight = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        if (targetWidth == bitmap.width && targetHeight == bitmap.height) return bitmap
        return try {
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        } catch (e: Exception) {
            bitmap
        }
    }

    private fun encodeJpeg(bitmap: Bitmap): ByteArray? {
        return try {
            ByteArrayOutputStream().use { out ->
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) out.toByteArray() else null
            }
        } catch (e: Exception) {
            Logger.warn("Не удалось закодировать обложку: ${e.message}", tag = "Covers")
            null
        }
    }

    private fun decode(data: ByteArray, target: Int): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inSampleSize = 1
        }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        // У панорамных обложек ограничиваем и длинную сторону.
        val longest = maxOf(options.outWidth, options.outHeight)
        while (longest / options.inSampleSize >= target * 2) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        options.inPreferredConfig = if (target == THUMBNAIL_SIZE) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }

    fun clearCache() = synchronized(disk) {
        prefetchGeneration.incrementAndGet()
        disk.clear()
        decoded.evictAll()
        compressed.evictAll()
        detailed = null
        noArtwork.clear()
        failedUntil.clear()
        cacheVersion.intValue++
        Logger.info("Кэш обложек очищен (RAM + диск)", tag = "Covers")
    }
}

@Composable
fun rememberSmartCover(track: Track?, detailed: Boolean = false): Bitmap? {
    if (track == null) return null
    val context = LocalContext.current
    val loader = remember(context) { SmartImageLoader.getInstance(context) }
    val version = loader.cacheVersion.intValue
    val key = remember(track) { track.artworkKey }
    var bitmap by remember(key, version, detailed) { mutableStateOf(loader.getFromRam(track)) }
    LaunchedEffect(key, version, detailed) {
        val thumbnail = bitmap ?: loader.loadCover(track) ?: return@LaunchedEffect
        bitmap = thumbnail
        if (detailed && maxOf(thumbnail.width, thumbnail.height) >= SmartImageLoader.THUMBNAIL_SIZE) {
            loader.loadDetailed(track)?.let { bitmap = it }
        }
    }
    return bitmap
}
