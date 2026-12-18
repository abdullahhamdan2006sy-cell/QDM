package com.qdm.downloadmanager.android.core.engine

import android.content.Context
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Progressive HLS engine:
 * - Parses and persists real total duration (#EXTINF sum) & HEAD-sampled ~total bytes
 * - Adaptive Watch-Priority Mode: 6-8 parallel segments normally, sequential-first window when watching
 * - Appends completed sequential segments (0, 1, 2, ...) immediately to a visible growing .ts file
 * - Runs bulletproof FFmpeg TS -> MP4/MKV/MOV upon completion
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

        dao.updateStatus(taskId, DownloadStatus.PROBING.name)
        dao.updateTask(
            initialTask.copy(
                filePath = progressiveTsFile.absolutePath,
                tempFilePath = segCacheDir.absolutePath,
                updatedAt = System.currentTimeMillis()
            )
        )

        val downloadedBytes = AtomicLong(0L)
        val completedSegs = AtomicInteger(0)
        var totalSegs = initialTask.totalSegments
        var estimatedTotal = initialTask.totalBytes
        var totalDurationMs = initialTask.durationMs
        val lastEmitMs = AtomicLong(0L)
        val lastDbMs = AtomicLong(0L)
        val lastSampleBytes = AtomicLong(0L)
        val lastSampleTime = AtomicLong(System.currentTimeMillis())
        val smoothedSpeed = AtomicLong(0L)
        val appendMutex = Mutex()
        var nextAppendIndex = 0

        fun emitTelemetry(forceDb: Boolean = false, status: DownloadStatus = DownloadStatus.DOWNLOADING) {
            val now = System.currentTimeMillis()
            val cur = downloadedBytes.get()
            val done = completedSegs.get()
            val dt = now - lastSampleTime.get()
            if (dt >= 400L) {
                val db = (cur - lastSampleBytes.get()).coerceAtLeast(0L)
                val inst = db * 1000L / dt
                val prev = smoothedSpeed.get()
                val next = if (prev == 0L) inst else (prev * 65 + inst * 35) / 100
                smoothedSpeed.set(next)
                lastSampleBytes.set(cur)
                lastSampleTime.set(now)
            }
            if (done >= 3 && totalSegs > 0) {
                val avgSeg = cur.toDouble() / done
                estimatedTotal = (avgSeg * totalSegs).toLong()
            }
            val speed = smoothedSpeed.get()
            val eta = if (estimatedTotal > cur && speed > 0) (estimatedTotal - cur) / speed else -1L
            if (forceDb || now - lastEmitMs.get() >= 120L) {
                lastEmitMs.set(now)
                progressBus.emit(
                    LiveProgress(
                        taskId = taskId,
                        downloadedBytes = cur,
                        totalBytes = estimatedTotal,
                        speedBytesPerSec = speed,
                        etaSeconds = eta,
                        completedSegments = done,
                        totalSegments = totalSegs,
                        status = status,
                        isEstimatedTotal = status != DownloadStatus.COMPLETED
                    )
                )
            }
            if (forceDb || now - lastDbMs.get() >= 1500L) {
                lastDbMs.set(now)
                kotlinx.coroutines.runBlocking {
                    dao.updateProgress(
                        id = taskId,
                        downloaded = cur,
                        total = estimatedTotal,
                        speed = speed,
                        eta = eta,
                        completedSegs = done,
                        totalSegs = totalSegs,
                        isEstimated = status != DownloadStatus.COMPLETED,
                        now = now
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
                // Refresh Link case: replace ONLY expired segment URIs while keeping all downloaded segments intact!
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

            // Ensure any already-downloaded sequential segments are flushed right away
            flushSequentialTs()
            dao.updateStatus(taskId, DownloadStatus.DOWNLOADING.name)

            val claimMutex = Mutex()
            val inFlight = ConcurrentHashMap.newKeySet<Int>()

            suspend fun claimNextSegment(): HlsSegmentEntity? = claimMutex.withLock {
                if (pending.isEmpty()) return@withLock null
                val watchSeg = watchPrioritySegmentProvider(taskId)
                val candidates = pending.values.filter { it.segmentIndex !in inFlight }
                if (candidates.isEmpty()) return@withLock null
                val chosen = if (watchSeg >= 0) {
                    // Sequential-First Window starting from current playback segment (+0, +1, +2...)
                    candidates.filter { it.segmentIndex >= watchSeg }.minByOrNull { it.segmentIndex }
                        ?: candidates.minByOrNull { it.segmentIndex }
                } else {
                    candidates.minByOrNull { it.segmentIndex }
                }
                if (chosen != null) inFlight.add(chosen.segmentIndex)
                chosen
            }

            val workerCount = settings.threadsPerDownload.coerceIn(2, 8)
            kotlinx.coroutines.coroutineScope {
                repeat(workerCount) {
                    launch(Dispatchers.IO) {
                        while (isActive) {
                            val seg = claimNextSegment() ?: break
                            try {
                                val rawBytes = fetchSegmentBytes(seg, headers)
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
                                downloadedBytes.addAndGet(rawBytes.size.toLong())
                                completedSegs.incrementAndGet()
                                flushSequentialTs()
                                emitTelemetry(false)
                            } catch (ce: CancellationException) {
                                inFlight.remove(seg.segmentIndex)
                                throw ce
                            } catch (err: Throwable) {
                                inFlight.remove(seg.segmentIndex)
                                throw err
                            }
                        }
                    }
                }
            }

            flushSequentialTs()
            val tsSize = progressiveTsFile.length()

            // Bulletproof FFmpeg TS -> MP4/MKV/MOV conversion if requested
            if (targetExt != "ts") {
                dao.updateStatus(taskId, DownloadStatus.REMUXING.name)
                emitTelemetry(forceDb = true, status = DownloadStatus.REMUXING)
                val res = ffmpegConverter.convert(progressiveTsFile, targetExt, finalTargetFile)
                if (res.success && res.outputFile != null) {
                    // Clean up source .ts only after strict ftyp + MediaExtractor validation succeeded
                    progressiveTsFile.delete()
                    segCacheDir.deleteRecursively()
                    val finalSize = res.outputFile.length()
                    dao.updateProgress(taskId, finalSize, finalSize, 0L, 0L, totalSegs, totalSegs, false)
                    dao.updateOutputFile(taskId, res.outputFile.absolutePath, targetExt, DownloadStatus.COMPLETED.name)
                    progressBus.emit(
                        LiveProgress(taskId, finalSize, finalSize, 0L, 0L, totalSegs, totalSegs, DownloadStatus.COMPLETED, false)
                    )
                    StorageRouter.scanMediaFile(context, res.outputFile)
                } else {
                    // NEVER delete working .ts on failure!
                    dao.recordTaskError(
                        id = taskId,
                        error = "FFmpeg conversion failed (exit ${res.exitCode}) — original .ts kept safely",
                        stderr = res.stderrTail,
                        status = DownloadStatus.FAILED.name,
                        retries = initialTask.retries + 1
                    )
                    progressBus.emit(
                        LiveProgress(taskId, tsSize, tsSize, 0L, 0L, totalSegs, totalSegs, DownloadStatus.FAILED, false)
                    )
                }
            } else {
                segCacheDir.deleteRecursively()
                dao.updateProgress(taskId, tsSize, tsSize, 0L, 0L, totalSegs, totalSegs, false)
                dao.updateOutputFile(taskId, progressiveTsFile.absolutePath, "ts", DownloadStatus.COMPLETED.name)
                progressBus.emit(
                    LiveProgress(taskId, tsSize, tsSize, 0L, 0L, totalSegs, totalSegs, DownloadStatus.COMPLETED, false)
                )
                StorageRouter.scanMediaFile(context, progressiveTsFile)
            }
        } catch (ce: CancellationException) {
            dao.updateStatus(taskId, DownloadStatus.PAUSED.name)
            progressBus.emit(
                LiveProgress(taskId, downloadedBytes.get(), estimatedTotal, 0L, -1L, completedSegs.get(), totalSegs, DownloadStatus.PAUSED, true)
            )
            throw ce
        } catch (err: Throwable) {
            val msg = err.message ?: err.toString()
            logger.error("HlsWorker", "HLS failed for ${initialTask.sanitizedFileName}: $msg")
            dao.recordTaskError(
                id = taskId,
                error = msg,
                stderr = err.stackTraceToString().take(2000),
                status = if (settings.pauseOnError) DownloadStatus.PAUSED.name else DownloadStatus.FAILED.name,
                retries = initialTask.retries + 1
            )
            progressBus.emit(
                LiveProgress(taskId, downloadedBytes.get(), estimatedTotal, 0L, -1L, completedSegs.get(), totalSegs,
                    if (settings.pauseOnError) DownloadStatus.PAUSED else DownloadStatus.FAILED, true)
            )
        }
    }

    private fun fetchSegmentBytes(seg: HlsSegmentEntity, headers: Map<String, String>): ByteArray {
        val req = Request.Builder().url(seg.uri).get().apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        val encryptedOrPlain = HttpClientProvider.sharedClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Segment ${seg.segmentIndex} HTTP ${resp.code}")
            resp.body?.bytes() ?: throw IllegalStateException("Empty segment ${seg.segmentIndex}")
        }
        val keyUri = seg.keyUri ?: return encryptedOrPlain
        val keyBytes = keyCache.getOrPut(keyUri) {
            val keyReq = Request.Builder().url(keyUri).get().apply {
                headers.forEach { (k, v) -> header(k, v) }
            }.build()
            HttpClientProvider.sharedClient.newCall(keyReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("AES key HTTP ${resp.code}")
                resp.body?.bytes() ?: throw IllegalStateException("Empty AES key")
            }
        }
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
    }
}
