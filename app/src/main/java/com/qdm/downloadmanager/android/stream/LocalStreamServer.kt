package com.qdm.downloadmanager.android.stream

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.ParcelFileDescriptor
import com.qdm.downloadmanager.android.core.engine.DownloadTelemetry
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.db.QdmDao
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.SecureRandom
import java.util.Locale

enum class StreamSourceKind { FILE, CONTENT_URI, REMOTE_URL }

/**
 * Multi-language HTTP/1.1 Keep-Alive LAN/Hotspot streaming server (v1.2.0):
 * - C++ NDK sendfile64() + 32 MB ring buffer read-ahead via NativeStreamEngine (64-bit offsets for 40+ GB 4K files)
 * - Cast ANY Video: downloaded QDM files, external file:// / content:// PFDs, and remote http(s):// / HLS via 32 MB cached reverse proxy
 * - Real endpoints: /api/status, /api/explorer, /api/sync/position, /api/stream, /api/download, /api/proxy, /api/subtitles
 * - Sandboxed explorer strictly blocking ../ path traversal outside Downloads/QDM/
 */
class LocalStreamServer(
    private val context: Context,
    private val dao: QdmDao,
    private val logger: DiagnosticLogger
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val remoteProxy = RemoteStreamProxy(maxCacheBytes = 32L * 1024L * 1024L)
    private var serverSocket: ServerSocket? = null

    @Volatile var isRunning = false
        private set
    @Volatile var port: Int = 8080
        private set
    @Volatile var token: String = generateToken()
        private set

    @Volatile var activeTaskId: Long = -1L
    @Volatile var activeSourceKind: StreamSourceKind = StreamSourceKind.FILE
    @Volatile var activeFile: File? = null
    @Volatile var activeContentUri: Uri? = null
    @Volatile var activeRemoteUrl: String? = null
    @Volatile var activeRemoteHeaders: Map<String, String> = emptyMap()
    @Volatile var activeTitle: String = "QDM Stream"
    @Volatile var activeIsLive: Boolean = false
    @Volatile var activeIsHotspot: Boolean = false
    @Volatile var preBufferPercent: Int = 10
    @Volatile var keepAliveEnabled: Boolean = true
    @Volatile var lastActivityMs: Long = System.currentTimeMillis()

    private val qdmRoot: File get() = StorageRouter.getQdmRootDir(context).canonicalFile

    fun start(preferredPort: Int = 8080): Int {
        if (isRunning) return port
        token = generateToken()
        remoteProxy.clear()
        var chosen = preferredPort.coerceIn(1024, 65535)
        var sock: ServerSocket? = null
        while (chosen < minOf(65535, preferredPort + 25)) {
            try {
                sock = ServerSocket(chosen, 128, InetAddress.getByName("0.0.0.0"))
                break
            } catch (_: Throwable) {
                chosen++
            }
        }
        val bound = sock ?: throw IllegalStateException("No free port available starting at $preferredPort")
        serverSocket = bound
        port = bound.localPort
        isRunning = true
        lastActivityMs = System.currentTimeMillis()

        scope.launch {
            while (isRunning) {
                try {
                    val client = bound.accept()
                    NativeStreamEngine.tryTuneSocket(client)
                    client.soTimeout = 60_000
                    lastActivityMs = System.currentTimeMillis()
                    launch(Dispatchers.IO) { handleClientKeepAlive(client) }
                } catch (_: Throwable) {
                    if (!isRunning) break
                }
            }
        }
        logger.info("StreamServer", "LAN server bound to 0.0.0.0:$port engine=${NativeStreamEngine.engineInfo()}")
        return port
    }

    fun stop() {
        isRunning = false
        remoteProxy.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope.cancel()
    }

    private fun handleClientKeepAlive(socket: Socket) {
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream(), 64 * 1024)
            val output = BufferedOutputStream(s.getOutputStream(), 1024 * 1024)
            var requestsServed = 0

            while (isRunning && requestsServed < 250) {
                val requestLine = try {
                    readLineAscii(input)
                } catch (_: Throwable) {
                    break
                } ?: break
                if (requestLine.isBlank()) continue

                val parts = requestLine.split(' ')
                if (parts.size < 2) break
                val method = parts[0].uppercase(Locale.US)
                val rawTarget = parts[1]
                val httpVersion = parts.getOrNull(2)?.uppercase(Locale.US) ?: "HTTP/1.1"

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLineAscii(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase(Locale.US)] =
                            line.substring(idx + 1).trim()
                    }
                }

                val connHdr = headers["connection"]?.lowercase(Locale.US).orEmpty()
                val shouldKeepAlive = keepAliveEnabled &&
                    httpVersion != "HTTP/1.0" &&
                    !connHdr.contains("close")

                val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 1024 * 1024) ?: 0
                val bodyBytes = if (contentLength > 0) {
                    ByteArray(contentLength).also { buf ->
                        var readTotal = 0
                        while (readTotal < contentLength) {
                            val n = input.read(buf, readTotal, contentLength - readTotal)
                            if (n <= 0) break
                            readTotal += n
                        }
                    }
                } else ByteArray(0)

                lastActivityMs = System.currentTimeMillis()
                requestsServed++

                val path = rawTarget.substringBefore('?')
                val query = parseQuery(rawTarget.substringAfter('?', ""))
                val rangeHeader = headers["range"]
                val authorized = query["token"] == token

                val streamSucceeded = try {
                    when {
                        method == "OPTIONS" -> {
                            writeHeaders(output, 204, "No Content", "text/plain", 0L, shouldKeepAlive, emptyMap())
                            true
                        }
                        path == "/assets/hls.min.js" -> {
                            serveAsset(output, "web/hls.min.js", "application/javascript; charset=utf-8", shouldKeepAlive)
                            true
                        }
                        path == "/assets/player.css" -> {
                            serveAsset(output, "web/player.css", "text/css; charset=utf-8", shouldKeepAlive)
                            true
                        }
                        path == "/assets/audio-dsp.js" -> {
                            serveAsset(output, "web/audio-dsp.js", "application/javascript; charset=utf-8", shouldKeepAlive)
                            true
                        }
                        path == "/assets/player.js" -> {
                            serveAsset(output, "web/player.js", "application/javascript; charset=utf-8", shouldKeepAlive)
                            true
                        }
                        path == "/s/$token" -> {
                            servePlayerHtml(output, shouldKeepAlive)
                            true
                        }
                        path == "/media/$token" -> {
                            serveActiveSource(s, output, method == "HEAD", rangeHeader, shouldKeepAlive)
                        }
                        (path == "/api/status" || path == "/api/live") && authorized -> {
                            serveStatusTelemetry(output, shouldKeepAlive)
                            true
                        }
                        path == "/api/battery" && authorized -> {
                            serveBattery(output, shouldKeepAlive)
                            true
                        }
                        (path == "/api/explorer" || path == "/api/files") && authorized -> {
                            serveExplorerJson(output, query["path"].orEmpty(), shouldKeepAlive)
                            true
                        }
                        path == "/api/stream" && authorized -> {
                            val reqId = query["id"]
                            val reqPath = query["path"].orEmpty()
                            when {
                                reqId == "active" && reqPath.isBlank() -> {
                                    serveActiveSource(s, output, method == "HEAD", rangeHeader, shouldKeepAlive)
                                }
                                else -> {
                                    val target = resolveSandboxedFile(reqPath)
                                    if (target == null || !target.exists() || target.isDirectory) {
                                        sendSimple(output, 403, "text/plain", "Forbidden or missing", shouldKeepAlive)
                                        true
                                    } else {
                                        serveFile64(s, output, target, method == "HEAD", rangeHeader, asAttachment = false, shouldKeepAlive)
                                    }
                                }
                            }
                        }
                        path == "/api/download" && authorized -> {
                            val target = resolveSandboxedFile(query["path"].orEmpty())
                            if (target == null || !target.exists() || target.isDirectory) {
                                sendSimple(output, 403, "text/plain", "Forbidden or missing", shouldKeepAlive)
                                true
                            } else {
                                serveFile64(s, output, target, method == "HEAD", rangeHeader, asAttachment = true, shouldKeepAlive)
                            }
                        }
                        path == "/api/proxy" && authorized -> {
                            val targetUrl = query["url"].orEmpty()
                            if (!targetUrl.startsWith("http://", true) && !targetUrl.startsWith("https://", true)) {
                                sendSimple(output, 400, "text/plain", "Invalid proxy URL scheme", shouldKeepAlive)
                                true
                            } else {
                                remoteProxy.proxyRequest(
                                    targetUrl = targetUrl,
                                    baseHeaders = activeRemoteHeaders,
                                    rangeHeader = rangeHeader,
                                    headOnly = method == "HEAD",
                                    token = token,
                                    output = output,
                                    keepAlive = shouldKeepAlive,
                                    writeHeadersFn = { code, reason, type, len, ka, extra ->
                                        writeHeaders(output, code, reason, type, len, ka, extra)
                                    },
                                    sendErrorFn = { code, msg ->
                                        sendSimple(output, code, "text/plain; charset=utf-8", msg, false)
                                    }
                                )
                            }
                        }
                        path == "/api/subtitles" && authorized -> {
                            val target = resolveSandboxedFile(query["path"].orEmpty())
                            if (target == null || !target.exists() || target.isDirectory) {
                                sendSimple(output, 404, "text/plain", "Subtitle not found", shouldKeepAlive)
                            } else {
                                val charsetName = query["encoding"]?.ifBlank { "UTF-8" } ?: "UTF-8"
                                val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
                                val decoded = runCatching { String(target.readBytes(), charset) }.getOrDefault("")
                                sendSimple(output, 200, "text/plain; charset=utf-8", decoded, shouldKeepAlive)
                            }
                            true
                        }
                        path == "/api/sync/position" && authorized -> {
                            handleSyncPosition(output, method, query, bodyBytes, shouldKeepAlive)
                            true
                        }
                        else -> {
                            sendSimple(output, 404, "text/plain", "Not Found", shouldKeepAlive)
                            true
                        }
                    }
                } catch (_: Throwable) {
                    false
                }

                runCatching { output.flush() }
                if (!shouldKeepAlive || !streamSucceeded) break
            }
        }
    }

    private fun serveActiveSource(
        socket: Socket,
        output: OutputStream,
        headOnly: Boolean,
        rangeHeader: String?,
        keepAlive: Boolean
    ): Boolean {
        return when (activeSourceKind) {
            StreamSourceKind.FILE -> {
                val file = activeFile
                if (file == null || !file.exists()) {
                    sendSimple(output, 404, "text/plain", "Media file not found", keepAlive)
                    true
                } else {
                    serveFile64(socket, output, file, headOnly, rangeHeader, asAttachment = false, keepAlive)
                }
            }
            StreamSourceKind.CONTENT_URI -> {
                val uri = activeContentUri
                if (uri == null) {
                    sendSimple(output, 404, "text/plain", "Content URI unavailable", keepAlive)
                    true
                } else {
                    serveContentUri64(socket, output, uri, headOnly, rangeHeader, keepAlive)
                }
            }
            StreamSourceKind.REMOTE_URL -> {
                val url = activeRemoteUrl
                if (url.isNullOrBlank()) {
                    sendSimple(output, 404, "text/plain", "Remote URL unavailable", keepAlive)
                    true
                } else {
                    remoteProxy.proxyRequest(
                        targetUrl = url,
                        baseHeaders = activeRemoteHeaders,
                        rangeHeader = rangeHeader,
                        headOnly = headOnly,
                        token = token,
                        output = output,
                        keepAlive = keepAlive,
                        writeHeadersFn = { code, reason, type, len, ka, extra ->
                            writeHeaders(output, code, reason, type, len, ka, extra)
                        },
                        sendErrorFn = { code, msg ->
                            sendSimple(output, code, "text/plain; charset=utf-8", msg, false)
                        }
                    )
                }
            }
        }
    }

    private fun serveContentUri64(
        socket: Socket,
        output: OutputStream,
        uri: Uri,
        headOnly: Boolean,
        rangeHeader: String?,
        keepAlive: Boolean
    ): Boolean {
        val pfd: ParcelFileDescriptor = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")
        }.getOrNull() ?: run {
            sendSimple(output, 403, "text/plain", "Cannot open content:// stream", keepAlive)
            return true
        }
        return pfd.use { descriptor ->
            val fileLen = descriptor.statSize.takeIf { it > 0L } ?: 0L
            val mime = context.contentResolver.getType(uri) ?: "video/mp4"
            val extra = mutableMapOf("Accept-Ranges" to "bytes")

            if (fileLen <= 0L) {
                writeHeaders(output, 200, "OK", mime, -1L, false, extra)
                output.flush()
                if (headOnly) return@use true
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.copyTo(output, 128 * 1024) }
                }
                return@use false
            }

            val isRangeReq = !rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", true)
            val range = if (isRangeReq) DownloadTelemetry.parseByteRange64(rangeHeader, fileLen)
            else 0L..(fileLen - 1L)

            if (isRangeReq && range == null) {
                writeHeaders(
                    output, 416, "Range Not Satisfiable", "text/plain", 0L, keepAlive,
                    mapOf("Content-Range" to "bytes */$fileLen")
                )
                return@use true
            }

            val start = range!!.first
            val end = range.last
            val contentLen = end - start + 1L
            val code = if (isRangeReq) 206 else 200
            val reason = if (isRangeReq) "Partial Content" else "OK"
            if (isRangeReq) extra["Content-Range"] = "bytes $start-$end/$fileLen"

            writeHeaders(output, code, reason, mime, contentLen, keepAlive, extra)
            if (headOnly || contentLen <= 0L) return@use true
            NativeStreamEngine.streamPfdRange(descriptor, socket, output, start, contentLen)
        }
    }

    private fun handleSyncPosition(
        output: OutputStream,
        method: String,
        query: Map<String, String>,
        bodyBytes: ByteArray,
        keepAlive: Boolean
    ) {
        if (method == "POST") {
            val obj = runCatching { JSONObject(String(bodyBytes, Charsets.UTF_8)) }.getOrNull()
            val tid = obj?.optLong("taskId", -1L) ?: -1L
            val posMs = (obj?.optLong("positionMs", 0L) ?: 0L).coerceAtLeast(0L)
            val speed = (obj?.optDouble("playbackSpeed", 1.0)?.toFloat() ?: 1.0f).coerceIn(0.5f, 2.0f)
            val subOffsetMs = obj?.optLong("subtitleOffsetMs", 0L) ?: 0L
            val subSizeSp = (obj?.optInt("subtitleSizeSp", 18) ?: 18).coerceIn(14, 44)
            if (tid > 0L) {
                runBlocking {
                    runCatching {
                        dao.updatePlaybackContext(tid, posMs, speed, subOffsetMs, subSizeSp)
                    }
                }
            }
            sendSimple(output, 200, "application/json", """{"ok":true}""", keepAlive)
        } else {
            val tid = query["taskId"]?.toLongOrNull() ?: activeTaskId
            val task = if (tid > 0L) runBlocking { dao.getTask(tid) } else null
            val json = JSONObject().apply {
                put("taskId", tid)
                put("positionMs", task?.lastPlaybackPositionMs ?: 0L)
                put("playbackSpeed", (task?.playbackSpeed ?: 1.0f).toDouble())
                put("subtitleOffsetMs", task?.subtitleOffsetMs ?: 0L)
                put("subtitleSizeSp", task?.subtitleSizeSp ?: 18)
            }.toString()
            sendSimple(output, 200, "application/json; charset=utf-8", json, keepAlive)
        }
    }

    private fun servePlayerHtml(output: OutputStream, keepAlive: Boolean) {
        val raw = context.assets.open("web/player.html").bufferedReader(Charsets.UTF_8).readText()
        val isHls = when (activeSourceKind) {
            StreamSourceKind.FILE -> activeFile?.extension?.equals("m3u8", true) == true
            StreamSourceKind.REMOTE_URL -> activeRemoteUrl?.let { RemoteStreamProxy.looksLikePlaylistUrl(it) || it.contains(".m3u8", true) } == true
            StreamSourceKind.CONTENT_URI -> false
        }
        val mediaUrl = when (activeSourceKind) {
            StreamSourceKind.REMOTE_URL -> {
                val u = activeRemoteUrl.orEmpty()
                if (u.isNotBlank()) RemoteStreamProxy.proxyPath(u, token) else "/media/$token"
            }
            else -> "/media/$token"
        }
        val avail = if (activeSourceKind == StreamSourceKind.FILE) activeFile?.length() ?: 0L else 0L
        val safeTitle = activeTitle.replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val modeLabel = if (activeIsHotspot) "Hotspot" else "Wi-Fi"
        val html = raw
            .replace("__TOKEN__", token)
            .replace("__MEDIA_URL__", mediaUrl)
            .replace("__TITLE__", safeTitle)
            .replace("__IS_HLS__", isHls.toString())
            .replace("__IS_LIVE__", activeIsLive.toString())
            .replace("__AVAILABLE_BYTES__", avail.toString())
            .replace("__TASK_ID__", activeTaskId.toString())
            .replace("__PREBUFFER_PCT__", preBufferPercent.toString())
            .replace("__MODE_LABEL__", modeLabel)
            .replace("__SOURCE_KIND__", activeSourceKind.name)
            .replace("__ENGINE__", NativeStreamEngine.engineInfo())
        val bytes = html.toByteArray(Charsets.UTF_8)
        writeHeaders(output, 200, "OK", "text/html; charset=utf-8", bytes.size.toLong(), keepAlive, emptyMap())
        output.write(bytes)
    }

    private fun serveAsset(output: OutputStream, assetPath: String, contentType: String, keepAlive: Boolean) {
        val bytes = runCatching { context.assets.open(assetPath).use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            sendSimple(output, 404, "text/plain", "Asset missing", keepAlive)
            return
        }
        writeHeaders(
            output, 200, "OK", contentType, bytes.size.toLong(), keepAlive,
            mapOf("Cache-Control" to "public, max-age=86400")
        )
        output.write(bytes)
    }

    private fun readBatteryPair(): Pair<Int, Boolean> {
        val bat = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) (level * 100) / scale else 100
        val status = bat?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    private fun serveBattery(output: OutputStream, keepAlive: Boolean) {
        val (pct, charging) = readBatteryPair()
        sendSimple(output, 200, "application/json", """{"level":$pct,"charging":$charging}""", keepAlive)
    }

    private fun serveStatusTelemetry(output: OutputStream, keepAlive: Boolean) {
        val task = if (activeTaskId > 0L) runBlocking { dao.getTask(activeTaskId) } else null
        val diskLen = if (activeSourceKind == StreamSourceKind.FILE) activeFile?.takeIf { it.exists() }?.length() ?: 0L else 0L
        val downloaded = maxOf(task?.downloadedBytes ?: 0L, diskLen)
        val total = task?.totalBytes ?: diskLen
        val pct = if (total > 0L) ((downloaded.toDouble() * 100.0) / total.toDouble()).coerceIn(0.0, 100.0) else 100.0
        val dlSpeed = task?.speedBytesPerSec ?: 0L
        val isLive = activeIsLive || (task != null && task.statusEnum != DownloadStatus.COMPLETED)
        val (battPct, charging) = readBatteryPair()
        val json = JSONObject().apply {
            put("isLive", isLive)
            put("downloadedBytes", downloaded)
            put("totalBytes", total)
            put("percent", pct)
            put("speedBytesPerSec", dlSpeed)
            put("serverRateBps", NativeStreamEngine.getLastRateBps())
            put("proxyCacheBytes", remoteProxy.getCacheUsageBytes())
            put("ringBufferBytes", NativeStreamEngine.RING_BUFFER_BYTES)
            put("engine", NativeStreamEngine.engineInfo())
            put("battery", battPct)
            put("charging", charging)
            put("mode", if (activeIsHotspot) "Hotspot" else "Wi-Fi")
            put("sourceKind", activeSourceKind.name)
            put("preBufferPercent", preBufferPercent)
        }.toString()
        sendSimple(output, 200, "application/json; charset=utf-8", json, keepAlive)
    }

    private fun serveExplorerJson(output: OutputStream, relPath: String, keepAlive: Boolean) {
        val dir = resolveSandboxedFile(relPath) ?: qdmRoot
        val allTasks = runBlocking { runCatching { dao.getActiveTasks() }.getOrDefault(emptyList()) }
        val items = JSONArray()
        dir.listFiles()
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            ?.forEach { file ->
                val rel = file.canonicalPath.removePrefix(qdmRoot.canonicalPath).trimStart(File.separatorChar)
                    .replace(File.separatorChar, '/')
                val encRel = URLEncoder.encode(rel, "UTF-8")
                val matchingTask = allTasks.firstOrNull { File(it.filePath).canonicalPath == runCatching { file.canonicalPath }.getOrNull() }
                items.put(
                    JSONObject().apply {
                        put("name", file.name)
                        put("path", rel)
                        put("isDir", file.isDirectory)
                        put("size", if (file.isDirectory) 0L else file.length())
                        put("ext", if (file.isDirectory) "" else file.extension.lowercase(Locale.US))
                        put("streamUrl", if (file.isDirectory) "" else "/api/stream?path=$encRel&token=$token")
                        put("downloadUrl", if (file.isDirectory) "" else "/api/download?path=$encRel&token=$token")
                        put("resumeMs", matchingTask?.lastPlaybackPositionMs ?: 0L)
                    }
                )
            }
        val cleanPath = dir.canonicalPath.removePrefix(qdmRoot.canonicalPath).trimStart(File.separatorChar).replace(File.separatorChar, '/')
        sendSimple(
            output, 200, "application/json; charset=utf-8",
            JSONObject().put("path", cleanPath).put("items", items).toString(),
            keepAlive
        )
    }

    /**
     * Sandboxed path resolver strictly blocking ../ path traversal outside Downloads/QDM/.
     */
    fun resolveSandboxedFile(relPath: String): File? {
        val clean = relPath.replace('\\', '/').trimStart('/')
        if (clean.contains("..")) return null
        return runCatching {
            val candidate = if (clean.isEmpty()) qdmRoot else File(qdmRoot, clean)
            val canonical = candidate.canonicalFile
            if (canonical.path == qdmRoot.path || canonical.path.startsWith(qdmRoot.path + File.separator)) {
                canonical
            } else null
        }.getOrNull()
    }

    private fun serveFile64(
        socket: Socket,
        output: OutputStream,
        file: File,
        headOnly: Boolean,
        rangeHeader: String?,
        asAttachment: Boolean,
        keepAlive: Boolean
    ): Boolean {
        val fileLen: Long = file.length()
        val mime = guessMime(file.extension)
        val extra = mutableMapOf("Accept-Ranges" to "bytes")
        if (asAttachment) {
            extra["Content-Disposition"] = "attachment; filename=\"${file.name.replace("\"", "_")}\""
        }

        val isRangeReq = !rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", true)
        val range = if (isRangeReq) {
            DownloadTelemetry.parseByteRange64(rangeHeader, fileLen)
        } else {
            if (fileLen > 0L) 0L..(fileLen - 1L) else null
        }

        if (isRangeReq && range == null) {
            writeHeaders(
                output, 416, "Range Not Satisfiable", "text/plain", 0L, keepAlive,
                mapOf("Content-Range" to "bytes */$fileLen")
            )
            return true
        }

        val start = range?.first ?: 0L
        val end = range?.last ?: 0L
        val contentLen = if (fileLen == 0L || range == null) 0L else (end - start + 1L)
        val statusCode = if (isRangeReq) 206 else 200
        val reason = if (isRangeReq) "Partial Content" else "OK"
        if (isRangeReq) {
            extra["Content-Range"] = "bytes $start-$end/$fileLen"
        }

        writeHeaders(output, statusCode, reason, mime, contentLen, keepAlive, extra)
        output.flush()
        if (headOnly || contentLen <= 0L) return true
        return NativeStreamEngine.streamFileRange(
            file = file,
            socket = socket,
            output = output,
            startOffset = start,
            length = contentLen,
            preferZeroCopy = !activeIsLive
        )
    }

    private fun writeHeaders(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        keepAlive: Boolean,
        extra: Map<String, String>
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Type: $contentType\r\n")
        if (contentLength >= 0L) sb.append("Content-Length: $contentLength\r\n")
        if (keepAlive) {
            sb.append("Connection: keep-alive\r\n")
            sb.append("Keep-Alive: timeout=45, max=250\r\n")
        } else {
            sb.append("Connection: close\r\n")
        }
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Headers: Content-Type, Range, Origin, Referer\r\n")
        sb.append("Access-Control-Expose-Headers: Content-Range, Content-Length, Accept-Ranges, X-QDM-Cache\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n")
        extra.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun sendSimple(output: OutputStream, code: Int, type: String, body: String, keepAlive: Boolean) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        writeHeaders(output, code, if (code == 200) "OK" else "Error", type, bytes.size.toLong(), keepAlive, emptyMap())
        output.write(bytes)
    }

    private fun readLineAscii(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
            if (sb.length > 8192) break
        }
        return sb.toString()
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        return qs.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault(pair.substring(0, idx))
                val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault(pair.substring(idx + 1))
                k to v
            }
        }.toMap()
    }

    private fun guessMime(ext: String): String = when (ext.lowercase(Locale.US)) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "mp3" -> "audio/mpeg"
        "srt" -> "text/plain; charset=utf-8"
        "vtt" -> "text/vtt; charset=utf-8"
        else -> "application/octet-stream"
    }

    private fun generateToken(): String {
        val bytes = ByteArray(10)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
