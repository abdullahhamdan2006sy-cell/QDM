package com.qdm.downloadmanager.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.qdm.downloadmanager.android.MainActivity
import com.qdm.downloadmanager.android.QdmApp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.core.util.FormatUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification = buildNotification(1, 0L, 0L)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            (application as QdmApp).logger.error("DownloadService", "startForeground failed", t.message)
        }

        val app = application as QdmApp
        when (intent?.action) {
            ACTION_START_TASK -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                if (taskId > 0L) app.orchestrator.startTask(taskId)
            }
            ACTION_PAUSE_TASK -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                if (taskId > 0L) app.orchestrator.pauseTask(taskId)
            }
            ACTION_STOP_ALL -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        startMonitorLoop(app)
        return START_NOT_STICKY
    }

    private fun startMonitorLoop(app: QdmApp) {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            val nm = getSystemService(NotificationManager::class.java)
            while (isActive) {
                delay(1200L)
                val activeCount = app.orchestrator.activeJobCount()
                if (activeCount == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    break
                }
                val live = app.progressBus.progress.value.values.filter { it.status.isActive }
                val totalSpeed = live.sumOf { it.speedBytesPerSec }
                val totalDone = live.sumOf { it.downloadedBytes }
                runCatching {
                    nm?.notify(NOTIFICATION_ID, buildNotification(activeCount, totalDone, totalSpeed))
                }
            }
        }
    }

    private fun buildNotification(activeCount: Int, bytesDone: Long, speedBps: Long): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = if (speedBps > 0L) {
            "${FormatUtils.formatBytes3Decimal(bytesDone)} • ${FormatUtils.formatSpeed(speedBps)}"
        } else {
            FormatUtils.formatBytes3Decimal(bytesDone)
        }
        return NotificationCompat.Builder(this, QdmApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.notif_downloading_title, activeCount))
            .setContentText(body)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    QdmApp.CHANNEL_DOWNLOADS,
                    getString(R.string.notif_channel_downloads),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "QDM::DownloadWakeLock")?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "QDM::DownloadWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 4101
        const val ACTION_START_TASK = "com.qdm.action.START_TASK"
        const val ACTION_PAUSE_TASK = "com.qdm.action.PAUSE_TASK"
        const val ACTION_STOP_ALL = "com.qdm.action.STOP_ALL"
        const val EXTRA_TASK_ID = "task_id"

        fun startTask(context: Context, taskId: Long) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure {
                // Fallback direct start if background launch restricted
                (context.applicationContext as? QdmApp)?.orchestrator?.startTask(taskId)
            }
        }

        fun pauseTask(context: Context, taskId: Long) {
            (context.applicationContext as? QdmApp)?.orchestrator?.pauseTask(taskId)
        }
    }
}
