package com.qdm.downloadmanager.android.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.qdm.downloadmanager.android.data.db.QdmDao
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.RandomAccessFile

/**
 * Custom Media3 DataSource for playing actively growing progressive .ts / direct download files.
 * Polls Room DB + file length and waits instead of returning premature EOF while downloading.
 */
@UnstableApi
class GrowingDownloadDataSource(
    private val file: File,
    private val taskId: Long,
    private val dao: QdmDao
) : BaseDataSource(/* isNetwork = */ false) {

    private var raf: RandomAccessFile? = null
    private var uri: Uri? = null
    private var position: Long = 0L
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var opened: Boolean = false
    @Volatile
    private var closed: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        closed = false
        val deadline = System.currentTimeMillis() + 8_000L
        while (!file.exists() && System.currentTimeMillis() < deadline && !closed) {
            Thread.sleep(100L)
        }
        if (!file.exists()) {
            throw IllegalStateException("File does not exist yet: ${file.absolutePath}")
        }
        raf = RandomAccessFile(file, "r")
        position = dataSpec.position
        raf?.seek(position)

        val isComplete = isTaskComplete()
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else if (isComplete) {
            (file.length() - position).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val stream = raf ?: return C.RESULT_END_OF_INPUT

        val maxToRead = if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesRemaining).toInt()
        } else {
            length
        }

        val waitStart = System.currentTimeMillis()
        while (!closed) {
            val available = (file.length() - position).coerceAtLeast(0L)
            if (available > 0L) {
                stream.seek(position)
                val read = stream.read(buffer, offset, minOf(maxToRead.toLong(), available).toInt())
                if (read > 0) {
                    position += read
                    if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                        bytesRemaining -= read
                    }
                    bytesTransferred(read)
                    return read
                }
            }
            if (isTaskComplete() || System.currentTimeMillis() - waitStart > 15_000L) {
                return C.RESULT_END_OF_INPUT
            }
            try {
                Thread.sleep(120L)
            } catch (_: InterruptedException) {
                return C.RESULT_END_OF_INPUT
            }
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun isTaskComplete(): Boolean {
        if (taskId <= 0L) return true
        return runCatching {
            val task = runBlocking { dao.getTask(taskId) }
            task == null || task.statusEnum == DownloadStatus.COMPLETED || task.statusEnum == DownloadStatus.FAILED || task.statusEnum == DownloadStatus.PAUSED
        }.getOrDefault(true)
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closed = true
        uri = null
        runCatching { raf?.close() }
        raf = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
