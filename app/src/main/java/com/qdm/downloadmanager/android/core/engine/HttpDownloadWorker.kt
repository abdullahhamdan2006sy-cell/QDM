package com.qdm.downloadmanager.android.core.engine

import android.content.Context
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
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong

class HttpDownloadWorker(
    private val context: Context,
    private val dao: QdmDao,
    private val progressBus: LiveProgressBus,
    private val logger: DiagnosticLogger
) {
    suspend fun execute(
        initialTask: DownloadTaskEntity,
        settings: QdmSettings
    ) = withContext(Dispatchers.IO) {
        val taskId = initialTask.id
        val headers = HeaderCodec.fromJson(initialTask.headersJson)
        val outDir = StorageRouter.getFolderDir(context, initialTask.folderRelativePath)
        val outFile = File(outDir, initialTask.sanitizedFileName)

        // Ensure file path stored
        if (initialTask.filePath != outFile.absolutePath) {
            dao.updateTask(initialTask.copy(filePath = outFile.absolutePath, updatedAt = System.currentTimeMillis()))
        }

        val totalBytes = initialTask.totalBytes
        val minChunkBytes = settings.minChunkSizeKb.toLong() * 1024L
        val useMultiThread = initialTask.acceptsRange && totalBytes > minChunkBytes * 2

        val downloadedAtomic = AtomicLong(0L)
        val startMs = System.currentTimeMillis()
        val lastEmitMs = AtomicLong(0L)
        val lastDbMs = AtomicLong(0L)
        val lastSampleBytes = AtomicLong(0L)
        val lastSampleTime = AtomicLong(startMs)
        val smoothedSpeed = AtomicLong(0L)

        fun emitTelemetry(forceDb: Boolean = false) {
            val now = System.currentTimeMillis()
            val cur = downloadedAtomic.get()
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
            val speed = smoothedSpeed.get()
            val eta = if (totalBytes > 0 && speed > 0) (totalBytes - cur).coerceAtLeast(0L) / speed else -1L
            if (forceDb || now - lastEmitMs.get() >= 120L) {
                lastEmitMs.set(now)
                progressBus.emit(
                    LiveProgress(
                        taskId = taskId,
                        downloadedBytes = cur,
                        totalBytes = totalBytes,
                        speedBytesPerSec = speed,
                        etaSeconds = eta,
                        status = DownloadStatus.DOWNLOADING
                    )
                )
            }
            if (forceDb || now - lastDbMs.get() >= 1500L) {
                lastDbMs.set(now)
                kotlinx.coroutines.runBlocking {
                    dao.updateProgress(taskId, cur, totalBytes, speed, eta, 0, 0, false, now)
                }
            }
        }

        try {
            dao.updateStatus(taskId, DownloadStatus.DOWNLOADING.name)
            if (useMultiThread) {
                var chunks = dao.getChunks(taskId)
                if (chunks.isEmpty() || !outFile.exists()) {
                    dao.deleteChunksForTask(taskId)
                    val desiredThreads = initialTask.threads.coerceIn(1, settings.threadsPerDownload.coerceIn(1, 16))
                    val maxBySize = (totalBytes / minChunkBytes).toInt().coerceAtLeast(1)
                    val threadCount = minOf(desiredThreads, maxBySize)
                    val chunkSize = totalBytes / threadCount
                    chunks = (0 until threadCount).map { idx ->
                        val start = idx * chunkSize
                        val end = if (idx == threadCount - 1) totalBytes - 1 else (start + chunkSize - 1)
                        DownloadChunkEntity(taskId = taskId, chunkIndex = idx, startByte = start, endByte = end)
                    }
                    dao.insertChunks(chunks)
                    chunks = dao.getChunks(taskId)
                    RandomAccessFile(outFile, "rw").use { it.setLength(totalBytes) }
                }
                val alreadyDone = chunks.sumOf { it.downloadedBytes }
                downloadedAtomic.set(alreadyDone)
                lastSampleBytes.set(alreadyDone)

                coroutineScope {
                    chunks.filter { !it.completed }.map { chunk ->
                        async(Dispatchers.IO) {
                            downloadChunk(
                                url = initialTask.url,
                                headers = headers,
                                outFile = outFile,
                                chunk = chunk,
                                etag = initialTask.etag,
                                lastModified = initialTask.lastModified,
                                speedLimitBytesPerSec = settings.speedLimitKbPerSec.toLong() * 1024L / chunks.size.coerceAtLeast(1),
                                downloadedAtomic = downloadedAtomic,
                                onTick = { emitTelemetry(false) }
                            )
                        }
                    }.awaitAll()
                }
            } else {
                // Single-stream (with resume if Range accepted)
                val existingLen = if (outFile.exists() && initialTask.acceptsRange) outFile.length() else 0L
                downloadedAtomic.set(existingLen)
                lastSampleBytes.set(existingLen)

                val reqBuilder = Request.Builder().url(initialTask.url).get().apply {
                    headers.forEach { (k, v) -> header(k, v) }
                    if (existingLen > 0L) {
                        header("Range", "bytes=$existingLen-")
                    }
                }
                HttpClientProvider.sharedClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code} ${resp.message}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty response body")
                    val append = resp.code == 206 && existingLen > 0L
                    if (!append) downloadedAtomic.set(0L)
                    RandomAccessFile(outFile, "rw").use { raf ->
                        raf.seek(if (append) existingLen else 0L)
                        if (!append) raf.setLength(0L)
                        val buffer = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        val perSecLimit = settings.speedLimitKbPerSec.toLong() * 1024L
                        var windowStart = System.currentTimeMillis()
                        var windowBytes = 0L
                        while (true) {
                            if (!kotlin.coroutines.coroutineContext.isActive) throw CancellationException()
                            val n = input.read(buffer)
                            if (n == -1) break
                            raf.write(buffer, 0, n)
                            downloadedAtomic.addAndGet(n.toLong())
                            windowBytes += n
                            emitTelemetry(false)
                            if (perSecLimit > 0L && windowBytes >= perSecLimit / 4) {
                                val expectedMs = windowBytes * 1000L / perSecLimit
                                val elapsed = System.currentTimeMillis() - windowStart
                                if (expectedMs > elapsed) delay(expectedMs - elapsed)
                                windowStart = System.currentTimeMillis()
                                windowBytes = 0L
                            }
                        }
                    }
                }
            }

            emitTelemetry(forceDb = true)
            val finalSize = outFile.length()
            dao.updateProgress(taskId, finalSize, finalSize, 0L, 0L, 0, 0, false)
            dao.updateOutputFile(taskId, outFile.absolutePath, outFile.extension.lowercase(), DownloadStatus.COMPLETED.name)
            progressBus.emit(
                LiveProgress(
                    taskId = taskId,
                    downloadedBytes = finalSize,
                    totalBytes = finalSize,
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    status = DownloadStatus.COMPLETED
                )
            )
            StorageRouter.scanMediaFile(context, outFile)
            logger.info("HttpWorker", "Completed ${outFile.name} ($finalSize bytes)")
        } catch (ce: CancellationException) {
            dao.updateStatus(taskId, DownloadStatus.PAUSED.name)
            progressBus.emit(
                LiveProgress(
                    taskId = taskId,
                    downloadedBytes = downloadedAtomic.get(),
                    totalBytes = totalBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    status = DownloadStatus.PAUSED
                )
            )
            throw ce
        } catch (err: Throwable) {
            val retries = initialTask.retries + 1
            val msg = err.message ?: err.toString()
            logger.error("HttpWorker", "Failed ${initialTask.sanitizedFileName}: $msg")
            dao.recordTaskError(
                id = taskId,
                error = msg,
                stderr = err.stackTraceToString().take(2000),
                status = if (settings.pauseOnError) DownloadStatus.PAUSED.name else DownloadStatus.FAILED.name,
                retries = retries
            )
            progressBus.emit(
                LiveProgress(
                    taskId = taskId,
                    downloadedBytes = downloadedAtomic.get(),
                    totalBytes = totalBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    status = if (settings.pauseOnError) DownloadStatus.PAUSED else DownloadStatus.FAILED
                )
            )
        }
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
        onTick: () -> Unit
    ) = withContext(Dispatchers.IO) {
        val currentStart = chunk.startByte + chunk.downloadedBytes
        if (currentStart > chunk.endByte) {
            dao.updateChunkProgress(chunk.id, chunk.endByte - chunk.startByte + 1, true)
            return@withContext
        }
        val req = Request.Builder().url(url).get().apply {
            headers.forEach { (k, v) -> header(k, v) }
            header("Range", "bytes=$currentStart-${chunk.endByte}")
            if (!etag.isNullOrBlank()) header("If-Range", etag)
            else if (!lastModified.isNullOrBlank()) header("If-Range", lastModified)
        }.build()

        HttpClientProvider.sharedClient.newCall(req).execute().use { resp ->
            if (resp.code != 206 && resp.code != 200) {
                throw IllegalStateException("Chunk ${chunk.chunkIndex} HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("Empty chunk body")
            var localDownloaded = chunk.downloadedBytes
            var lastChunkDb = System.currentTimeMillis()
            var windowStart = System.currentTimeMillis()
            var windowBytes = 0L
            RandomAccessFile(outFile, "rw").use { raf ->
                raf.seek(currentStart)
                val buf = ByteArray(64 * 1024)
                val input = body.byteStream()
                while (isActive) {
                    val maxRemain = (chunk.endByte - (chunk.startByte + localDownloaded) + 1)
                    if (maxRemain <= 0L) break
                    val toRead = minOf(buf.size.toLong(), maxRemain).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n == -1) break
                    raf.write(buf, 0, n)
                    localDownloaded += n
                    downloadedAtomic.addAndGet(n.toLong())
                    windowBytes += n
                    onTick()
                    val now = System.currentTimeMillis()
                    if (now - lastChunkDb >= 1500L) {
                        lastChunkDb = now
                        dao.updateChunkProgress(chunk.id, localDownloaded, false)
                    }
                    if (speedLimitBytesPerSec > 0L && windowBytes >= speedLimitBytesPerSec / 4) {
                        val expectedMs = windowBytes * 1000L / speedLimitBytesPerSec
                        val elapsed = System.currentTimeMillis() - windowStart
                        if (expectedMs > elapsed) delay(expectedMs - elapsed)
                        windowStart = System.currentTimeMillis()
                        windowBytes = 0L
                    }
                }
            }
            dao.updateChunkProgress(chunk.id, localDownloaded, true)
        }
    }
}
