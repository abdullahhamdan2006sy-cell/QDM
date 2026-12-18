package com.qdm.downloadmanager.android.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.qdm.downloadmanager.android.data.model.DownloadKind
import com.qdm.downloadmanager.android.data.model.DownloadStatus

@Entity(
    tableName = "download_tasks",
    indices = [
        Index(value = ["sanitizedFileName"]),
        Index(value = ["status"]),
        Index(value = ["waitingForRefresh"])
    ]
)
data class DownloadTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val sanitizedFileName: String,
    val url: String,
    val headersJson: String = "{}",
    val secureUri: Boolean = false,
    val kind: String = DownloadKind.HTTP_DIRECT.name,
    val status: String = DownloadStatus.QUEUED.name,
    val folderRelativePath: String = "Downloads/QDM/Videos",
    val filePath: String = "",
    val tempFilePath: String = "",
    val mediaStoreUri: String? = null,
    val targetContainer: String = "mp4",
    val mimeType: String? = null,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val isEstimatedTotal: Boolean = false,
    val durationMs: Long = 0L,
    val totalSegments: Int = 0,
    val completedSegments: Int = 0,
    val currentPlaybackSegment: Int = -1,
    val lastPlaybackPositionMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val subtitleOffsetMs: Long = 0L,
    val subtitleSizeSp: Int = 18,
    val acceptsRange: Boolean = false,
    val etag: String? = null,
    val lastModified: String? = null,
    // Strictly REAL active threads (0 until bytes actually flow!)
    val threads: Int = 0,
    val retries: Int = 0,
    val waitingForRefresh: Boolean = false,
    val ytdlpFormatId: String? = null,
    val downloadSubtitles: Boolean = false,
    val lastError: String? = null,
    val ffmpegStderr: String? = null,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val statusEnum: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.PAUSED)

    val kindEnum: DownloadKind
        get() = runCatching { DownloadKind.valueOf(kind) }.getOrDefault(DownloadKind.HTTP_DIRECT)
}

@Entity(
    tableName = "download_chunks",
    indices = [Index(value = ["taskId"])]
)
data class DownloadChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val chunkIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0L,
    val completed: Boolean = false
)

@Entity(
    tableName = "hls_segments",
    indices = [Index(value = ["taskId", "segmentIndex"], unique = true)]
)
data class HlsSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val segmentIndex: Int,
    val uri: String,
    val durationMs: Long = 0L,
    val keyUri: String? = null,
    val keyIvHex: String? = null,
    val byteLength: Long = 0L,
    val downloaded: Boolean = false,
    val appended: Boolean = false,
    val localPath: String = ""
)

@Entity(tableName = "diagnostic_logs")
data class DiagnosticLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val level: String = "INFO",
    val tag: String,
    val message: String,
    val detail: String? = null
)
