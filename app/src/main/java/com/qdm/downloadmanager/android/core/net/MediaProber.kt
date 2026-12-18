package com.qdm.downloadmanager.android.core.net

import com.qdm.downloadmanager.android.core.engine.DownloadTelemetry
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.model.DownloadKind
import com.qdm.downloadmanager.android.data.model.IncomingCaptureRequest
import com.qdm.downloadmanager.android.data.model.ProbedMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.util.Locale
import java.util.concurrent.TimeUnit

object HttpClientProvider {
    val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
            // Disable OkHttp's header-stripping auto-redirect so we manually re-forward headers on every 301/302/303/307/308 hop
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    val probeClient: OkHttpClient by lazy {
        sharedClient.newBuilder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val proxyClient: OkHttpClient by lazy {
        sharedClient.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Executes an HTTP request following up to 8 redirects (including http <-> https)
     * while faithfully preserving Referer, User-Agent, Origin, Cookie, and custom headers on every hop.
     */
    fun executeWithHeaderForwarding(
        client: OkHttpClient,
        url: String,
        method: String,
        headers: Map<String, String>,
        extraHeaders: Map<String, String> = emptyMap(),
        maxRedirects: Int = 8
    ): Response {
        var currentUrl = url
        var currentMethod = method.uppercase(Locale.US)
        var hops = 0
        while (true) {
            val builder = Request.Builder().url(currentUrl)
            if (currentMethod == "HEAD") builder.head() else builder.get()
            headers.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) builder.header(k, v) }
            extraHeaders.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) builder.header(k, v) }

            val response = client.newCall(builder.build()).execute()
            val code = response.code
            if (code in setOf(301, 302, 303, 307, 308) && hops < maxRedirects) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect HTTP $code missing Location header")
                }
                currentUrl = runCatching { java.net.URI(currentUrl).resolve(location).toString() }
                    .getOrDefault(location)
                if (code == 303) currentMethod = "GET"
                hops++
                continue
            }
            return response
        }
    }
}

class MediaProber(
    private val defaultUserAgent: () -> String
) {
    /**
     * Probes with GET Range: bytes=0-0 (or HEAD fallback), following all redirects with full header forwarding.
     * Reports explicit probeError instead of silently pretending a broken link succeeded.
     */
    suspend fun probe(req: IncomingCaptureRequest, preferredHlsExt: String = "mp4"): ProbedMedia =
        withContext(Dispatchers.IO) {
            val effectiveHeaders = buildMap {
                putAll(req.headers)
                if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    put("User-Agent", defaultUserAgent())
                }
            }

            if (isHlsUrl(req.url) || isHlsMime(req.mimeType)) {
                val fileName = StorageRouter.resolveFileNameAndExtension(
                    explicitTitle = req.rawTitle,
                    contentDisposition = null,
                    url = req.url,
                    mimeType = req.mimeType ?: "application/x-mpegurl",
                    isHls = true,
                    preferredHlsExt = preferredHlsExt
                )
                return@withContext ProbedMedia(
                    url = req.url,
                    suggestedFileName = fileName,
                    mimeType = req.mimeType ?: "application/x-mpegurl",
                    contentLength = -1L,
                    acceptsRange = false,
                    etag = null,
                    lastModified = null,
                    kind = DownloadKind.HLS_STREAM,
                    headers = effectiveHeaders,
                    secureUri = req.secureUri,
                    folderCategory = StorageRouter.routeFolder(req.url, fileName, effectiveHeaders["Referer"]),
                    isDownloadable = true
                )
            }

            var contentLength = -1L
            var acceptsRange = false
            var mimeType = req.mimeType
            var contentDisposition: String? = null
            var etag: String? = null
            var lastModified: String? = null
            var finalUrl = req.url
            var probeError: String? = null
            var looksLikeM3u8Body = false

            // Primary probe: GET Range: bytes=0-0 (relies on 206 verification + works on servers blocking HEAD)
            try {
                HttpClientProvider.executeWithHeaderForwarding(
                    client = HttpClientProvider.probeClient,
                    url = req.url,
                    method = "GET",
                    headers = effectiveHeaders,
                    extraHeaders = mapOf("Range" to "bytes=0-0")
                ).use { resp ->
                    finalUrl = resp.request.url.toString()
                    mimeType = resp.header("Content-Type") ?: mimeType
                    contentDisposition = resp.header("Content-Disposition")
                    etag = resp.header("ETag")
                    lastModified = resp.header("Last-Modified")

                    if (resp.code == 206) {
                        val cr = resp.header("Content-Range")
                        val parsedTotal = cr?.substringAfter('/', "")?.trim()?.toLongOrNull() ?: -1L
                        val acceptHeader = resp.header("Accept-Ranges")
                        if (parsedTotal > 0L) {
                            contentLength = parsedTotal
                            acceptsRange = acceptHeader == null || acceptHeader.equals("bytes", true)
                        }
                    } else if (resp.isSuccessful) {
                        // Server ignored Range -> single stream only!
                        acceptsRange = false
                        contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    } else {
                        probeError = DownloadTelemetry.explainHttpCode(resp.code)
                    }

                    // Peek first 16 bytes for #EXTM3U HLS playlist magic header
                    if (resp.isSuccessful || resp.code == 206) {
                        val peek = runCatching { resp.peekBody(32).string() }.getOrDefault("")
                        if (peek.trimStart().startsWith("#EXTM3U")) {
                            looksLikeM3u8Body = true
                        }
                    }
                }
            } catch (t: Throwable) {
                probeError = DownloadTelemetry.explainThrowable(t)
            }

            val detectedHls = looksLikeM3u8Body || isHlsUrl(finalUrl) || isHlsMime(mimeType)
            val resolvedName = StorageRouter.resolveFileNameAndExtension(
                explicitTitle = req.rawTitle,
                contentDisposition = contentDisposition,
                url = finalUrl,
                mimeType = mimeType,
                isHls = detectedHls,
                preferredHlsExt = preferredHlsExt
            )
            val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US)
            val isHtmlPage = normalizedMime == "text/html" && !detectedHls && contentDisposition == null
            val referer = effectiveHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value

            ProbedMedia(
                url = finalUrl,
                suggestedFileName = resolvedName,
                mimeType = mimeType,
                contentLength = if (detectedHls) -1L else contentLength,
                acceptsRange = if (detectedHls) false else (acceptsRange && contentLength > 0L),
                etag = etag,
                lastModified = lastModified,
                kind = if (detectedHls) DownloadKind.HLS_STREAM else DownloadKind.HTTP_DIRECT,
                headers = effectiveHeaders,
                secureUri = req.secureUri,
                folderCategory = StorageRouter.routeFolder(finalUrl, resolvedName, referer),
                isDownloadable = !isHtmlPage,
                probeError = probeError
            )
        }

    companion object {
        fun isHlsUrl(url: String): Boolean {
            val clean = url.substringBefore('#').substringBefore('?').lowercase(Locale.US)
            return clean.endsWith(".m3u8") || clean.endsWith(".m3u") || url.contains(".m3u8", true)
        }

        fun isHlsMime(mime: String?): Boolean {
            val m = mime?.substringBefore(';')?.trim()?.lowercase(Locale.US) ?: return false
            return m in setOf(
                "application/x-mpegurl",
                "application/vnd.apple.mpegurl",
                "audio/mpegurl",
                "audio/x-mpegurl"
            )
        }
    }
}
