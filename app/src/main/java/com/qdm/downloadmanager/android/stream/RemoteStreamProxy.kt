package com.qdm.downloadmanager.android.stream

import com.qdm.downloadmanager.android.core.net.HttpClientProvider
import java.io.OutputStream
import java.net.URI
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.Locale

/**
 * High-speed local reverse proxy for remote http(s):// and HLS (.m3u8) streams with a 32 MB LRU RAM cache.
 * - Forwards all original headers (Referer, User-Agent, Origin, Cookie, custom) & Range requests
 * - Eliminates CORS tainting so Web Audio API DSP graph has full access to proxied streams
 * - Rewrites HLS master/media playlists & #EXT-X-KEY URIs so every segment stays on local origin
 */
class RemoteStreamProxy(
    private val maxCacheBytes: Long = 32L * 1024L * 1024L // 32 MB cache
) {
    private data class CachedEntry(
        val contentType: String,
        val bytes: ByteArray,
        val totalSize: Long,
        val acceptRanges: Boolean
    )

    private val lock = Any()
    private val lru = LinkedHashMap<String, CachedEntry>(32, 0.75f, true)
    private var currentCacheBytes = 0L

    fun clear() {
        synchronized(lock) {
            lru.clear()
            currentCacheBytes = 0L
        }
    }

    fun getCacheUsageBytes(): Long = synchronized(lock) { currentCacheBytes }

    private fun getCached(key: String): CachedEntry? = synchronized(lock) { lru[key] }

    private fun putCached(key: String, entry: CachedEntry) {
        if (entry.bytes.size > (maxCacheBytes / 2).toInt()) return // Do not evict whole cache for a single giant file
        synchronized(lock) {
            lru.remove(key)?.let { currentCacheBytes -= it.bytes.size }
            while (currentCacheBytes + entry.bytes.size > maxCacheBytes && lru.isNotEmpty()) {
                val eldest = lru.entries.iterator()
                val removed = eldest.next()
                currentCacheBytes -= removed.value.bytes.size
                eldest.remove()
            }
            lru[key] = entry
            currentCacheBytes += entry.bytes.size
        }
    }

    fun proxyRequest(
        targetUrl: String,
        baseHeaders: Map<String, String>,
        rangeHeader: String?,
        headOnly: Boolean,
        token: String,
        output: OutputStream,
        keepAlive: Boolean,
        writeHeadersFn: (code: Int, reason: String, contentType: String, contentLength: Long, keepAlive: Boolean, extra: Map<String, String>) -> Unit,
        sendErrorFn: (code: Int, message: String) -> Unit
    ): Boolean {
        val isPlaylist = looksLikePlaylistUrl(targetUrl)

        // Check 32 MB RAM cache for whole small/medium objects (e.g., HLS segments, AES keys, init mp4)
        val cacheKey = if (rangeHeader.isNullOrBlank()) targetUrl else "$targetUrl|R:$rangeHeader"
        if (!headOnly && !isPlaylist) {
            getCached(cacheKey)?.let { cached ->
                val extra = mutableMapOf<String, String>()
                if (cached.acceptRanges) extra["Accept-Ranges"] = "bytes"
                extra["X-QDM-Cache"] = "HIT"
                writeHeadersFn(200, "OK", cached.contentType, cached.bytes.size.toLong(), keepAlive, extra)
                output.write(cached.bytes)
                return true
            }
        }

        val extraHeaders = buildMap {
            if (!rangeHeader.isNullOrBlank() && !isPlaylist) {
                put("Range", rangeHeader)
            }
        }

        return try {
            HttpClientProvider.executeWithHeaderForwarding(
                client = HttpClientProvider.proxyClient,
                url = targetUrl,
                method = if (headOnly) "HEAD" else "GET",
                headers = baseHeaders,
                extraHeaders = extraHeaders
            ).use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    sendErrorFn(resp.code, "Upstream HTTP ${resp.code}")
                    return true
                }

                val cType = resp.header("Content-Type") ?: guessMimeFromUrl(targetUrl)
                val finalUrl = resp.request.url.toString()
                val bodyIsPlaylist = isPlaylist ||
                    cType.contains("mpegurl", ignoreCase = true) ||
                    (resp.code == 200 && runCatching { resp.peekBody(32).string().trimStart().startsWith("#EXTM3U") }.getOrDefault(false))

                if (bodyIsPlaylist && !headOnly) {
                    val rawPlaylist = resp.body?.string().orEmpty()
                    val rewritten = rewriteHlsPlaylist(rawPlaylist, finalUrl, token)
                    val bytes = rewritten.toByteArray(Charsets.UTF_8)
                    writeHeadersFn(
                        200, "OK", "application/vnd.apple.mpegurl; charset=utf-8",
                        bytes.size.toLong(), keepAlive,
                        mapOf("Cache-Control" to "no-store")
                    )
                    output.write(bytes)
                    return true
                }

                val respCode = resp.code
                val reason = if (respCode == 206) "Partial Content" else "OK"
                val contentLength = resp.body?.contentLength()?.takeIf { it >= 0L }
                    ?: resp.header("Content-Length")?.toLongOrNull()
                    ?: -1L
                val outExtra = mutableMapOf<String, String>()
                resp.header("Accept-Ranges")?.let { outExtra["Accept-Ranges"] = it }
                    ?: run { outExtra["Accept-Ranges"] = "bytes" }
                resp.header("Content-Range")?.let { outExtra["Content-Range"] = it }
                outExtra["X-QDM-Cache"] = "MISS"

                if (headOnly || contentLength == 0L) {
                    writeHeadersFn(respCode, reason, cType, contentLength.coerceAtLeast(0L), keepAlive, outExtra)
                    return true
                }

                val shouldBufferForCache = !bodyIsPlaylist && respCode == 200 && contentLength in 1L..(8L * 1024L * 1024L)
                if (shouldBufferForCache) {
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    putCached(
                        cacheKey,
                        CachedEntry(
                            contentType = cType,
                            bytes = bytes,
                            totalSize = bytes.size.toLong(),
                            acceptRanges = outExtra["Accept-Ranges"]?.equals("bytes", true) == true
                        )
                    )
                    writeHeadersFn(respCode, reason, cType, bytes.size.toLong(), keepAlive, outExtra)
                    output.write(bytes)
                    return true
                }

                val effectiveKeepAlive = keepAlive && contentLength >= 0L
                writeHeadersFn(respCode, reason, cType, contentLength, effectiveKeepAlive, outExtra)
                output.flush()
                val stream = resp.body?.byteStream() ?: return true
                val buf = ByteArray(128 * 1024)
                stream.use { s ->
                    while (true) {
                        val n = s.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                }
                effectiveKeepAlive
            }
        } catch (t: Throwable) {
            sendErrorFn(502, "Proxy error: ${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    companion object {
        fun looksLikePlaylistUrl(url: String): Boolean {
            val clean = url.substringBefore('#').substringBefore('?').lowercase(Locale.US)
            return clean.endsWith(".m3u8") || clean.endsWith(".m3u")
        }

        fun rewriteHlsPlaylist(content: String, baseUrl: String, token: String): String {
            val uriAttrRegex = Regex("""URI="([^"]+)"""")
            return content.lineSequence().joinToString("\n") { line ->
                val trimmed = line.trim()
                when {
                    trimmed.isEmpty() -> line
                    trimmed.startsWith("#") -> {
                        if (trimmed.contains("URI=\"")) {
                            uriAttrRegex.replace(line) { m ->
                                val resolved = resolveUrl(baseUrl, m.groupValues[1])
                                """URI="${proxyPath(resolved, token)}""""
                            }
                        } else line
                    }
                    else -> {
                        val resolved = resolveUrl(baseUrl, trimmed)
                        proxyPath(resolved, token)
                    }
                }
            }
        }

        fun proxyPath(remoteUrl: String, token: String): String {
            val enc = URLEncoder.encode(remoteUrl, "UTF-8")
            val tk = URLEncoder.encode(token, "UTF-8")
            return "/api/proxy?url=$enc&token=$tk"
        }

        fun resolveUrl(baseUrl: String, ref: String): String {
            if (ref.startsWith("http://", true) || ref.startsWith("https://", true)) return ref
            return runCatching { URI(baseUrl).resolve(ref).toString() }.getOrDefault(ref)
        }

        private fun guessMimeFromUrl(url: String): String {
            val clean = url.substringBefore('#').substringBefore('?').lowercase(Locale.US)
            return when {
                clean.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
                clean.endsWith(".ts") -> "video/mp2t"
                clean.endsWith(".m4s") -> "video/iso.segment"
                clean.endsWith(".mp4") -> "video/mp4"
                clean.endsWith(".webm") -> "video/webm"
                clean.endsWith(".mkv") -> "video/x-matroska"
                else -> "application/octet-stream"
            }
        }
    }
}
