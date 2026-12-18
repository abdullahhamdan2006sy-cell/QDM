package com.qdm.downloadmanager.android.core.engine

import android.content.Context
import android.os.SystemClock
import com.qdm.downloadmanager.android.core.net.HttpClientProvider
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.util.HeaderCodec
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.db.DownloadChunkEntity
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.db.QdmDao
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.data.model.LiveProgress
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Hardened HTTP/HTTPS download worker:
 * - ZERO fake metrics: activeThreads=0, speed=0, eta=-1 until real bytes arrive!
 * - Monotonic SystemClock.elapsedRealtime() for rolling speed, ETA, and 15s stall timeout
 * - Forwards ALL headers (Referer, User-Agent, Origin, Cookie, custom) across every redirect hop
 * - Multi-thread ONLY when server explicitly confirms 206 Partial Content & Content-Length > 0 (64-bit Long)
 * - Automatic safe fallback to 1-thread single-stream if a chunk returns 200 or range fails
 * - Resilient MediaStore publication for Android 10–15 Downloads/QDM/
 */
class HttpDownloadWorker(
    private val context: Context,
    private val dao: QdmDao,
    private val progressBus: LiveProgressBus,
    private val logger: DiagnosticLogger
) {
    private class FallbackToSingleStreamException(reason: String) : Exception(reason)

    suspend fun execute(
        initialTask: DownloadTaskEntity,
        settings: QdmSettings
    ) = withContext(Dispatchers.IO) {
        val taskId = initialTask.id
        val headers = HeaderCodec.fromJson(initialTask.headersJson).toMutableMap().apply {
            if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                put("User-Agent", settings.userAgent)
            }
        }
        val outDir = StorageRouter.getFolderDir(context, initialTask.folderRelativePath)
        val outFile = File(outDir, initialTask.sanitizedFileName)

        if (initialTask.filePath != outFile.absolutePath) {
            dao.updateTask(
                initialTask.copy(
                    filePath = outFile.absolutePath,
                    threads = 0,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

        // Verify storage is actually writable immediately (fail loudly instead of hanging at 0 bytes)
        runCatching {
            if (!outDir.exists() && !outDir.mkdirs()) {
                throw SecurityException("Cannot create folder: ${outDir.absolutePath}")
            }
            val testFile = File(outDir, ".qdm_write_probe")
            testFile.writeText("ok")
            testFile.delete()
        }.onFailure { err ->
            val msg = "Storage Permission Denied — ${err.message}"
            logger.error("HttpWorker", msg, outFile.absolutePath)
            dao.recordTaskError(taskId, msg, err.stackTraceToString().take(1200), DownloadStatus.FAILED.name, initialTask.retries + 1)
            progressBus.emit(LiveProgress(taskId, 0L, initialTask.totalBytes, 0L, -1L, 0, 0, 0, false, DownloadStatus.FAILED))
            return@withContext
        }

        var totalBytes = initialTask.totalBytes
        val minChunkBytes = settings.minChunkSizeKb.toLong() * 1024L
        var useMultiThread = !settings.forceSingleStream && initialTask.acceptsRange && totalBytes > minChunkBytes * 2L

        val startMonoMs = SystemClock.elapsedRealtime()
        val downloadedAtomic = AtomicLong(0L)
        val activeThreadsAtomic = AtomicInteger(0)
        val lastEmitMs = AtomicLong(0L)
        val lastDbMs = AtomicLong(0L)
        val lastSampleBytes = AtomicLong(0L)
        val lastSampleMono = AtomicLong(startMonoMs)
        val smoothedSpeed = AtomicLong(0L)
        val stalled = AtomicBoolean(false)

        fun emitTelemetry(forceDb: Boolean = false, status: DownloadStatus = DownloadStatus.DOWNLOADING) {
            val nowMono = SystemClock.elapsedRealtime()
            val cur = downloadedAtomic.get()
            val realThreads = if (cur > 0L) activeThreadsAtomic.get() else 0

            val dt = nowMono - lastSampleMono.get()
            if (cur > 0L && dt >= 350L) {
                val deltaBytes = (cur - lastSampleBytes.get()).coerceAtLeast(0L)
                val inst = DownloadTelemetry.computeRealSpeed(deltaBytes, dt)
                val prev = smoothedSpeed.get()
                val next = if (prev == 0L) inst else (prev * 60 + inst * 40) / 100
                smoothedSpeed.set(next)
                lastSampleBytes.set(cur)
                lastSampleMono.set(nowMono)
            }
            val speed = if (cur > 0L) smoothedSpeed.get() else 0L
            val eta = DownloadTelemetry.computeRealEta(cur, totalBytes, speed)
            val connecting = status == DownloadStatus.DOWNLOADING && cur <= 0L

            if (forceDb || nowMono - lastEmitMs.get() >= 120L) {
                lastEmitMs.set(nowMono)
                progressBus.emit(
                    LiveProgress(
                        taskId = taskId,
                        downloadedBytes = cur,
                        totalBytes = totalBytes,
                        speedBytesPerSec = speed,
                        etaSeconds = eta,
                        activeThreads = realThreads,
                        isConnecting = connecting,
                        status = status
                    )
                )
            }
            if (forceDb || nowMono - lastDbMs.get() >= 1500L) {
                lastDbMs.set(nowMono)
                kotlinx.coroutines.runBlocking {
                    dao.updateProgress(
                        id = taskId,
                        downloaded = cur,
                        total = totalBytes,
                        speed = speed,
                        eta = eta,
                        completedSegs = 0,
                        totalSegs = 0,
                        isEstimated = false,
                        activeThreads = realThreads,
                        now = System.currentTimeMillis()
                    )
                }
            }
        }

        // Initial Connecting state — ZERO fake thread count or speed!
        dao.updateStatus(taskId, DownloadStatus.DOWNLOADING.name, activeThreads = 0)
        emitTelemetry(forceDb = true, status = DownloadStatus.DOWNLOADING)

        try {
            coroutineScope {
                // 15-second 0-byte stall timeout watchdog
                val watchdog = launch(Dispatchers.IO) {
                    while (isActive) {
                        delay(1000L)
                        val elapsed = SystemClock.elapsedRealtime() - startMonoMs
                        if (DownloadTelemetry.shouldTripStallTimeout(downloadedAtomic.get(), elapsed)) {
                            stalled.set(true)
                            break
                        }
                        if (downloadedAtomic.get() > 0L) break
                    }
                }

                try {
                    if (useMultiThread) {
                        try {
                            runMultiThreaded(
                                task = initialTask,
                                headers = headers,
                                outFile = outFile,
                                totalBytes = totalBytes,
                                minChunkBytes = minChunkBytes,
                                settings = settings,
                                downloadedAtomic = downloadedAtomic,
                                activeThreadsAtomic = activeThreadsAtomic,
                                lastSampleBytes = lastSampleBytes,
                                stalled = stalled,
                                onTick = { emitTelemetry(false) }
                            )
                        } catch (fb: FallbackToSingleStreamException) {
                            logger.warn("HttpWorker", "Falling back to single-stream for ${outFile.name}: ${fb.message}")
                            useMultiThread = false
                            dao.deleteChunksForTask(taskId)
                            downloadedAtomic.set(0L)
                            activeThreadsAtomic.set(0)
                            val detectedLen = runSingleStream(
                                url = initialTask.url,
                                headers = headers,
                                outFile = outFile,
                                acceptsRange = false,
                                speedLimitBytesPerSec = settings.speedLimitKbPerSec.toLong() * 1024L,
                                downloadedAtomic = downloadedAtomic,
                                activeThreadsAtomic = activeThreadsAtomic,
                                lastSampleBytes = lastSampleBytes,
                                stalled = stalled,
                                onTick = { emitTelemetry(false) }
                            )
                            if (detectedLen > 0L) totalBytes = detectedLen
                        }
                    } else {
                        val detectedLen = runSingleStream(
                            url = initialTask.url,
                            headers = headers,
                            outFile = outFile,
                            acceptsRange = initialTask.acceptsRange,
                            speedLimitBytesPerSec = settings.speedLimitKbPerSec.toLong() * 1024L,
                            downloadedAtomic = downloadedAtomic,
                            activeThreadsAtomic = activeThreadsAtomic,
                            lastSampleBytes = lastSampleBytes,
                            stalled = stalled,
                            onTick = { emitTelemetry(false) }
                        )
                        if (detectedLen > 0L) totalBytes = detectedLen
                    }
                } finally {
                    watchdog.cancel()
                }
            }

            if (stalled.get() && downloadedAtomic.get() <= 0L) {
                throw IllegalStateException("Connection Timed Out — 0 bytes received after 15 seconds")
            }

            val finalSize = outFile.length()
            if (finalSize <= 0L) {
                throw IllegalStateException("Server returned empty file (0 bytes)")
            }

            val publishedUri = StorageRouter.publishCompletedFileToMediaStoreIfNeeded(
                context, outFile, initialTask.folderRelativePath, initialTask.mimeType
            )
            if (publishedUri != null) {
                dao.updateStorageTarget(taskId, publishedUri.toString(), outFile.absolutePath)
            }
            dao.updateProgress(taskId, finalSize, finalSize, 0L, 0L, 0, 0, false, activeThreads = 0)
            dao.updateOutputFile(taskId, outFile.absolutePath, outFile.extension.lowercase(), DownloadStatus.COMPLETED.name)
            progressBus.emit(
                LiveProgress(taskId, finalSize, finalSize, 0L, 0L, 0, 0, activeThreads = 0, isConnecting = false, status = DownloadStatus.COMPLETED)
            )
            StorageRouter.scanMediaFile(context, outFile)
            logger.info("HttpWorker", "Completed ${outFile.name} ($finalSize bytes)")
        } catch (ce: CancellationException) {
            dao.updateStatus(taskId, DownloadStatus.PAUSED.name, activeThreads = 0)
            progressBus.emit(
                LiveProgress(taskId, downloadedAtomic.get(), totalBytes, 0L, -1L, 0, 0, activeThreads = 0, isConnecting = false, status = DownloadStatus.PAUSED)
            )
            throw ce
        } catch (err: Throwable) {
            val retries = initialTask.retries + 1
            val msg = if (stalled.get()) "Connection Timed Out — 0 bytes received after 15 seconds"
            else DownloadTelemetry.explainThrowable(err)
            val failStatus = if (settings.pauseOnError) DownloadStatus.PAUSED else DownloadStatus.FAILED
            logger.error("HttpWorker", "Failed ${initialTask.sanitizedFileName}: $msg", err.stackTraceToString().take(1800))
            dao.recordTaskError(
                id = taskId,
                error = msg,
                stderr = err.stackTraceToString().take(2000),
                status = failStatus.name,
                retries = retries
            )
            progressBus.emit(
                LiveProgress(taskId, downloadedAtomic.get(), totalBytes, 0L, -1L, 0, 0, activeThreads = 0, isConnecting = false, status = failStatus)
            )
        }
    }

    private suspend fun runMultiThreaded(
        task: DownloadTaskEntity,
        headers: Map<String, String>,
        outFile: File,
        totalBytes: Long,
        minChunkBytes: Long,
        settings: QdmSettings,
        downloadedAtomic: AtomicLong,
        activeThreadsAtomic: AtomicInteger,
        lastSampleBytes: AtomicLong,
        stalled: AtomicBoolean,
        onTick: () -> Unit
    ) = coroutineScope {
        val taskId = task.id
        var chunks = dao.getChunks(taskId)
        if (chunks.isEmpty() || !outFile.exists()) {
            dao.deleteChunksForTask(taskId)
            val maxThreads = settings.threadsPerDownload.coerceIn(1, 16)
            val maxBySize = (totalBytes / minChunkBytes).toInt().coerceAtLeast(1)
            val threadCount = minOf(maxThreads, maxBySize)
            val chunkSize = totalBytes / threadCount
            chunks = (0 until threadCount).map { idx ->
                val start = idx * chunkSize
                val end = if (idx == threadCount - 1) totalBytes - 1L else (start + chunkSize - 1L)
                DownloadChunkEntity(taskId = taskId, chunkIndex = idx, startByte = start, endByte = end)
            }
            dao.insertChunks(chunks)
            chunks = dao.getChunks(taskId)
            RandomAccessFile(outFile, "rw").use { it.setLength(totalBytes) }
        }
        val alreadyDone = chunks.sumOf { it.downloadedBytes }
        downloadedAtomic.set(alreadyDone)
        lastSampleBytes.set(alreadyDone)

        val perChunkSpeed = settings.speedLimitKbPerSec.toLong() * 1024L / chunks.size.coerceAtLeast(1)
        chunks.filter { !it.completed }.map { chunk ->
            async(Dispatchers.IO) {
                activeThreadsAtomic.incrementAndGet()
                try {
                    downloadChunk(
                        url = task.url,
                        headers = headers,
                        outFile = outFile,
                        chunk = chunk,
                        etag = task.etag,
                        lastModified = task.lastModified,
                        speedLimitBytesPerSec = perChunkSpeed,
                        downloadedAtomic = downloadedAtomic,
                        stalled = stalled,
                        onTick = onTick
                    )
                } finally {
                    activeThreadsAtomic.decrementAndGet()
                }
            }
        }.awaitAll()
    }

    private suspend fun downloadChunk(
        url: String,
        headers: Map<String, String>,
        outFile: File,
        chunk: DownloadChunkEntity,
        etag: String?,
        lastModified: String?,
        speedLimitBytesPerSec: Long,
        downloadedAtomic: AtomicLong,
        stalled: AtomicBoolean,
        onTick: () -> Unit
    ) = withContext(Dispatchers.IO) {
        val currentStart = chunk.startByte + chunk.downloadedBytes
        if (currentStart > chunk.endByte) {
            dao.updateChunkProgress(chunk.id, chunk.endByte - chunk.startByte + 1L, true)
            return@withContext
        }
        val extra = buildMap {
            put("Range", "bytes=$currentStart-${chunk.endByte}")
            if (!etag.isNullOrBlank()) put("If-Range", etag)
            else if (!lastModified.isNullOrBlank()) put("If-Range", lastModified)
        }

        HttpClientProvider.executeWithHeaderForwarding(
            client = HttpClientProvider.sharedClient,
            url = url,
            method = "GET",
            headers = headers,
            extraHeaders = extra
        ).use { resp ->
            if (resp.code == 200) {
                // Critical guard: server ignored Range and sent 200! Never corrupt file — fallback to single stream.
                throw FallbackToSingleStreamException("Server returned HTTP 200 instead of 206 for Range chunk")
            }
            if (resp.code != 206) {
                throw IllegalStateException(DownloadTelemetry.explainHttpCode(resp.code))
            }
            val body = resp.body ?: throw IllegalStateException("Empty chunk body")
            var localDownloaded = chunk.downloadedBytes
            var lastChunkDb = SystemClock.elapsedRealtime()
            var windowStart = lastChunkDb
            var windowBytes = 0L

            RandomAccessFile(outFile, "rw").use { raf ->
                raf.seek(currentStart)
                val buf = ByteArray(64 * 1024)
                val input = body.byteStream()
                while (isActive && !stalled.get()) {
                    val maxRemain = (chunk.endByte - (chunk.startByte + localDownloaded) + 1L)
                    if (maxRemain <= 0L) break
                    val toRead = minOf(buf.size.toLong(), maxRemain).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n == -1) break
                    raf.write(buf, 0, n)
                    localDownloaded += n
                    downloadedAtomic.addAndGet(n.toLong())
                    windowBytes += n
                    onTick()
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastChunkDb >= 1500L) {
                        lastChunkDb = now
                        dao.updateChunkProgress(chunk.id, localDownloaded, false)
                    }
                    if (speedLimitBytesPerSec > 0L && windowBytes >= speedLimitBytesPerSec / 4L) {
                        val expectedMs = windowBytes * 1000L / speedLimitBytesPerSec
                        val elapsed = SystemClock.elapsedRealtime() - windowStart
                        if (expectedMs > elapsed) delay(expectedMs - elapsed)
                        windowStart = SystemClock.elapsedRealtime()
                        windowBytes = 0L
                    }
                }
            }
            if (stalled.get()) throw IllegalStateException("Connection Timed Out — 0 bytes received")
            dao.updateChunkProgress(chunk.id, localDownloaded, true)
        }
    }

    private suspend fun runSingleStream(
        url: String,
        headers: Map<String, String>,
        outFile: File,
        acceptsRange: Boolean,
        speedLimitBytesPerSec: Long,
        downloadedAtomic: AtomicLong,
        activeThreadsAtomic: AtomicInteger,
        lastSampleBytes: AtomicLong,
        stalled: AtomicBoolean,
        onTick: () -> Unit
    ): Long = withContext(Dispatchers.IO) {
        val existingLen = if (outFile.exists() && acceptsRange) outFile.length() else 0L
        downloadedAtomic.set(existingLen)
        lastSampleBytes.set(existingLen)

        val extra = if (existingLen > 0L) mapOf("Range" to "bytes=$existingLen-") else emptyMap()
        activeThreadsAtomic.set(1)
        try {
            HttpClientProvider.executeWithHeaderForwarding(
                client = HttpClientProvider.sharedClient,
                url = url,
                method = "GET",
                headers = headers,
                extraHeaders = extra
            ).use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException(DownloadTelemetry.explainHttpCode(resp.code))
                }
                val body = resp.body ?: throw IllegalStateException("Empty response body")
                val append = resp.code == 206 && existingLen > 0L
                val totalLen = when {
                    append -> resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
                    else -> resp.header("Content-Length")?.toLongOrNull() ?: -1L
                }
                if (!append) {
                    downloadedAtomic.set(0L)
                    lastSampleBytes.set(0L)
                }

                RandomAccessFile(outFile, "rw").use { raf ->
                    raf.seek(if (append) existingLen else 0L)
                    if (!append) raf.setLength(0L)
                    val buffer = ByteArray(64 * 1024)
                    val input = body.byteStream()
                    var windowStart = SystemClock.elapsedRealtime()
                    var windowBytes = 0L
                    while (isActive && !stalled.get()) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        raf.write(buffer, 0, n)
                        downloadedAtomic.addAndGet(n.toLong())
                        windowBytes += n
                        onTick()
                        if (speedLimitBytesPerSec > 0L && windowBytes >= speedLimitBytesPerSec / 4L) {
                            val expectedMs = windowBytes * 1000L / speedLimitBytesPerSec
                            val elapsed = SystemClock.elapsedRealtime() - windowStart
                            if (expectedMs > elapsed) delay(expectedMs - elapsed)
                            windowStart = SystemClock.elapsedRealtime()
                            windowBytes = 0L
                        }
                    }
                }
                if (stalled.get() && downloadedAtomic.get() <= 0L) {
                    throw IllegalStateException("Connection Timed Out — 0 bytes received after 15 seconds")
                }
                return@withContext totalLen
            }
        } finally {
            activeThreadsAtomic.set(0)
        }
    }
}
