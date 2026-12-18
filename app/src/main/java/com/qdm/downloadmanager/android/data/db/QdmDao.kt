package com.qdm.downloadmanager.android.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface QdmDao {
    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE id = :id")
    fun observeTask(id: Long): Flow<DownloadTaskEntity?>

    @Query("SELECT * FROM download_tasks WHERE id = :id")
    suspend fun getTask(id: Long): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status IN ('DOWNLOADING', 'QUEUED', 'PROBING', 'REMUXING')")
    suspend fun getActiveTasks(): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE status != 'COMPLETED' AND (waitingForRefresh = 1 OR LOWER(sanitizedFileName) = LOWER(:sanitized) OR LOWER(title) = LOWER(:title)) ORDER BY waitingForRefresh DESC, updatedAt DESC")
    suspend fun findRefreshCandidates(sanitized: String, title: String): List<DownloadTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: DownloadTaskEntity): Long

    @Update
    suspend fun updateTask(task: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteTaskById(id: Long)

    @Query("UPDATE download_tasks SET status = :status, threads = :activeThreads, updatedAt = :now WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, activeThreads: Int = 0, now: Long = System.currentTimeMillis())

    @Query("""
        UPDATE download_tasks
        SET downloadedBytes = :downloaded,
            totalBytes = :total,
            speedBytesPerSec = :speed,
            etaSeconds = :eta,
            completedSegments = :completedSegs,
            totalSegments = :totalSegs,
            threads = :activeThreads,
            isEstimatedTotal = :isEstimated,
            updatedAt = :now
        WHERE id = :id
    """)
    suspend fun updateProgress(
        id: Long,
        downloaded: Long,
        total: Long,
        speed: Long,
        eta: Long,
        completedSegs: Int,
        totalSegs: Int,
        isEstimated: Boolean,
        activeThreads: Int = 0,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET lastPlaybackPositionMs = :posMs, updatedAt = :now WHERE id = :id")
    suspend fun updatePlaybackPosition(id: Long, posMs: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE download_tasks SET lastPlaybackPositionMs = :posMs, playbackSpeed = :speed, subtitleOffsetMs = :subOffsetMs, subtitleSizeSp = :subSizeSp, updatedAt = :now WHERE id = :id")
    suspend fun updatePlaybackContext(
        id: Long,
        posMs: Long,
        speed: Float,
        subOffsetMs: Long,
        subSizeSp: Int,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET currentPlaybackSegment = :segmentIndex WHERE id = :id")
    suspend fun updatePlaybackSegment(id: Long, segmentIndex: Int)

    @Query("UPDATE download_tasks SET waitingForRefresh = :waiting, status = :status, threads = 0, speedBytesPerSec = 0, etaSeconds = -1, updatedAt = :now WHERE id = :id")
    suspend fun setWaitingForRefresh(id: Long, waiting: Boolean, status: String, now: Long = System.currentTimeMillis())

    @Query("""
        UPDATE download_tasks
        SET url = :newUrl,
            headersJson = :headersJson,
            waitingForRefresh = 0,
            lastError = NULL,
            retries = 0,
            threads = 0,
            speedBytesPerSec = 0,
            etaSeconds = -1,
            status = :status,
            updatedAt = :now
        WHERE id = :id
    """)
    suspend fun refreshTaskLink(
        id: Long,
        newUrl: String,
        headersJson: String,
        status: String,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET lastError = :error, ffmpegStderr = :stderr, status = :status, retries = :retries, threads = 0, speedBytesPerSec = 0, etaSeconds = -1, updatedAt = :now WHERE id = :id")
    suspend fun recordTaskError(
        id: Long,
        error: String?,
        stderr: String?,
        status: String,
        retries: Int,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET filePath = :filePath, targetContainer = :container, status = :status, threads = 0, speedBytesPerSec = 0, etaSeconds = 0, updatedAt = :now WHERE id = :id")
    suspend fun updateOutputFile(
        id: Long,
        filePath: String,
        container: String,
        status: String,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET mediaStoreUri = :uri, filePath = :filePath, updatedAt = :now WHERE id = :id")
    suspend fun updateStorageTarget(
        id: Long,
        uri: String?,
        filePath: String,
        now: Long = System.currentTimeMillis()
    )

    // Chunks
    @Query("SELECT * FROM download_chunks WHERE taskId = :taskId ORDER BY chunkIndex ASC")
    suspend fun getChunks(taskId: Long): List<DownloadChunkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<DownloadChunkEntity>)

    @Query("UPDATE download_chunks SET downloadedBytes = :downloaded, completed = :completed WHERE id = :chunkId")
    suspend fun updateChunkProgress(chunkId: Long, downloaded: Long, completed: Boolean)

    @Query("DELETE FROM download_chunks WHERE taskId = :taskId")
    suspend fun deleteChunksForTask(taskId: Long)

    // HLS Segments
    @Query("SELECT * FROM hls_segments WHERE taskId = :taskId ORDER BY segmentIndex ASC")
    suspend fun getSegments(taskId: Long): List<HlsSegmentEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSegments(segments: List<HlsSegmentEntity>)

    @Query("UPDATE hls_segments SET uri = :uri, keyUri = :keyUri WHERE taskId = :taskId AND segmentIndex = :index")
    suspend fun updateSegmentUri(taskId: Long, index: Int, uri: String, keyUri: String?)

    @Query("UPDATE hls_segments SET downloaded = :downloaded, byteLength = :bytes, localPath = :localPath WHERE taskId = :taskId AND segmentIndex = :index")
    suspend fun markSegmentDownloaded(taskId: Long, index: Int, downloaded: Boolean, bytes: Long, localPath: String)

    @Query("UPDATE hls_segments SET appended = 1 WHERE taskId = :taskId AND segmentIndex = :index")
    suspend fun markSegmentAppended(taskId: Long, index: Int)

    @Query("SELECT COUNT(*) FROM hls_segments WHERE taskId = :taskId AND downloaded = 1")
    suspend fun countDownloadedSegments(taskId: Long): Int

    @Query("DELETE FROM hls_segments WHERE taskId = :taskId")
    suspend fun deleteSegmentsForTask(taskId: Long)

    // Diagnostic Logs
    @Query("SELECT * FROM diagnostic_logs ORDER BY timestamp DESC LIMIT 500")
    fun observeLogs(): Flow<List<DiagnosticLogEntity>>

    @Query("SELECT * FROM diagnostic_logs ORDER BY timestamp DESC LIMIT 500")
    suspend fun getAllLogs(): List<DiagnosticLogEntity>

    @Insert
    suspend fun insertLog(entry: DiagnosticLogEntity)

    @Query("DELETE FROM diagnostic_logs")
    suspend fun clearLogs()
}
