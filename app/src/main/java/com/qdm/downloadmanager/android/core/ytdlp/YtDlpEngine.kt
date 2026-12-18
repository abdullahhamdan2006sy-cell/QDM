package com.qdm.downloadmanager.android.core.ytdlp

import android.content.Context
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.model.YtDlpFormatOption
import com.qdm.downloadmanager.android.data.model.YtDlpMediaInfo
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.Locale

class YtDlpEngine(
    private val context: Context,
    private val logger: DiagnosticLogger
) {
    private val initMutex = Mutex()
    @Volatile
    var isInitialized: Boolean = false
        private set

    @Volatile
    var ffmpegInitialized: Boolean = false
        private set

    suspend fun ensureInitialized(requireFfmpeg: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        initMutex.withLock {
            runCatching {
                if (!isInitialized) {
                    YoutubeDL.getInstance().init(context.applicationContext)
                    isInitialized = true
                    logger.info("YtDlpEngine", "youtubedl-android initialized successfully")
                }
                if (requireFfmpeg && !ffmpegInitialized) {
                    FFmpeg.getInstance().init(context.applicationContext)
                    ffmpegInitialized = true
                    logger.info("YtDlpEngine", "youtubedl-android FFmpeg wrapper initialized successfully")
                }
            }.onFailure { err ->
                logger.error("YtDlpEngine", "Runtime initialization failed", err.stackTraceToString().take(1500))
            }
        }
    }

    suspend fun analyzeUrl(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): Result<YtDlpMediaInfo> = withContext(Dispatchers.IO) {
        val initRes = ensureInitialized(requireFfmpeg = false)
        if (initRes.isFailure) {
            return@withContext Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("yt-dlp init failed"))
        }

        runCatching {
            withTimeout(30_000L) {
                val request = YoutubeDLRequest(url).apply {
                    addOption("--dump-json")
                    addOption("--no-playlist")
                    addOption("--no-warnings")
                    addOption("--socket-timeout", "15")
                    addOption("--retries", "2")
                    headers.forEach { (k, v) ->
                        addOption("--add-header", "$k: $v")
                    }
                }
                val response = YoutubeDL.getInstance().execute(request)
                val rawOut = response.out?.trim().orEmpty()
                if (rawOut.isBlank()) {
                    val errText = response.err?.take(1200).orEmpty()
                    throw IllegalStateException("yt-dlp returned empty JSON. stderr: $errText")
                }
                val jsonLine = rawOut.lineSequence().firstOrNull { it.trimStart().startsWith("{") } ?: rawOut
                parseMediaInfo(url, JSONObject(jsonLine))
            }
        }.onFailure { err ->
            logger.error("YtDlpEngine", "URL analysis failed for ${url.take(100)}", err.message ?: err.toString())
        }
    }

    suspend fun download(
        processId: String,
        url: String,
        outputTemplate: String,
        formatId: String?,
        headers: Map<String, String>,
        downloadSubtitles: Boolean,
        isAudioOnly: Boolean,
        onProgress: (percent: Float, etaSec: Long, line: String) -> Unit
    ): Result<File?> = withContext(Dispatchers.IO) {
        val initRes = ensureInitialized(requireFfmpeg = true)
        if (initRes.isFailure) {
            return@withContext Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("yt-dlp init failed"))
        }
        runCatching {
            val request = YoutubeDLRequest(url).apply {
                addOption("-o", outputTemplate)
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--newline")
                addOption("--socket-timeout", "15")
                addOption("--retries", "3")
                addOption("--merge-output-format", if (isAudioOnly) "mp3" else "mp4")
                if (!formatId.isNullOrBlank()) {
                    addOption("-f", formatId)
                }
                if (isAudioOnly) {
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                }
                if (downloadSubtitles) {
                    addOption("--write-subs")
                    addOption("--write-auto-subs")
                    addOption("--sub-langs", "ar,en")
                    addOption("--sub-format", "srt/vtt/best")
                }
                headers.forEach { (k, v) ->
                    addOption("--add-header", "$k: $v")
                }
            }
            val response = YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                onProgress(progress, etaInSeconds, line ?: "")
            }
            if (response.exitCode != 0) {
                throw IllegalStateException("yt-dlp exit ${response.exitCode}: ${response.err?.takeLast(1200)}")
            }
            null
        }
    }

    fun cancel(processId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
    }

    private fun parseMediaInfo(sourceUrl: String, json: JSONObject): YtDlpMediaInfo {
        val title = json.optString("title").ifBlank { "Video_${System.currentTimeMillis()}" }
        val uploader = json.optString("uploader").takeIf { it.isNotBlank() }
        val durationSec = json.optLong("duration", 0L)
        val thumbnail = json.optString("thumbnail").takeIf { it.isNotBlank() }
        val hasSubs = (json.optJSONObject("subtitles")?.length() ?: 0) > 0 ||
            (json.optJSONObject("automatic_captions")?.length() ?: 0) > 0

        val formatsJson = json.optJSONArray("formats")
        val options = mutableListOf<YtDlpFormatOption>()
        val bestAudioSize = run {
            var maxA = 0L
            if (formatsJson != null) {
                for (i in 0 until formatsJson.length()) {
                    val f = formatsJson.optJSONObject(i) ?: continue
                    val vcodec = f.optString("vcodec", "none")
                    val acodec = f.optString("acodec", "none")
                    if (vcodec == "none" && acodec != "none") {
                        val sz = f.optLong("filesize", f.optLong("filesize_approx", 0L))
                        if (sz > maxA) maxA = sz
                    }
                }
            }
            maxA
        }

        val seenVideoHeights = mutableSetOf<String>()
        if (formatsJson != null) {
            for (i in formatsJson.length() - 1 downTo 0) {
                val f = formatsJson.optJSONObject(i) ?: continue
                val id = f.optString("format_id").takeIf { it.isNotBlank() } ?: continue
                val ext = f.optString("ext", "mp4").lowercase(Locale.US)
                if (ext in setOf("mhtml", "jpg", "png")) continue
                val vcodec = f.optString("vcodec", "none")
                val acodec = f.optString("acodec", "none")
                val height = f.optInt("height", 0)
                val size = f.optLong("filesize", f.optLong("filesize_approx", 0L))

                if (vcodec != "none" && height >= 144) {
                    val hasAudio = acodec != "none"
                    val key = "${height}_${if (ext == "webm") "mkv" else "mp4"}"
                    if (seenVideoHeights.add(key)) {
                        val effectiveFormat = if (hasAudio) id else "$id+bestaudio/best"
                        val totalEst = if (hasAudio || size <= 0L) size else size + bestAudioSize
                        val fps = f.optInt("fps", 0).let { if (it > 30) " ${it}fps" else "" }
                        options += YtDlpFormatOption(
                            formatId = effectiveFormat,
                            label = "${height}p$fps (${if (ext == "webm") "MKV" else "MP4"})",
                            ext = if (ext == "webm") "mkv" else "mp4",
                            fileSizeBytes = totalEst,
                            height = height,
                            isAudioOnly = false,
                            hasAudio = hasAudio,
                            codecNote = vcodec.substringBefore('.')
                        )
                    }
                } else if (vcodec == "none" && acodec != "none") {
                    val abr = f.optInt("abr", 0)
                    options += YtDlpFormatOption(
                        formatId = id,
                        label = if (abr > 0) "Audio ${abr}kbps (${ext.uppercase(Locale.US)})" else "Audio (${ext.uppercase(Locale.US)})",
                        ext = "mp3",
                        fileSizeBytes = size,
                        height = 0,
                        isAudioOnly = true,
                        hasAudio = true,
                        codecNote = acodec.substringBefore('.')
                    )
                }
            }
        }

        if (options.none { !it.isAudioOnly }) {
            options.add(
                0,
                YtDlpFormatOption(
                    formatId = "bestvideo+bestaudio/best",
                    label = "Best Quality (MP4)",
                    ext = "mp4",
                    fileSizeBytes = -1L,
                    height = 1080,
                    isAudioOnly = false,
                    hasAudio = true
                )
            )
        }
        if (options.none { it.isAudioOnly }) {
            options.add(
                YtDlpFormatOption(
                    formatId = "bestaudio/best",
                    label = "Best Audio (MP3)",
                    ext = "mp3",
                    fileSizeBytes = -1L,
                    height = 0,
                    isAudioOnly = true,
                    hasAudio = true
                )
            )
        }

        val sorted = options.sortedWith(
            compareBy<YtDlpFormatOption> { it.isAudioOnly }
                .thenByDescending { it.height }
                .thenByDescending { it.fileSizeBytes }
        )

        return YtDlpMediaInfo(
            sourceUrl = sourceUrl,
            title = title,
            uploader = uploader,
            durationSec = durationSec,
            thumbnailUrl = thumbnail,
            formats = sorted.take(14),
            hasSubtitles = hasSubs,
            platformFolder = StorageRouter.routeFolder(sourceUrl, "$title.mp4")
        )
    }
}
