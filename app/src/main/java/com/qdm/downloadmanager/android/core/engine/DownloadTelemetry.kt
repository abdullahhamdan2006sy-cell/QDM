package com.qdm.downloadmanager.android.core.engine

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Pure, unit-testable telemetry & 64-bit HTTP Range helpers guaranteeing ZERO fake metrics.
 */
object DownloadTelemetry {

    const val STALL_TIMEOUT_MS = 60_000L

    fun computeRealSpeed(bytesDelta: Long, elapsedMs: Long): Long {
        if (bytesDelta <= 0L || elapsedMs <= 0L) return 0L
        return (bytesDelta * 1000L) / elapsedMs
    }

    fun computeRealEta(downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long): Long {
        if (downloadedBytes <= 0L || totalBytes <= downloadedBytes || speedBytesPerSec <= 0L) return -1L
        return (totalBytes - downloadedBytes) / speedBytesPerSec
    }

    fun shouldTripStallTimeout(downloadedBytes: Long, elapsedSinceStartMs: Long, limitMs: Long = STALL_TIMEOUT_MS): Boolean {
        return downloadedBytes <= 0L && elapsedSinceStartMs >= limitMs
    }

    fun shouldTripChunkStallTimeout(
        nowElapsedMs: Long,
        lastDataTimestampMs: Long,
        limitMs: Long = STALL_TIMEOUT_MS
    ): Boolean {
        return (nowElapsedMs - lastDataTimestampMs) >= limitMs
    }

    /**
     * Strict 64-bit HTTP Range parser supporting >2 GB, >4 GB, and 10+ GB files without overflow.
     * Returns null when unsatisfiable (416).
     */
    fun parseByteRange64(rangeHeader: String?, fileLength: Long): LongRange? {
        if (fileLength <= 0L) return null
        if (rangeHeader.isNullOrBlank() || !rangeHeader.startsWith("bytes=", true)) {
            return 0L..(fileLength - 1L)
        }
        val spec = rangeHeader.substring(6).substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()
        val start: Long
        val end: Long
        if (startStr.isEmpty() && endStr.isNotEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            start = (fileLength - suffix).coerceAtLeast(0L)
            end = fileLength - 1L
        } else {
            start = startStr.toLongOrNull() ?: return null
            end = if (endStr.isEmpty()) fileLength - 1L
            else (endStr.toLongOrNull() ?: return null).coerceAtMost(fileLength - 1L)
        }
        if (start < 0L || start >= fileLength || start > end) return null
        return start..end
    }

    fun explainHttpCode(code: Int): String = when (code) {
        400 -> "HTTP 400 Bad Request — Invalid URL or headers"
        401 -> "HTTP 401 Unauthorized — Login or token required"
        403 -> "HTTP 403 Forbidden — Missing/Expired Token or blocked Referer/User-Agent"
        404 -> "HTTP 404 Not Found — File removed or link expired"
        410 -> "HTTP 410 Gone — Download link expired"
        416 -> "HTTP 416 Range Not Satisfiable — Server rejected byte range"
        429 -> "HTTP 429 Too Many Requests — Rate limited by server"
        in 500..599 -> "HTTP $code Server Error — Remote server issue"
        else -> "HTTP $code — Unexpected response"
    }

    fun explainThrowable(err: Throwable): String = when (err) {
        is SocketTimeoutException -> "Connection Timed Out — Server did not send data in time"
        is UnknownHostException -> "DNS Error — Cannot resolve host (${err.message ?: ""})"
        is SSLException -> "SSL/TLS Error — ${err.message ?: "Certificate handshake failed"}"
        is SecurityException -> "Storage Permission Denied — Allow Downloads/QDM access"
        else -> err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
    }
}
