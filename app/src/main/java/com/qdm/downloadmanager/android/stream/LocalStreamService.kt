package com.qdm.downloadmanager.android.stream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.qdm.downloadmanager.android.MainActivity
import com.qdm.downloadmanager.android.QdmApp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.core.util.HeaderCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class StreamUiState(
    val running: Boolean = false,
    val url: String = "",
    val ip: String = "",
    val port: Int = 8080,
    val preBufferPercent: Int = 10,
    val isHotspot: Boolean = false,
    val title: String = "",
    val taskId: Long = -1L,
    val sourceKind: StreamSourceKind = StreamSourceKind.FILE,
    val engineInfo: String = "",
    val error: String? = null
)

class LocalStreamService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: LocalStreamServer? = null
    private var idleJob: Job? = null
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
        when (intent?.action) {
            ACTION_STOP -> {
                stopStream()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                val filePath = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
                val sourceUriStr = intent.getStringExtra(EXTRA_SOURCE_URI).orEmpty()
                val headersJson = intent.getStringExtra(EXTRA_HEADERS_JSON).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val isLive = intent.getBooleanExtra(EXTRA_IS_LIVE, false)
                val preferHotspot = intent.getBooleanExtra(EXTRA_PREFER_HOTSPOT, false)
                val preferredPort = intent.getIntExtra(EXTRA_PORT, 8080)
                val preBufferPct = intent.getIntExtra(EXTRA_PREBUFFER_PCT, 10)
                val keepAlive = intent.getBooleanExtra(EXTRA_KEEP_ALIVE, true)

                val initialNotif = buildNotif(getString(R.string.stream_preparing_server))
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceCompat.startForeground(
                            this,
                            NOTIF_ID,
                            initialNotif,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        )
                    } else {
                        startForeground(NOTIF_ID, initialNotif)
                    }
                }

                startStream(
                    taskId = taskId,
                    filePath = filePath,
                    sourceUriStr = sourceUriStr,
                    headersJson = headersJson,
                    title = title,
                    isLive = isLive,
                    preferHotspot = preferHotspot,
                    preferredPort = preferredPort,
                    preBufferPct = preBufferPct,
                    keepAlive = keepAlive
                )
            }
        }
        return START_NOT_STICKY
    }

    private fun startStream(
        taskId: Long,
        filePath: String,
        sourceUriStr: String,
        headersJson: String,
        title: String,
        isLive: Boolean,
        preferHotspot: Boolean,
        preferredPort: Int,
        preBufferPct: Int,
        keepAlive: Boolean
    ) {
        scope.launch {
            val app = application as QdmApp
            val ep = NetworkHelper.findBestEndpoint(preferHotspot)
            if (ep == null) {
                _state.value = StreamUiState(
                    running = false,
                    error = getString(R.string.stream_error_no_network)
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@launch
            }

            try {
                val srv = server ?: LocalStreamServer(applicationContext, app.database.qdmDao(), app.logger).also {
                    server = it
                }
                val isHotspot = ep.isHotspot || preferHotspot
                val taskHeaders = if (headersJson.isNotBlank()) {
                    HeaderCodec.fromJson(headersJson)
                } else if (taskId > 0L) {
                    app.database.qdmDao().getTask(taskId)?.let { HeaderCodec.fromJson(it.headersJson) }.orEmpty()
                } else emptyMap()

                val file = filePath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
                val parsedUri = sourceUriStr.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }

                when {
                    file != null -> {
                        srv.activeSourceKind = StreamSourceKind.FILE
                        srv.activeFile = file
                        srv.activeContentUri = null
                        srv.activeRemoteUrl = null
                        srv.activeRemoteHeaders = emptyMap()
                    }
                    parsedUri != null && parsedUri.scheme.equals("content", ignoreCase = true) -> {
                        srv.activeSourceKind = StreamSourceKind.CONTENT_URI
                        srv.activeFile = null
                        srv.activeContentUri = parsedUri
                        srv.activeRemoteUrl = null
                        srv.activeRemoteHeaders = emptyMap()
                    }
                    parsedUri != null && (parsedUri.scheme.equals("http", true) || parsedUri.scheme.equals("https", true)) -> {
                        srv.activeSourceKind = StreamSourceKind.REMOTE_URL
                        srv.activeFile = null
                        srv.activeContentUri = null
                        srv.activeRemoteUrl = sourceUriStr
                        srv.activeRemoteHeaders = taskHeaders
                    }
                    else -> {
                        srv.activeSourceKind = StreamSourceKind.FILE
                        srv.activeFile = filePath.takeIf { it.isNotBlank() }?.let { File(it) }
                        srv.activeContentUri = null
                        srv.activeRemoteUrl = null
                        srv.activeRemoteHeaders = emptyMap()
                    }
                }

                srv.activeTaskId = taskId
                srv.activeTitle = title.ifBlank { "QDM Stream" }
                srv.activeIsLive = isLive
                srv.activeIsHotspot = isHotspot
                srv.preBufferPercent = preBufferPct.coerceIn(1, 25)
                srv.keepAliveEnabled = keepAlive
                val boundPort = srv.start(preferredPort)
                val fullUrl = "http://${ep.ip}:$boundPort/s/${srv.token}"

                _state.value = StreamUiState(
                    running = true,
                    url = fullUrl,
                    ip = ep.ip,
                    port = boundPort,
                    preBufferPercent = srv.preBufferPercent,
                    isHotspot = isHotspot,
                    title = srv.activeTitle,
                    taskId = taskId,
                    sourceKind = srv.activeSourceKind,
                    engineInfo = NativeStreamEngine.engineInfo(),
                    error = null
                )

                getSystemService(NotificationManager::class.java)?.notify(
                    NOTIF_ID,
                    buildNotif(getString(R.string.notif_stream_body, fullUrl))
                )
                startIdleWatchdog(srv)
            } catch (t: Throwable) {
                app.logger.error("LocalStreamService", "Failed to start stream server", t.message)
                _state.value = StreamUiState(running = false, error = t.message)
            }
        }
    }

    private fun startIdleWatchdog(srv: LocalStreamServer) {
        idleJob?.cancel()
        idleJob = scope.launch {
            while (isActive && srv.isRunning) {
                delay(30_000L)
                if (System.currentTimeMillis() - srv.lastActivityMs > 15 * 60_000L) {
                    stopStream()
                    stopSelf()
                    break
                }
            }
        }
    }

    private fun stopStream() {
        idleJob?.cancel()
        server?.stop()
        server = null
        _state.value = StreamUiState(running = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun buildNotif(body: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, QdmApp.CHANNEL_STREAM)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.notif_stream_title))
            .setContentText(body)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(
                    QdmApp.CHANNEL_STREAM,
                    getString(R.string.notif_channel_stream),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        runCatching {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "QDM::StreamWakeLock")
                ?.apply { setReferenceCounted(false); acquire(3 * 60 * 60 * 1000L) }
        }
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm?.createWifiLock(mode, "QDM::StreamWifiLock")
                ?.apply { setReferenceCounted(false); acquire() }
        }
    }

    override fun onDestroy() {
        stopStream()
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 4201
        const val ACTION_START = "com.qdm.stream.START"
        const val ACTION_STOP = "com.qdm.stream.STOP"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_FILE_PATH = "file_path"
        const val EXTRA_SOURCE_URI = "source_uri"
        const val EXTRA_HEADERS_JSON = "headers_json"
        const val EXTRA_TITLE = "title"
        const val EXTRA_IS_LIVE = "is_live"
        const val EXTRA_PREFER_HOTSPOT = "prefer_hotspot"
        const val EXTRA_PORT = "port"
        const val EXTRA_PREBUFFER_PCT = "prebuffer_pct"
        const val EXTRA_KEEP_ALIVE = "keep_alive"

        private val _state = MutableStateFlow(StreamUiState())
        val state: StateFlow<StreamUiState> = _state.asStateFlow()

        fun start(
            context: Context,
            taskId: Long,
            filePath: String,
            title: String,
            isLive: Boolean,
            preferHotspot: Boolean = false,
            port: Int = 8080,
            preBufferPercent: Int = 10,
            keepAlive: Boolean = true,
            sourceUri: String = "",
            headersJson: String = ""
        ) {
            val intent = Intent(context, LocalStreamService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TASK_ID, taskId)
                putExtra(EXTRA_FILE_PATH, filePath)
                putExtra(EXTRA_SOURCE_URI, sourceUri)
                putExtra(EXTRA_HEADERS_JSON, headersJson)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_IS_LIVE, isLive)
                putExtra(EXTRA_PREFER_HOTSPOT, preferHotspot)
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_PREBUFFER_PCT, preBufferPercent)
                putExtra(EXTRA_KEEP_ALIVE, keepAlive)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, LocalStreamService::class.java).apply { action = ACTION_STOP }
            )
        }
    }
}
