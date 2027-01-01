package com.example.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import com.example.MainActivity
import com.example.data.Track
import com.example.ui.Logger
import com.example.ui.Strings
import com.example.util.SmartImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class PlaybackService : Service() {
    // Собственный scope сервиса: отменяется в onDestroy, чтобы не оставлять
    // висящую подписку на состояние плеера после остановки сервиса.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val CHANNEL_ID = "playback_channel"

    override fun onCreate() {
        super.onCreate()
        Logger.debug("PlaybackService создан", tag = "Service")
        createNotificationChannel()

        val loader = SmartImageLoader.getInstance(this)
        val notifications = getSystemService(NotificationManager::class.java)
        serviceScope.launch {
            var artworkJob: Job? = null
            combine(
                MusicPlayerEngine.currentTrack,
                MusicPlayerEngine.isPlaying
            ) { track, isPlaying ->
                Pair(track, isPlaying)
            }.collect { (track, isPlaying) ->
                artworkJob?.cancel()
                if (track != null) {
                    val artwork = loader.getFromRam(track)
                    val notification = buildNotification(track, artwork)
                    // startForeground вызываем всегда первым: сервис запущен через
                    // startForegroundService, и Android требует это в течение 5 секунд,
                    // даже если пользователь успел поставить трек на паузу.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                    } else {
                        startForeground(1, notification)
                    }
                    if (!isPlaying) {
                        notifications.notify(1, notification)
                        // DETACH оставляет уведомление видимым, снимая с него статус foreground.
                        stopForeground(STOP_FOREGROUND_DETACH)
                    }
                    // При случайном переходе трек может быть далеко за видимой частью списка.
                    // Не задерживаем startForeground чтением миниатюры с диска.
                    if (artwork == null) {
                        artworkJob = launch artwork@{
                            val cover = loader.loadCover(track) ?: return@artwork
                            if (track == MusicPlayerEngine.currentTrack.value) {
                                MusicPlayerEngine.updateMediaSessionMetadata(track, cover)
                                notifications.notify(1, buildNotification(track, cover))
                            }
                        }
                    }
                    Logger.debug("Уведомление обновлено: '${track.title}' (playing=$isPlaying)", tag = "Service")
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Media Playback",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(track: Track, artwork: Bitmap?): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val language = getSharedPreferences("music_player_prefs", MODE_PRIVATE)
            .getString("app_language", "Cute Russian") ?: "Cute Russian"
        val artistText = track.artist.ifBlank { Strings.get("artist_unknown", language) }
        builder.setContentTitle(track.title)
            .setContentText(artistText)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        if (artwork != null) builder.setLargeIcon(artwork)

        MusicPlayerEngine.mediaSession?.sessionToken?.let { token ->
            builder.style = Notification.MediaStyle()
                .setMediaSession(token)
        }

        return builder.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Сервис не должен переживать процесс плеера: после перезапуска процесса
        // восстанавливать воспроизведение нечего, а START_STICKY без трека
        // приводил к рестарту без startForeground и падению.
        if (MusicPlayerEngine.currentTrack.value == null) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        Logger.debug("PlaybackService уничтожен", tag = "Service")
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
