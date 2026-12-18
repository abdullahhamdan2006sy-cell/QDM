package com.qdm.downloadmanager.android.stream

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.db.QdmDao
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
import java.io.FileInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.channels.Channels
import java.security.SecureRandom
import java.util.Locale

class LocalStreamServer(
    private val context: Context,
    private val dao: QdmDao,
    private val logger: DiagnosticLogger
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    @Volatile var isRunning = false
        private set
    @Volatile var port: Int = 8080
        private set
    @Volatile var token: String = generateToken()
        private set
    @Volatile var activeTaskId: Long = -1L
    @Volatile var activeFile: File? = null
    @Volatile var activeTitle: String = "QDM Stream"
    @Volatile var activeIsLive: Boolean = false
    @Volatile var lastActivityMs: Long = System.currentTimeMillis()

    private val qdmRoot: File get() = StorageRouter.getQdmRootDir(context).canonicalFile

    fun start(preferredPort: Int = 8080): Int {
        if (isRunning) return port
        token = generateToken()
        var chosen = preferredPort
        var sock: ServerSocket? = null
        while (chosen < preferredPort + 20) {
            try {
                sock = ServerSocket(chosen, 64, InetAddress.getByName("0.0.0.0"))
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
                    client.tcpNoDelay = true
                    client.sendBufferSize = 512 * 1024
                    client.receiveBufferSize = 256 * 1024
                    client.soTimeout = 60_000
                    lastActivityMs = System.currentTimeMillis()
                    launch(Dispatchers.IO) { handleClient(client) }
                } catch (_: Throwable) {
                    if (!isRunning) break
                }
            }
        }
        logger.info("StreamServer", "LAN server bound to 0.0.0.0:$port")
        return port
    }

    fun stop() {
        isRunning = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope.cancel()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream(), 64 * 1024)
            val output = BufferedOutputStream(s.getOutputStream(), 512 * 1024)

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val rawTarget = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase(Locale.US)] = line.substring(idx + 1).trim()
            }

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

            val path = rawTarget.substringBefore('?')
            val query = parseQuery(rawTarget.substringAfter('?', ""))
            val rangeHeader = headers["range"]

            when {
                path == "/assets/hls.min.js" -> serveAsset(output, "web/hls.min.js", "application/javascript")
                path == "/s/$token" -> servePlayerHtml(output)
                path == "/media/$token" -> {
                    val file = activeFile
                    if (file == null || !file.exists()) {
                        sendSimple(output, 404, "text/plain", "Media not found")
                    } else {
                        serveFileZeroCopy(output, file, method == "HEAD", rangeHeader, asAttachment = false)
                    }
                }
                path == "/api/battery" && query["token"] == token -> serveBattery(output)
                path == "/api/files" && query["token"] == token -> serveExplorerJson(output, query["path"].orEmpty())
                path == "/api/stream" && query["token"] == token -> {
                    val target = resolveSandboxedFile(query["path"].orEmpty())
                    if (target == null || !target.exists() || target.isDirectory) {
                        sendSimple(output, 403, "text/plain", "Forbidden or missing")
                    } else {
                        serveFileZeroCopy(output, target, method == "HEAD", rangeHeader, asAttachment = false)
                    }
                }
                path == "/api/download" && query["token"] == token -> {
                    val target = resolveSandboxedFile(query["path"].orEmpty())
                    if (target == null || !target.exists() || target.isDirectory) {
                        sendSimple(output, 403, "text/plain", "Forbidden or missing")
                    } else {
                        serveFileZeroCopy(output, target, method == "HEAD", rangeHeader, asAttachment = true)
                    }
                }
                path == "/api/sync/position" && query["token"] == token -> {
                    if (method == "POST") {
                        val obj = runCatching { JSONObject(String(bodyBytes, Charsets.UTF_8)) }.getOrNull()
                        val tid = obj?.optLong("taskId", -1L) ?: -1L
                        val posMs = obj?.optLong("positionMs", 0L) ?: 0L
                        if (tid > 0L && posMs >= 0L) {
                            runBlocking { runCatching { dao.updatePlaybackPosition(tid, posMs) } }
                        }
                        sendSimple(output, 200, "application/json", """{"ok":true}""")
                    } else {
                        val tid = query["taskId"]?.toLongOrNull() ?: activeTaskId
                        val posMs = if (tid > 0L) {
                            runBlocking { dao.getTask(tid)?.lastPlaybackPositionMs ?: 0L }
                        } else 0L
                        sendSimple(output, 200, "application/json", """{"taskId":$tid,"positionMs":$posMs}""")
                    }
                }
                else -> sendSimple(output, 404, "text/plain", "Not Found")
            }
            output.flush()
        }
    }

    private fun servePlayerHtml(output: OutputStream) {
        val raw = context.assets.open("web/player.html").bufferedReader(Charsets.UTF_8).readText()
        val f = activeFile
        val isHls = f?.extension?.equals("m3u8", true) == true
        val avail = f?.length() ?: 0L
        val safeTitle = activeTitle.replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val html = raw
            .replace("__TOKEN__", token)
            .replace("__MEDIA_URL__", "/media/$token")
            .replace("__TITLE__", safeTitle)
            .replace("__IS_HLS__", isHls.toString())
            .replace("__IS_LIVE__", activeIsLive.toString())
            .replace("__AVAILABLE_BYTES__", avail.toString())
            .replace("__TASK_ID__", activeTaskId.toString())
        val bytes = html.toByteArray(Charsets.UTF_8)
        writeHeaders(output, 200, "OK", "text/html; charset=utf-8", bytes.size.toLong(), emptyMap())
        output.write(bytes)
    }

    private fun serveAsset(output: OutputStream, assetPath: String, contentType: String) {
        val bytes = runCatching { context.assets.open(assetPath).use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            sendSimple(output, 404, "text/plain", "Asset missing")
            return
        }
        writeHeaders(
            output, 200, "OK", contentType, bytes.size.toLong(),
            mapOf("Cache-Control" to "public, max-age=86400")
        )
        output.write(bytes)
    }

    private fun serveBattery(output: OutputStream) {
        val bat = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) (level * 100) / scale else 100
        val status = bat?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        sendSimple(output, 200, "application/json", """{"level":$pct,"charging":$charging}""")
    }

    private fun serveExplorerJson(output: OutputStream, relPath: String) {
        val dir = resolveSandboxedFile(relPath) ?: qdmRoot
        val items = JSONArray()
        dir.listFiles()
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            ?.forEach { file ->
                val rel = file.canonicalPath.removePrefix(qdmRoot.canonicalPath).trimStart(File.separatorChar)
                    .replace(File.separatorChar, '/')
                items.put(
                    JSONObject().apply {
                        put("name", file.name)
                        put("path", rel)
                        put("isDir", file.isDirectory)
                        put("size", if (file.isDirectory) 0L else file.length())
                    }
                )
            }
        sendSimple(output, 200, "application/json; charset=utf-8", JSONObject().put("items", items).toString())
    }

    /**
     * Sandboxed path resolver strictly blocking ../ path traversal outside Downloads/QDM/.
     */
    private fun resolveSandboxedFile(relPath: String): File? {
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

    /**
     * Zero-copy FileChannel.transferTo HTTP/1.1 Range (206 / 416 / HEAD) responder.
     */
    private fun serveFileZeroCopy(
        output: OutputStream,
        file: File,
        headOnly: Boolean,
        rangeHeader: String?,
        asAttachment: Boolean
    ) {
        val fileLen = file.length()
        val mime = guessMime(file.extension)
        val extra = mutableMapOf("Accept-Ranges" to "bytes")
        if (asAttachment) {
            extra["Content-Disposition"] = "attachment; filename=\"${file.name.replace("\"", "_")}\""
        }

        var start = 0L
        var end = (fileLen - 1L).coerceAtLeast(0L)
        var statusCode = 200
        var reason = "OK"

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", true) && fileLen > 0L) {
            val spec = rangeHeader.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val startStr = spec.substring(0, dash).trim()
                val endStr = spec.substring(dash + 1).trim()
                if (startStr.isEmpty() && endStr.isNotEmpty()) {
                    val suffix = endStr.toLongOrNull() ?: 0L
                    start = (fileLen - suffix).coerceAtLeast(0L)
                } else {
                    start = startStr.toLongOrNull() ?: 0L
                    end = if (endStr.isEmpty()) fileLen - 1L else (endStr.toLongOrNull() ?: (fileLen - 1L)).coerceAtMost(fileLen - 1L)
                }
                if (start > end || start >= fileLen) {
                    writeHeaders(output, 416, "Range Not Satisfiable", "text/plain", 0L, mapOf("Content-Range" to "bytes */$fileLen"))
                    return
                }
                statusCode = 206
                reason = "Partial Content"
                extra["Content-Range"] = "bytes $start-$end/$fileLen"
            }
        }

        val contentLen = if (fileLen == 0L) 0L else (end - start + 1L)
        writeHeaders(output, statusCode, reason, mime, contentLen, extra)
        output.flush()
        if (headOnly || contentLen <= 0L) return

        FileInputStream(file).use { fis ->
            val inChannel = fis.channel
            val outChannel = Channels.newChannel(output)
            var pos = start
            var remaining = contentLen
            val step = 512L * 1024L
            while (remaining > 0L) {
                val transferred = inChannel.transferTo(pos, minOf(step, remaining), outChannel)
                if (transferred <= 0L) break
                pos += transferred
                remaining -= transferred
            }
        }
    }

    private fun writeHeaders(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        extra: Map<String, String>
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Type: $contentType\r\n")
        sb.append("Content-Length: $contentLength\r\n")
        sb.append("Connection: close\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        extra.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun sendSimple(output: OutputStream, code: Int, type: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        writeHeaders(output, code, if (code == 200) "OK" else "Error", type, bytes.size.toLong(), emptyMap())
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
        val bytes = ByteArray(9)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
