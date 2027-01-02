package com.example.player.localai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.player.RecommenderManager
import com.example.ui.Logger
import com.example.ui.Strings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class EmbeddingIndexService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var analysis: Job? = null
    private var latestStartId = 0
    private var generation = 0
    @Volatile private var requiresPower = true
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:indexing")
            .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val requestedPower = intent.getBooleanExtra(REQUIRES_POWER, true)
        if (analysis?.isActive == true) {
            if (!requestedPower) requiresPower = false
            return START_NOT_STICKY
        }

        try {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), serviceType)
        } catch (error: RuntimeException) {
            Logger.warn("Android отложил запуск сервиса индексации: ${error.javaClass.simpleName}", tag = "LocalAI")
            stopSelf(startId)
            return START_NOT_STICKY
        }

        requiresPower = requestedPower
        IndexAnalysis.foregroundActive = true
        val request = ++generation
        analysis = scope.launch {
            try {
                var more = true
                while (more && canContinue()) {
                    wakeLock.acquire(IndexAnalysis.WAKE_TIMEOUT_MS)
                    try {
                        more = IndexAnalysis.runBatch(applicationContext, ::canContinue)
                    } finally {
                        if (wakeLock.isHeld) wakeLock.release()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LinkageError) {
                Logger.error("Недоступен нативный энкодер", error, "LocalAI")
            } catch (error: Exception) {
                Logger.error("Не удалось продолжить индексацию в сервисе", error, "LocalAI")
            } finally {
                if (request == generation) stopSelf(latestStartId)
            }
        }
        return START_NOT_STICKY
    }

    private fun canContinue(): Boolean =
        RecommenderManager.isIndexingEnabled(applicationContext) &&
            (!requiresPower || getSystemService(BatteryManager::class.java)?.isCharging == true)

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        generation++
        scope.cancel()
        IndexAnalysis.foregroundActive = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val language = getSharedPreferences("music_player_prefs", MODE_PRIVATE)
            .getString("app_language", "Cute Russian") ?: "Cute Russian"
        val title = Strings.get("ai_index_toggle", language)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL_ID, title, NotificationManager.IMPORTANCE_LOW))
        }
        val openPlayer = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(title)
            .setContentIntent(openPlayer)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "music_indexing"
        private const val NOTIFICATION_ID = 2
        private const val REQUIRES_POWER = "requires_power"

        fun start(context: Context, requiresPower: Boolean) {
            val intent = Intent(context, EmbeddingIndexService::class.java).putExtra(REQUIRES_POWER, requiresPower)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: IllegalStateException) {
                Logger.warn("Android отложил запуск сервиса индексации: ${error.javaClass.simpleName}", tag = "LocalAI")
            } catch (error: SecurityException) {
                Logger.error("Не удалось запустить сервис индексации", error, "LocalAI")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, EmbeddingIndexService::class.java))
        }
    }
}
