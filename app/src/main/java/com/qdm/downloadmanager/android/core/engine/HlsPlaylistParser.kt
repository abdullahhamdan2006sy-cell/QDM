package com.qdm.downloadmanager.android.core.engine

import com.qdm.downloadmanager.android.core.net.HttpClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URI
import java.util.Locale

data class ParsedHlsSegment(
    val index: Int,
    val uri: String,
    val durationMs: Long,
    val keyUri: String?,
    val keyIvHex: String?
)

data class ParsedHlsPlaylist(
    val mediaPlaylistUrl: String,
    val segments: List<ParsedHlsSegment>,
    val totalDurationMs: Long,
    val estimatedTotalBytes: Long
)

object HlsPlaylistParser {

    suspend fun fetchAndParse(
        playlistUrl: String,
        headers: Map<String, String>,
        sampleCount: Int = 6
    ): ParsedHlsPlaylist = withContext(Dispatchers.IO) {
        val text = fetchText(playlistUrl, headers)
        val trimmedLines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

        // Master playlist -> pick highest bandwidth variant
        if (trimmedLines.any { it.startsWith("#EXT-X-STREAM-INF", true) }) {
            val bestVariant = pickBestVariantUrl(playlistUrl, trimmedLines)
                ?: throw IllegalStateException("HLS master playlist contains no valid stream variants")
            return@withContext fetchAndParse(bestVariant, headers, sampleCount)
        }

        val segments = mutableListOf<ParsedHlsSegment>()
        var currentDurationMs = 0L
        var currentKeyUri: String? = null
        var currentKeyIv: String? = null
        var segIdx = 0
        var totalDurationMs = 0L

        for (line in trimmedLines) {
            when {
                line.startsWith("#EXT-X-KEY:", true) -> {
                    val method = Regex("""METHOD=([^,]+)""").find(line)?.groupValues?.get(1)?.uppercase(Locale.US)
                    if (method == "NONE") {
                        currentKeyUri = null
                        currentKeyIv = null
                    } else if (method == "AES-128") {
                        val rawUri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                        currentKeyUri = rawUri?.let { resolveUri(playlistUrl, it) }
                        currentKeyIv = Regex("""IV=0[xX]([0-9A-Fa-f]+)""").find(line)?.groupValues?.get(1)
                    }
                }
                line.startsWith("#EXTINF:", true) -> {
                    val secStr = line.substringAfter(':').substringBefore(',').trim()
                    val secs = secStr.toDoubleOrNull() ?: 0.0
                    currentDurationMs = (secs * 1000.0).toLong().coerceAtLeast(0L)
                }
                line.startsWith("#") -> Unit
                else -> {
                    val resolved = resolveUri(playlistUrl, line)
                    segments += ParsedHlsSegment(
                        index = segIdx++,
                        uri = resolved,
                        durationMs = currentDurationMs,
                        keyUri = currentKeyUri,
                        keyIvHex = currentKeyIv
                    )
                    totalDurationMs += currentDurationMs
                    currentDurationMs = 0L
                }
            }
        }

        if (segments.isEmpty()) {
            throw IllegalStateException("HLS playlist contains no media segments")
        }

        // Sample HEAD Content-Length across 5-8 evenly spaced segments for stable ~total estimate
        val sampledSizes = sampleSegmentSizes(segments, headers, sampleCount.coerceIn(5, 8))
        val estimatedTotal = if (sampledSizes.isNotEmpty()) {
            val avg = sampledSizes.average()
            (avg * segments.size).toLong()
        } else {
            -1L
        }

        ParsedHlsPlaylist(
            mediaPlaylistUrl = playlistUrl,
            segments = segments,
            totalDurationMs = totalDurationMs,
            estimatedTotalBytes = estimatedTotal
        )
    }

    private fun sampleSegmentSizes(
        segments: List<ParsedHlsSegment>,
        headers: Map<String, String>,
        targetSamples: Int
    ): List<Long> {
        val count = minOf(targetSamples, segments.size)
        val step = if (count <= 1) 1 else maxOf(1, (segments.size - 1) / (count - 1))
        val indices = (0 until segments.size step step).take(count)
        val sizes = mutableListOf<Long>()
        for (idx in indices) {
            runCatching {
                HttpClientProvider.executeWithHeaderForwarding(
                    client = HttpClientProvider.probeClient,
                    url = segments[idx].uri,
                    method = "HEAD",
                    headers = headers
                ).use { resp ->
                    val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    if (resp.isSuccessful && len > 0L) sizes += len
                }
            }
        }
        return sizes
    }

    private fun pickBestVariantUrl(baseUrl: String, lines: List<String>): String? {
        var bestBandwidth = -1L
        var bestUrl: String? = null
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF", true)) {
                val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val nextUrl = lines.subList(i + 1, lines.size).firstOrNull { !it.startsWith("#") }
                if (nextUrl != null && bw >= bestBandwidth) {
                    bestBandwidth = bw
                    bestUrl = resolveUri(baseUrl, nextUrl)
                }
            }
            i++
        }
        return bestUrl
    }

    private fun fetchText(url: String, headers: Map<String, String>): String {
        HttpClientProvider.executeWithHeaderForwarding(
            client = HttpClientProvider.sharedClient,
            url = url,
            method = "GET",
            headers = headers
        ).use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException(DownloadTelemetry.explainHttpCode(resp.code))
            return resp.body?.string() ?: throw IllegalStateException("Empty HLS playlist body")
        }
    }

    fun resolveUri(baseUrl: String, ref: String): String {
        if (ref.startsWith("http://", true) || ref.startsWith("https://", true)) return ref
        return runCatching { URI(baseUrl).resolve(ref).toString() }.getOrDefault(ref)
    }
}
