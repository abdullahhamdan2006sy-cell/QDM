package com.qdm.downloadmanager.android.core.engine

import android.content.Context
import android.os.SystemClock
import com.qdm.downloadmanager.android.core.ffmpeg.FfmpegConverter
import com.qdm.downloadmanager.android.core.net.HttpClientProvider
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.util.HeaderCodec
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.db.HlsSegmentEntity
import com.qdm.downloadmanager.android.data.db.QdmDao
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.data.model.LiveProgress
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Progressive HLS engine (v1.2.0 hardened):
 * - Zero fake metrics: uses monotonic elapsedRealtime(), real activeThreads count (0 while connecting)
 * - 60s chunk-level stall watchdog reset on every bytesRead > 0 inside InputStream.read
 * - 3x segment & AES-key retry with exponential backoff (1s, 2s, 4s)
 * - Forwards all headers across redirects for playlist, segments, and AES keys
 * - Adaptive Watch-Priority Mode + immediate growing .ts append
 * - Bulletproof FFmpeg TS -> MP4/MKV/MOV upon completion + MediaStore publish
 */
class HlsDownloadWorker(
    private val context: Context,
    private val dao: QdmDao,
    private val progressBus: LiveProgressBus,
    private val ffmpegConverter: FfmpegConverter,
    private val logger: DiagnosticLogger
) {
    private val keyCache = ConcurrentHashMap<String, ByteArray>()

    suspend fun execute(
        initialTask: DownloadTaskEntity,
        settings: QdmSettings,
        watchPrioritySegmentProvider: (Long) -> Int
    ) = withContext(Dispatchers.IO) {
        val taskId = initialTask.id
        val headers = HeaderCodec.fromJson(initialTask.headersJson)
        val outDir = StorageRouter.getFolderDir(context, initialTask.folderRelativePath)
        val baseStem = initialTask.sanitizedFileName.substringBeforeLast('.')
        val progressiveTsFile = File(outDir, "$baseStem.ts")
        val targetExt = initialTask.targetContainer.lowercase().ifBlank { "mp4" }
        val finalTargetFile = File(outDir, "$baseStem.$targetExt")
        val segCacheDir = File(context.cacheDir, "hls_segs/$taskId").apply { mkdirs() }

        dao.updateStatus(taskId, DownloadStatus.PROBING.name, activeThreads = 0)
        progressBus.emit(
            LiveProgress(
                taskId = taskId,
                downloadedBytes = initialTask.downloadedBytes,
                totalBytes = initialTask.totalBytes,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                completedSegments = initialTask.completedSegments,
                totalSegments = initialTask.totalSegments,
                activeThreads = 0,
                isConnecting = true,
                status = DownloadStatus.PROBING,
                isEstimatedTotal = true
            )
        )

        dao.updateTask(
            initialTask.copy(
                filePath = progressiveTsFile.absolutePath,
                tempFilePath = segCacheDir.absolutePath,
                threads = 0,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                updatedAt = System.currentTimeMillis()
            )
        )

        val downloadedBytes = AtomicLong(0L)
        val bytesReceivedThisSession = AtomicLong(0L)
        val completedSegs = AtomicInteger(0)
        val activeThreads = AtomicInteger(0)
        val sessionStartElapsed = SystemClock.elapsedRealtime()
        val lastDataTimestampMs = AtomicLong(sessionStartElapsed)
        val lastActiveHost = java.util.concurrent.atomic.AtomicReference("")
        val lastActiveSegIdx = AtomicInteger(-1)
        val lastHttpStatus = AtomicInteger(0)
        val stalledOut = AtomicBoolean(false)

        var totalSegs = initialTask.totalSegments
        var estimatedTotal = initialTask.totalBytes
        var totalDurationMs = initialTask.durationMs
        val lastEmitMs = AtomicLong(0L)
        val lastDbMs = AtomicLong(0L)
        val lastSampleBytes = AtomicLong(0L)
        val lastSampleElapsed = AtomicLong(sessionStartElapsed)
        val smoothedSpeed = AtomicLong(0L)
        val appendMutex = Mutex()
        var nextAppendIndex = 0

        fun emitTelemetry(forceDb: Boolean = false, status: DownloadStatus = DownloadStatus.DOWNLOADING) {
            val nowElapsed = SystemClock.elapsedRealtime()
            val cur = downloadedBytes.get()
            val done = completedSegs.get()
            val sessionBytes = bytesReceivedThisSession.get()
            val dt = nowElapsed - lastSampleElapsed.get()
            if (dt >= 400L) {
                val db = (cur - lastSampleBytes.get()).coerceAtLeast(0L)
                val inst = DownloadTelemetry.computeRealSpeed(db, dt)
                val prev = smoothedSpeed.get()
                val next = if (sessionBytes <= 0L) 0L else if (prev == 0L) inst else (prev * 65 + inst * 35) / 100
                smoothedSpeed.set(next)
                lastSampleBytes.set(cur)
                lastSampleElapsed.set(nowElapsed)
            }
            if (done >= 3 && totalSegs > 0 && cur > 0L) {
                val avgSeg = cur.toDouble() / done
                estimatedTotal = (avgSeg * totalSegs).toLong()
            }
            val speed = if (sessionBytes > 0L) smoothedSpeed.get() else 0L
            val eta = DownloadTelemetry.computeRealEta(cur, estimatedTotal, speed)
            val threadsNow = if (sessionBytes > 0L) activeThreads.get() else 0
            val connecting = status == DownloadStatus.PROBING || (status == DownloadStatus.DOWNLOADING && sessionBytes <= 0L)

            if (forceDb || nowElapsed - lastEmitMs.get() >= 150L) {
                lastEmitMs.set(nowElapsed)
                progressBus.emit(
                    LiveProgress(
                        taskId = taskId,
                        downloadedBytes = cur,
                        totalBytes = estimatedTotal,
                        speedBytesPerSec = speed,
                        etaSeconds = eta,
                        completedSegments = done,
                        totalSegments = totalSegs,
                        activeThreads = threadsNow,
                        isConnecting = connecting,
                        status = status,
                        isEstimatedTotal = status != DownloadStatus.COMPLETED
                    )
                )
            }
            if (forceDb || nowElapsed - lastDbMs.get() >= 1500L) {
                lastDbMs.set(nowElapsed)
                runBlocking {
                    dao.updateProgress(
                        id = taskId,
                        downloaded = cur,
                        total = estimatedTotal,
                        speed = speed,
                        eta = eta,
                        completedSegs = done,
                        totalSegs = totalSegs,
                        isEstimated = status != DownloadStatus.COMPLETED,
                        activeThreads = threadsNow,
                        now = System.currentTimeMillis()
                    )
                }
            }
        }

        try {
            val playlist = HlsPlaylistParser.fetchAndParse(initialTask.url, headers)
            val existingSegs = dao.getSegments(taskId)
            if (existingSegs.isEmpty()) {
                val entities = playlist.segments.map { seg ->
                    HlsSegmentEntity(
                        taskId = taskId,
                        segmentIndex = seg.index,
                        uri = seg.uri,
                        durationMs = seg.durationMs,
                        keyUri = seg.keyUri,
                        keyIvHex = seg.keyIvHex
                    )
                }
                dao.insertSegments(entities)
            } else {
                playlist.segments.forEach { fresh ->
                    dao.updateSegmentUri(taskId, fresh.index, fresh.uri, fresh.keyUri)
                }
            }

            val segments = dao.getSegments(taskId)
            totalSegs = segments.size
            totalDurationMs = playlist.totalDurationMs
            if (estimatedTotal <= 0L) estimatedTotal = playlist.estimatedTotalBytes

            dao.updateTask(
                dao.getTask(taskId)!!.copy(
                    status = DownloadStatus.DOWNLOADING.name,
                    durationMs = totalDurationMs,
                    totalSegments = totalSegs,
                    totalBytes = estimatedTotal,
                    isEstimatedTotal = true,
                    threads = 0,
                    filePath = progressiveTsFile.absolutePath
                )
            )

            val doneInitial = segments.count { it.downloaded }
            val bytesInitial = segments.filter { it.downloaded }.sumOf { it.byteLength }
            completedSegs.set(doneInitial)
            downloadedBytes.set(bytesInitial)
            lastSampleBytes.set(bytesInitial)
            nextAppendIndex = segments.indexOfFirst { !it.appended }.let { if (it < 0) segments.size else it }

            val segMap = segments.associateBy { it.segmentIndex }.toMutableMap()
            val pending = ConcurrentHashMap<Int, HlsSegmentEntity>()
            segments.filter { !it.downloaded }.forEach { pending[it.segmentIndex] = it }

            suspend fun flushSequentialTs() = appendMutex.withLock {
                var appendedAny = false
                while (nextAppendIndex < totalSegs) {
                    val seg = segMap[nextAppendIndex] ?: break
                    if (!seg.downloaded) break
                    if (!seg.appended && seg.localPath.isNotBlank()) {
                        val partFile = File(seg.localPath)
                        if (partFile.exists()) {
                            FileOutputStream(progressiveTsFile, true).use { fos ->
                                partFile.inputStream().use { it.copyTo(fos, 64 * 1024) }
                                fos.fd.sync()
                            }
                            dao.markSegmentAppended(taskId, nextAppendIndex)
                            segMap[nextAppendIndex] = seg.copy(appended = true)
                            partFile.delete()
                            appendedAny = true
                        }
                    }
                    nextAppendIndex++
                }
                if (appendedAny) {
                    StorageRouter.scanMediaFile(context, progressiveTsFile)
                }
            }

            flushSequentialTs()
            dao.updateStatus(taskId, DownloadStatus.DOWNLOADING.name, activeThreads = 0)
            emitTelemetry(forceDb = true, status = DownloadStatus.DOWNLOADING)

            val claimMutex = Mutex()
            val inFlight = ConcurrentHashMap.newKeySet<Int>()

            suspend fun claimNextSegment(): HlsSegmentEntity? = claimMutex.withLock {
                if (pending.isEmpty()) return@withLock null
                val watchSeg = watchPrioritySegmentProvider(taskId)
                val candidates = pending.values.filter { it.segmentIndex !in inFlight }
                if (candidates.isEmpty()) return@withLock null
                val chosen = if (watchSeg >= 0) {
                    candidates.filter { it.segmentIndex >= watchSeg }.minByOrNull { it.segmentIndex }
                        ?: candidates.minByOrNull { it.segmentIndex }
                } else {
                    candidates.minByOrNull { it.segmentIndex }
                }
                if (chosen != null) inFlight.add(chosen.segmentIndex)
                chosen
            }

            val workerCount = settings.threadsPerDownload.coerceIn(1, 8)
            coroutineScope {
                val watchdog = launch(Dispatchers.IO) {
                    while (isActive && pending.isNotEmpty()) {
                        delay(1000L)
                        val nowElapsed = SystemClock.elapsedRealtime()
                        if (DownloadTelemetry.shouldTripChunkStallTimeout(nowElapsed, lastDataTimestampMs.get(), DownloadTelemetry.STALL_TIMEOUT_MS)) {
                            stalledOut.set(true)
                            val host = lastActiveHost.get().ifBlank { runCatching { URI(initialTask.url).host }.getOrNull().orEmpty().ifBlank { "unknown" } }
                            val segIdx = lastActiveSegIdx.get()
                            val httpCode = lastHttpStatus.get()
                            val received = bytesReceivedThisSession.get()
                            throw IllegalStateException(
                                "Stalled — No HLS data received for 60s (host=$host, seg=$segIdx, http=$httpCode, received=${received}B). Check link headers or expiration."
                            )
                        }
                    }
                }

                try {
                    val workerJobs = (0 until workerCount).map {
                        launch(Dispatchers.IO) {
                            while (isActive) {
                                val seg = claimNextSegment() ?: break
                                var markedActive = false
                                lastActiveSegIdx.set(seg.segmentIndex)
                                lastActiveHost.set(runCatching { URI(seg.uri).host }.getOrNull().orEmpty())
                                try {
                                    val rawBytes = fetchSegmentBytesWithRetry(
                                        seg = seg,
                                        headers = headers,
                                        onHttpStatus = { code -> lastHttpStatus.set(code) },
                                        onChunkReceived = { chunkLen ->
                                            lastDataTimestampMs.set(SystemClock.elapsedRealtime())
                                            bytesReceivedThisSession.addAndGet(chunkLen.toLong())
                                            downloadedBytes.addAndGet(chunkLen.toLong())
                                            if (!markedActive) {
                                                markedActive = true
                                                activeThreads.incrementAndGet()
                                            }
                                            emitTelemetry(false)
                                        }
                                    )
                                    val partFile = File(segCacheDir, "seg_${seg.segmentIndex}.ts")
                                    partFile.writeBytes(rawBytes)
                                    dao.markSegmentDownloaded(taskId, seg.segmentIndex, true, rawBytes.size.toLong(), partFile.absolutePath)
                                    segMap[seg.segmentIndex] = seg.copy(
                                        downloaded = true,
                                        byteLength = rawBytes.size.toLong(),
                                        localPath = partFile.absolutePath
                                    )
                                    pending.remove(seg.segmentIndex)
                                    inFlight.remove(seg.segmentIndex)
                                    completedSegs.incrementAndGet()
                                    flushSequentialTs()
                                    emitTelemetry(false)
                                } catch (ce: CancellationException) {
                                    inFlight.remove(seg.segmentIndex)
                                    throw ce
                                } catch (err: Throwable) {
                                    inFlight.remove(seg.segmentIndex)
                                    throw err
                                } finally {
                                    if (markedActive && activeThreads.get() > 0) activeThreads.decrementAndGet()
                                }
                            }
                        }
                    }
                    workerJobs.forEach { it.join() }
                } finally {
                    watchdog.cancel()
                }
            }

            flushSequentialTs()
            val tsSize = progressiveTsFile.length()

            if (targetExt != "ts") {
                dao.updateStatus(taskId, DownloadStatus.REMUXING.name, activeThreads = 0)
                emitTelemetry(forceDb = true, status = DownloadStatus.REMUXING)
                val res = ffmpegConverter.convert(progressiveTsFile, targetExt, finalTargetFile)
                if (res.success && res.outputFile != null) {
                    progressiveTsFile.delete()
                    segCacheDir.deleteRecursively()
                    val finalSize = res.outputFile.length()
                    val mediaUri = StorageRouter.publishCompletedFileToMediaStoreIfNeeded(
                        context = context,
                        file = res.outputFile,
                        folderRelativePath = initialTask.folderRelativePath,
                        mimeType = "video/$targetExt"
                    )
                    if (mediaUri != null) {
                        dao.updateStorageTarget(taskId, mediaUri.toString(), res.outputFile.absolutePath)
                    }
                    dao.updateProgress(taskId, finalSize, finalSize, 0L, 0L, totalSegs, totalSegs, false, activeThreads = 0)
                    dao.updateOutputFile(taskId, res.outputFile.absolutePath, targetExt, DownloadStatus.COMPLETED.name)
                    progressBus.emit(
                        LiveProgress(taskId, finalSize, finalSize, 0L, 0L, totalSegs, totalSegs, 0, false, DownloadStatus.COMPLETED, false)
                    )
                    StorageRouter.scanMediaFile(context, res.outputFile)
                } else {
                    dao.recordTaskError(
                        id = taskId,
                        error = "FFmpeg conversion failed (exit ${res.exitCode}) — original .ts kept safely",
                        stderr = res.stderrTail,
                        status = DownloadStatus.FAILED.name,
                        retries = initialTask.retries + 1
                    )
                    progressBus.emit(
                        LiveProgress(taskId, tsSize, tsSize, 0L, -1L, totalSegs, totalSegs, 0, false, DownloadStatus.FAILED, false)
                    )
                }
            } else {
                segCacheDir.deleteRecursively()
                val mediaUri = StorageRouter.publishCompletedFileToMediaStoreIfNeeded(
                    context = context,
                    file = progressiveTsFile,
                    folderRelativePath = initialTask.folderRelativePath,
                    mimeType = "video/mp2t"
                )
                if (mediaUri != null) {
                    dao.updateStorageTarget(taskId, mediaUri.toString(), progressiveTsFile.absolutePath)
                }
                dao.updateProgress(taskId, tsSize, tsSize, 0L, 0L, totalSegs, totalSegs, false, activeThreads = 0)
                dao.updateOutputFile(taskId, progressiveTsFile.absolutePath, "ts", DownloadStatus.COMPLETED.name)
                progressBus.emit(
                    LiveProgress(taskId, tsSize, tsSize, 0L, 0L, totalSegs, totalSegs, 0, false, DownloadStatus.COMPLETED, false)
                )
                StorageRouter.scanMediaFile(context, progressiveTsFile)
            }
        } catch (ce: CancellationException) {
            dao.updateStatus(taskId, DownloadStatus.PAUSED.name, activeThreads = 0)
            progressBus.emit(
                LiveProgress(taskId, downloadedBytes.get(), estimatedTotal, 0L, -1L, completedSegs.get(), totalSegs, 0, false, DownloadStatus.PAUSED, true)
            )
            throw ce
        } catch (err: Throwable) {
            val msg = if (stalledOut.get()) err.message ?: "Stalled after 60s" else DownloadTelemetry.explainThrowable(err)
            logger.error("HlsWorker", "HLS failed for ${initialTask.sanitizedFileName}: $msg")
            dao.recordTaskError(
                id = taskId,
                error = msg,
                stderr = err.stackTraceToString().take(2000),
                status = if (settings.pauseOnError && !stalledOut.get()) DownloadStatus.PAUSED.name else DownloadStatus.FAILED.name,
                retries = initialTask.retries + 1
            )
            progressBus.emit(
                LiveProgress(
                    taskId = taskId,
                    downloadedBytes = downloadedBytes.get(),
                    totalBytes = estimatedTotal,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    completedSegments = completedSegs.get(),
                    totalSegments = totalSegs,
                    activeThreads = 0,
                    isConnecting = false,
                    status = if (settings.pauseOnError && !stalledOut.get()) DownloadStatus.PAUSED else DownloadStatus.FAILED,
                    isEstimatedTotal = true
                )
            )
        }
    }

    private suspend fun fetchSegmentBytesWithRetry(
        seg: HlsSegmentEntity,
        headers: Map<String, String>,
        onHttpStatus: (Int) -> Unit,
        onChunkReceived: (Int) -> Unit
    ): ByteArray {
        val backoffDelays = longArrayOf(1_000L, 2_000L, 4_000L)
        val host = runCatching { URI(seg.uri).host }.getOrNull().orEmpty().ifBlank { "unknown" }
        var lastError: Throwable? = null
        var attemptBytes = 0L
        var lastCode = 0

        for (attempt in 0..backoffDelays.size) {
            attemptBytes = 0L
            try {
                val encryptedOrPlain = HttpClientProvider.executeWithHeaderForwarding(
                    client = HttpClientProvider.sharedClient,
                    url = seg.uri,
                    method = "GET",
                    headers = headers
                ).use { resp ->
                    lastCode = resp.code
                    onHttpStatus(resp.code)
                    if (!resp.isSuccessful) {
                        throw IllegalStateException(
                            "Segment ${seg.segmentIndex} (host=$host, http=${resp.code}): ${DownloadTelemetry.explainHttpCode(resp.code)}"
                        )
                    }
                    val bodyStream = resp.body?.byteStream()
                        ?: throw IllegalStateException("Empty segment ${seg.segmentIndex} (host=$host, http=${resp.code})")
                    val out = ByteArrayOutputStream(256 * 1024)
                    val buffer = ByteArray(32 * 1024)
                    bodyStream.use { stream ->
                        while (true) {
                            val n = stream.read(buffer)
                            if (n <= 0) break
                            out.write(buffer, 0, n)
                            attemptBytes += n
                            onChunkReceived(n)
                        }
                    }
                    val bytes = out.toByteArray()
                    if (bytes.isEmpty()) {
                        throw IllegalStateException("Zero bytes returned for segment ${seg.segmentIndex} (host=$host, http=${resp.code})")
                    }
                    bytes
                }

                val keyUri = seg.keyUri ?: return encryptedOrPlain
                val keyBytes = fetchAesKeyWithRetry(keyUri, headers, onHttpStatus)
                val ivBytes = if (!seg.keyIvHex.isNullOrBlank()) {
                    val hex = seg.keyIvHex.padStart(32, '0').takeLast(32)
                    ByteArray(16) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
                } else {
                    ByteArray(16).also { buf ->
                        val v = seg.segmentIndex.toLong()
                        for (i in 0..7) buf[15 - i] = ((v ushr (i * 8)) and 0xFF).toByte()
                    }
                }
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
                return cipher.doFinal(encryptedOrPlain)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                lastError = err
                if (attempt < backoffDelays.size) {
                    delay(backoffDelays[attempt])
                } else {
                    throw IllegalStateException(
                        "Segment ${seg.segmentIndex} failed after ${attempt + 1} attempts (host=$host, http=$lastCode, bytes=$attemptBytes): ${err.message ?: err.javaClass.simpleName}",
                        err
                    )
                }
            }
        }
        throw lastError ?: IllegalStateException("Segment ${seg.segmentIndex} failed (host=$host)")
    }

    private suspend fun fetchAesKeyWithRetry(
        keyUri: String,
        headers: Map<String, String>,
        onHttpStatus: (Int) -> Unit
    ): ByteArray {
        keyCache[keyUri]?.let { return it }
        val backoffDelays = longArrayOf(1_000L, 2_000L, 4_000L)
        val host = runCatching { URI(keyUri).host }.getOrNull().orEmpty().ifBlank { "unknown" }
        var lastError: Throwable? = null
        for (attempt in 0..backoffDelays.size) {
            try {
                val bytes = HttpClientProvider.executeWithHeaderForwarding(
                    client = HttpClientProvider.sharedClient,
                    url = keyUri,
                    method = "GET",
                    headers = headers
                ).use { resp ->
                    onHttpStatus(resp.code)
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("AES key (host=$host, http=${resp.code}): ${DownloadTelemetry.explainHttpCode(resp.code)}")
                    }
                    resp.body?.bytes() ?: throw IllegalStateException("Empty AES key (host=$host, http=${resp.code})")
                }
                keyCache[keyUri] = bytes
                return bytes
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                lastError = err
                if (attempt < backoffDelays.size) delay(backoffDelays[attempt])
            }
        }
        throw IllegalStateException("AES key failed (host=$host): ${lastError?.message}", lastError)
    }
}
