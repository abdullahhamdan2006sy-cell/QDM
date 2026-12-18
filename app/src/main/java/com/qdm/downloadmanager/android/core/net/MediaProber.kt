package com.qdm.downloadmanager.android.core.net

import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.model.DownloadKind
import com.qdm.downloadmanager.android.data.model.IncomingCaptureRequest
import com.qdm.downloadmanager.android.data.model.ProbedMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

object HttpClientProvider {
    val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val probeClient: OkHttpClient by lazy {
        sharedClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }
}

class MediaProber(
    private val defaultUserAgent: () -> String
) {
    /**
     * Fast 5s HEAD probe (fallback GET Range: bytes=0-0 on 405/403/501) to detect media/files.
     */
    suspend fun probe(req: IncomingCaptureRequest, preferredHlsExt: String = "mp4"): ProbedMedia =
        withContext(Dispatchers.IO) {
            val effectiveHeaders = buildMap {
                putAll(req.headers)
                if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    put("User-Agent", defaultUserAgent())
                }
            }

            val looksLikeHls = isHlsUrl(req.url) || isHlsMime(req.mimeType)
            if (looksLikeHls) {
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

            runCatching {
                val headReq = Request.Builder().url(req.url).head().apply {
                    effectiveHeaders.forEach { (k, v) -> header(k, v) }
                }.build()
                HttpClientProvider.probeClient.newCall(headReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        finalUrl = resp.request.url.toString()
                        contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                        acceptsRange = resp.header("Accept-Ranges")?.equals("bytes", true) == true
                        mimeType = resp.header("Content-Type") ?: mimeType
                        contentDisposition = resp.header("Content-Disposition")
                        etag = resp.header("ETag")
                        lastModified = resp.header("Last-Modified")
                    } else if (resp.code in setOf(405, 403, 501, 400)) {
                        throw IllegalStateException("Fallback to Range GET (${resp.code})")
                    }
                }
            }.onFailure {
                runCatching {
                    val rangeReq = Request.Builder().url(req.url).get()
                        .header("Range", "bytes=0-0")
                        .apply { effectiveHeaders.forEach { (k, v) -> header(k, v) } }
                        .build()
                    HttpClientProvider.probeClient.newCall(rangeReq).execute().use { resp ->
                        finalUrl = resp.request.url.toString()
                        if (resp.code == 206) {
                            acceptsRange = true
                            val cr = resp.header("Content-Range")
                            contentLength = cr?.substringAfter('/')?.toLongOrNull() ?: contentLength
                        } else if (resp.isSuccessful) {
                            contentLength = resp.header("Content-Length")?.toLongOrNull() ?: contentLength
                            acceptsRange = resp.header("Accept-Ranges")?.equals("bytes", true) == true
                        }
                        mimeType = resp.header("Content-Type") ?: mimeType
                        contentDisposition = resp.header("Content-Disposition")
                        etag = resp.header("ETag")
                        lastModified = resp.header("Last-Modified")
                    }
                }
            }

            val detectedHls = isHlsUrl(finalUrl) || isHlsMime(mimeType)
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
                contentLength = contentLength,
                acceptsRange = acceptsRange,
                etag = etag,
                lastModified = lastModified,
                kind = if (detectedHls) DownloadKind.HLS_STREAM else DownloadKind.HTTP_DIRECT,
                headers = effectiveHeaders,
                secureUri = req.secureUri,
                folderCategory = StorageRouter.routeFolder(finalUrl, resolvedName, referer),
                isDownloadable = !isHtmlPage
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
