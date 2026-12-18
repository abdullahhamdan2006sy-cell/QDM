package com.qdm.downloadmanager.android.core.engine

import android.content.Context
import com.qdm.downloadmanager.android.core.ffmpeg.FfmpegConverter
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.util.HeaderCodec
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.core.ytdlp.YtDlpEngine
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.db.QdmDao
import com.qdm.downloadmanager.android.data.model.DownloadKind
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.data.model.LiveProgress
import com.qdm.downloadmanager.android.data.prefs.AppPreferences
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DownloadOrchestrator(
    private val context: Context,
    private val dao: QdmDao,
    private val prefs: AppPreferences,
    val progressBus: LiveProgressBus,
    val ytDlpEngine: YtDlpEngine,
    val ffmpegConverter: FfmpegConverter,
    val logger: DiagnosticLogger
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpWorker = HttpDownloadWorker(context, dao, progressBus, logger)
    private val hlsWorker = HlsDownloadWorker(context, dao, progressBus, ffmpegConverter, logger)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val watchPrioritySegments = ConcurrentHashMap<Long, Int>()

    var onActiveCountChanged: ((Int) -> Unit)? = null

    fun setWatchPrioritySegment(taskId: Long, segmentIndex: Int) {
        if (segmentIndex >= 0) {
            watchPrioritySegments[taskId] = segmentIndex
            scope.launch { runCatching { dao.updatePlaybackSegment(taskId, segmentIndex) } }
        } else {
            watchPrioritySegments.remove(taskId)
        }
    }

    fun clearWatchPriority(taskId: Long) {
        watchPrioritySegments.remove(taskId)
    }

    fun activeJobCount(): Int = jobs.values.count { it.isActive }

    fun startTask(taskId: Long) {
        if (jobs[taskId]?.isActive == true) return
        val job = scope.launch {
            try {
                val task = dao.getTask(taskId) ?: return@launch
                val settings = prefs.settingsFlow.first()
                when (task.kindEnum) {
                    DownloadKind.HTTP_DIRECT -> httpWorker.execute(task, settings)
                    DownloadKind.HLS_STREAM -> hlsWorker.execute(task, settings) { id ->
                        watchPrioritySegments[id] ?: -1
                    }
                    DownloadKind.YTDLP_MEDIA -> executeYtDlp(task, settings)
                }
            } finally {
                jobs.remove(taskId)
                onActiveCountChanged?.invoke(activeJobCount())
            }
        }
        jobs[taskId] = job
        onActiveCountChanged?.invoke(activeJobCount())
    }

    fun pauseTask(taskId: Long) {
        val job = jobs.remove(taskId)
        job?.cancel()
        ytDlpEngine.cancel("qdm_task_$taskId")
        scope.launch {
            runCatching { dao.updateStatus(taskId, DownloadStatus.PAUSED.name, activeThreads = 0) }
            val existing = progressBus.get(taskId)
            if (existing != null) {
                progressBus.emit(
                    existing.copy(
                        status = DownloadStatus.PAUSED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        activeThreads = 0,
                        isConnecting = false
                    )
                )
            }
            onActiveCountChanged?.invoke(activeJobCount())
        }
    }

    fun deleteTask(taskId: Long, deleteFile: Boolean) {
        pauseTask(taskId)
        scope.launch {
            runCatching {
                val task = dao.getTask(taskId)
                if (deleteFile && task != null) {
                    if (task.filePath.isNotBlank()) File(task.filePath).delete()
                    if (task.tempFilePath.isNotBlank()) File(task.tempFilePath).deleteRecursively()
                }
                dao.deleteChunksForTask(taskId)
                dao.deleteSegmentsForTask(taskId)
                dao.deleteTaskById(taskId)
                progressBus.remove(taskId)
            }
        }
    }

    fun armRefreshLink(taskId: Long) {
        pauseTask(taskId)
        scope.launch {
            dao.setWaitingForRefresh(taskId, true, DownloadStatus.WAITING_REFRESH.name)
            val cur = progressBus.get(taskId)
            if (cur != null) {
                progressBus.emit(cur.copy(status = DownloadStatus.WAITING_REFRESH, speedBytesPerSec = 0L, etaSeconds = -1L, activeThreads = 0, isConnecting = false))
            }
            logger.info("Orchestrator", "Armed waitingForRefresh for task #$taskId")
        }
    }

    fun updateLinkAndHeaders(taskId: Long, newUrl: String, headers: Map<String, String>, retryNow: Boolean) {
        pauseTask(taskId)
        scope.launch {
            dao.refreshTaskLink(
                id = taskId,
                newUrl = newUrl.trim(),
                headersJson = HeaderCodec.toJson(headers),
                status = if (retryNow) DownloadStatus.QUEUED.name else DownloadStatus.PAUSED.name
            )
            logger.info("Orchestrator", "Manually edited URL/Headers for task #$taskId")
            if (retryNow) startTask(taskId)
        }
    }

    fun convertTaskFormat(taskId: Long, targetContainer: String, onFinished: (Boolean, String) -> Unit) {
        scope.launch {
            val task = dao.getTask(taskId)
            if (task == null || task.filePath.isBlank()) {
                withContext(Dispatchers.Main) { onFinished(false, "Source file unavailable") }
                return@launch
            }
            val src = File(task.filePath)
            if (!src.exists()) {
                withContext(Dispatchers.Main) { onFinished(false, "Source file missing: ${src.name}") }
                return@launch
            }
            dao.updateStatus(taskId, DownloadStatus.REMUXING.name, activeThreads = 0)
            val targetOut = File(src.parentFile, "${src.nameWithoutExtension}.${targetContainer.lowercase()}")
            val res = ffmpegConverter.convert(src, targetContainer, targetOut)
            if (res.success && res.outputFile != null) {
                val finalSize = res.outputFile.length()
                dao.updateProgress(taskId, finalSize, finalSize, 0L, 0L, task.totalSegments, task.totalSegments, false, activeThreads = 0)
                dao.updateOutputFile(taskId, res.outputFile.absolutePath, targetContainer.lowercase(), DownloadStatus.COMPLETED.name)
                dao.recordTaskError(taskId, null, res.stderrTail.ifBlank { null }, DownloadStatus.COMPLETED.name, task.retries)
                StorageRouter.scanMediaFile(context, res.outputFile)
                withContext(Dispatchers.Main) { onFinished(true, res.outputFile.name) }
            } else {
                dao.recordTaskError(
                    taskId,
                    "Conversion failed (exit ${res.exitCode}) — original file kept safely",
                    res.stderrTail,
                    DownloadStatus.FAILED.name,
                    task.retries + 1
                )
                withContext(Dispatchers.Main) { onFinished(false, res.stderrTail) }
            }
        }
    }

    private suspend fun executeYtDlp(task: DownloadTaskEntity, settings: QdmSettings) = withContext(Dispatchers.IO) {
        val taskId = task.id
        val headers = HeaderCodec.fromJson(task.headersJson)
        val outDir = StorageRouter.getFolderDir(context, task.folderRelativePath)
        val stem = task.sanitizedFileName.substringBeforeLast('.')
        val ext = task.targetContainer.lowercase().ifBlank { "mp4" }
        val outputTemplate = File(outDir, "$stem.%(ext)s").absolutePath
        val expectedFile = File(outDir, "$stem.$ext")

        dao.updateStatus(taskId, DownloadStatus.DOWNLOADING.name, activeThreads = 0)
        dao.updateTask(task.copy(filePath = expectedFile.absolutePath, status = DownloadStatus.DOWNLOADING.name, threads = 0))
        progressBus.emit(
            LiveProgress(
                taskId = taskId,
                downloadedBytes = task.downloadedBytes,
                totalBytes = task.totalBytes,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                activeThreads = 0,
                isConnecting = true,
                status = DownloadStatus.DOWNLOADING
            )
        )

        var lastEmit = 0L
        var lastDb = 0L
        val res = ytDlpEngine.download(
            processId = "qdm_task_$taskId",
            url = task.url,
            outputTemplate = outputTemplate,
            formatId = task.ytdlpFormatId,
            headers = headers,
            downloadSubtitles = task.downloadSubtitles,
            isAudioOnly = ext == "mp3"
        ) { pct, etaSec, line ->
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            val totalEst = task.totalBytes.takeIf { it > 0L } ?: 100L
            val doneEst = if (task.totalBytes > 0L) (task.totalBytes * (pct / 100f)).toLong() else pct.toLong()
            val parsedSpeed = parseYtSpeedBytes(line)
            val realActive = if (doneEst > 0L && parsedSpeed > 0L) 1 else 0
            val realEta = if (doneEst > 0L && etaSec > 0L) etaSec else -1L
            if (nowElapsed - lastEmit >= 150L) {
                lastEmit = nowElapsed
                progressBus.emit(
                    LiveProgress(
                        taskId = taskId,
                        downloadedBytes = doneEst,
                        totalBytes = totalEst,
                        speedBytesPerSec = parsedSpeed,
                        etaSeconds = realEta,
                        activeThreads = realActive,
                        isConnecting = doneEst <= 0L,
                        status = DownloadStatus.DOWNLOADING,
                        isEstimatedTotal = task.totalBytes <= 0L
                    )
                )
            }
            if (nowElapsed - lastDb >= 1500L) {
                lastDb = nowElapsed
                kotlinx.coroutines.runBlocking {
                    dao.updateProgress(
                        id = taskId,
                        downloaded = doneEst,
                        total = totalEst,
                        speed = parsedSpeed,
                        eta = realEta,
                        completedSegs = 0,
                        totalSegs = 0,
                        isEstimated = task.totalBytes <= 0L,
                        activeThreads = realActive,
                        now = System.currentTimeMillis()
                    )
                }
            }
        }

        if (res.isSuccess) {
            val actual = outDir.listFiles()?.firstOrNull {
                it.nameWithoutExtension == stem && it.extension.lowercase() in setOf("mp4", "mkv", "webm", "mp3", "m4a", "mov")
            } ?: expectedFile
            val finalSize = actual.length()
            val mediaUri = StorageRouter.publishCompletedFileToMediaStoreIfNeeded(
                context = context,
                file = actual,
                folderRelativePath = task.folderRelativePath,
                mimeType = if (ext == "mp3") "audio/mpeg" else "video/${actual.extension.lowercase()}"
            )
            if (mediaUri != null) {
                dao.updateStorageTarget(taskId, mediaUri.toString(), actual.absolutePath)
            }
            dao.updateProgress(taskId, finalSize, finalSize, 0L, 0L, 0, 0, false, activeThreads = 0)
            dao.updateOutputFile(taskId, actual.absolutePath, actual.extension.lowercase(), DownloadStatus.COMPLETED.name)
            progressBus.emit(
                LiveProgress(taskId, finalSize, finalSize, 0L, 0L, 0, 0, 0, false, DownloadStatus.COMPLETED)
            )
            StorageRouter.scanMediaFile(context, actual)
        } else {
            val err = res.exceptionOrNull()
            if (err is CancellationException) {
                dao.updateStatus(taskId, DownloadStatus.PAUSED.name, activeThreads = 0)
                throw err
            }
            val msg = err?.message ?: "yt-dlp failed"
            dao.recordTaskError(
                id = taskId,
                error = msg,
                stderr = msg,
                status = if (settings.pauseOnError) DownloadStatus.PAUSED.name else DownloadStatus.FAILED.name,
                retries = task.retries + 1
            )
            progressBus.emit(
                LiveProgress(taskId, task.downloadedBytes, task.totalBytes, 0L, -1L, 0, 0, 0, false, DownloadStatus.FAILED)
            )
        }
    }

    private fun parseYtSpeedBytes(line: String): Long {
        val m = Regex("""(\d+(?:\.\d+)?)\s*(KiB|MiB|GiB|KB|MB|GB)/s""", RegexOption.IGNORE_CASE).find(line)
            ?: return 0L
        val value = m.groupValues[1].toDoubleOrNull() ?: return 0L
        val unit = m.groupValues[2].lowercase()
        val mult = when (unit) {
            "kib", "kb" -> 1024.0
            "mib", "mb" -> 1024.0 * 1024.0
            "gib", "gb" -> 1024.0 * 1024.0 * 1024.0
            else -> 1.0
        }
        return (value * mult).toLong()
    }
}
