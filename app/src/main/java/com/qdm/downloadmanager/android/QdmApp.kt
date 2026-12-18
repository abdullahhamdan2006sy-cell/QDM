package com.qdm.downloadmanager.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.qdm.downloadmanager.android.core.engine.DownloadOrchestrator
import com.qdm.downloadmanager.android.core.engine.LiveProgressBus
import com.qdm.downloadmanager.android.core.ffmpeg.FfmpegConverter
import com.qdm.downloadmanager.android.core.net.MediaProber
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.core.ytdlp.YtDlpEngine
import com.qdm.downloadmanager.android.data.db.QdmDatabase
import com.qdm.downloadmanager.android.data.prefs.AppPreferences
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class QdmApp : Application() {

    lateinit var database: QdmDatabase
        private set
    lateinit var preferences: AppPreferences
        private set
    lateinit var logger: DiagnosticLogger
        private set
    lateinit var progressBus: LiveProgressBus
        private set
    lateinit var ytDlpEngine: YtDlpEngine
        private set
    lateinit var ffmpegConverter: FfmpegConverter
        private set
    lateinit var prober: MediaProber
        private set
    lateinit var orchestrator: DownloadOrchestrator
        private set

    @Volatile
    var cachedUserAgent: String = QdmSettings.DEFAULT_USER_AGENT
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        database = QdmDatabase.getInstance(this)
        preferences = AppPreferences(this)
        logger = DiagnosticLogger(database.qdmDao())
        progressBus = LiveProgressBus()
        ytDlpEngine = YtDlpEngine(this, logger)
        ffmpegConverter = FfmpegConverter(this, ytDlpEngine, logger)
        prober = MediaProber { cachedUserAgent }
        orchestrator = DownloadOrchestrator(
            context = this,
            dao = database.qdmDao(),
            prefs = preferences,
            progressBus = progressBus,
            ytDlpEngine = ytDlpEngine,
            ffmpegConverter = ffmpegConverter,
            logger = logger
        )

        createNotificationChannels()

        appScope.launch {
            runCatching { StorageRouter.ensureDirectories(this@QdmApp) }
            runCatching {
                cachedUserAgent = preferences.settingsFlow.first().userAgent
                preferences.settingsFlow.collect { s -> cachedUserAgent = s.userAgent }
            }
        }
        // Pre-warm youtubedl-android quietly off main thread so URL analysis stays fast
        appScope.launch {
            runCatching { ytDlpEngine.ensureInitialized(requireFfmpeg = false) }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_DOWNLOADS,
                    getString(R.string.notif_channel_downloads),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_STREAM,
                    getString(R.string.notif_channel_stream),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "qdm_downloads_channel"
        const val CHANNEL_STREAM = "qdm_stream_channel"
    }
}
