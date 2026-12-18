package com.qdm.downloadmanager.android.data.model

enum class DownloadStatus {
    QUEUED,
    PROBING,
    DOWNLOADING,
    PAUSED,
    REMUXING,
    COMPLETED,
    FAILED,
    WAITING_REFRESH;

    val isActive: Boolean
        get() = this == QUEUED || this == PROBING || this == DOWNLOADING || this == REMUXING

    val isIncomplete: Boolean
        get() = this != COMPLETED
}

enum class DownloadKind {
    HTTP_DIRECT,
    HLS_STREAM,
    YTDLP_MEDIA
}

enum class OutputContainer(val ext: String) {
    MP4("mp4"),
    MKV("mkv"),
    MOV("mov"),
    MP3("mp3"),
    TS("ts")
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    ARABIC("ar")
}

data class LiveProgress(
    val taskId: Long,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val completedSegments: Int = 0,
    val totalSegments: Int = 0,
    val status: DownloadStatus = DownloadStatus.DOWNLOADING,
    val isEstimatedTotal: Boolean = false
)

data class ProbedMedia(
    val url: String,
    val suggestedFileName: String,
    val mimeType: String?,
    val contentLength: Long,
    val acceptsRange: Boolean,
    val etag: String?,
    val lastModified: String?,
    val kind: DownloadKind,
    val headers: Map<String, String>,
    val secureUri: Boolean = false,
    val folderCategory: String = "Videos",
    val isDownloadable: Boolean = true
)

data class YtDlpFormatOption(
    val formatId: String,
    val label: String,
    val ext: String,
    val fileSizeBytes: Long,
    val height: Int,
    val isAudioOnly: Boolean,
    val hasAudio: Boolean,
    val codecNote: String = ""
)

data class YtDlpMediaInfo(
    val sourceUrl: String,
    val title: String,
    val uploader: String?,
    val durationSec: Long,
    val thumbnailUrl: String?,
    val formats: List<YtDlpFormatOption>,
    val hasSubtitles: Boolean,
    val platformFolder: String
)

data class IncomingCaptureRequest(
    val url: String,
    val rawTitle: String?,
    val mimeType: String?,
    val headers: Map<String, String> = emptyMap(),
    val secureUri: Boolean = false,
    val fromShare: Boolean = false,
    val prefillFileName: String? = null,
    val prefillFolder: String? = null
)

data class RefreshCandidate(
    val taskId: Long,
    val title: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val completedSegments: Int,
    val totalSegments: Int,
    val waitingForRefresh: Boolean
)

data class SniffedMediaItem(
    val url: String,
    val title: String,
    val mimeType: String,
    val referer: String,
    val detectedAt: Long = System.currentTimeMillis()
)
