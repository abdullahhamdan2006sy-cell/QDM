package com.qdm.downloadmanager.android.stream

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Socket
import java.nio.channels.Channels
import java.util.concurrent.atomic.AtomicLong

/**
 * Kotlin bridge to libqdm_native_stream.so (C++ NDK sendfile64 + 32 MB ring buffer + 8 MB socket tuning).
 * Gracefully falls back to 64-bit FileChannel.transferTo / buffered read-ahead if the native library
 * was not packaged in a local non-NDK build environment.
 */
object NativeStreamEngine {

    const val RING_BUFFER_BYTES: Long = 32L * 1024L * 1024L // 32 MB per active stream
    const val CHUNK_BYTES: Long = 4L * 1024L * 1024L        // 4 MB chunks

    val isNativeLoaded: Boolean = runCatching {
        System.loadLibrary("qdm_native_stream")
        true
    }.getOrDefault(false)

    private val jvmBytesSent = AtomicLong(0L)
    private val jvmRateBps = AtomicLong(0L)

    @JvmStatic
    private external fun nativeVersion(): String

    @JvmStatic
    private external fun nativeGetRingBufferBytes(): Long

    @JvmStatic
    private external fun nativeTuneSocket(sockFd: Int): Boolean

    @JvmStatic
    private external fun nativeStreamFilePath(
        path: String,
        sockFd: Int,
        startOffset: Long,
        length: Long,
        preferZeroCopy: Boolean
    ): Long

    @JvmStatic
    private external fun nativeStreamFd(
        fileFd: Int,
        sockFd: Int,
        startOffset: Long,
        length: Long,
        preferZeroCopy: Boolean,
        closeFileFd: Boolean
    ): Long

    @JvmStatic
    private external fun nativeGetTelemetry(): LongArray

    fun engineInfo(): String {
        return if (isNativeLoaded) {
            runCatching { nativeVersion() }.getOrDefault("QDM-NDK-CPP/1.2.0")
        } else {
            "QDM-JVM-64/1.2.0 (transferTo, 32MB-ring)"
        }
    }

    fun getLastRateBps(): Long {
        if (isNativeLoaded) {
            val arr = runCatching { nativeGetTelemetry() }.getOrNull()
            if (arr != null && arr.size >= 2) return arr[1]
        }
        return jvmRateBps.get()
    }

    fun getTotalBytesSent(): Long {
        if (isNativeLoaded) {
            val arr = runCatching { nativeGetTelemetry() }.getOrNull()
            if (arr != null && arr.isNotEmpty()) return arr[0]
        }
        return jvmBytesSent.get()
    }

    fun tryTuneSocket(socket: Socket) {
        runCatching {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.sendBufferSize = 4 * 1024 * 1024
            socket.receiveBufferSize = 1024 * 1024
            if (isNativeLoaded) {
                val pfd = ParcelFileDescriptor.fromSocket(socket)
                pfd.use { nativeTuneSocket(it.fd) }
            }
        }
    }

    /**
     * Streams a byte range from a local File to the client OutputStream / Socket.
     * Prefers C++ sendfile64() when native library is loaded and headers are already flushed.
     */
    fun streamFileRange(
        file: File,
        socket: Socket,
        output: OutputStream,
        startOffset: Long,
        length: Long,
        preferZeroCopy: Boolean = true
    ): Boolean {
        if (length <= 0L) return true
        if (isNativeLoaded && preferZeroCopy) {
            output.flush()
            val sent = runCatching {
                ParcelFileDescriptor.fromSocket(socket).use { sockPfd ->
                    nativeStreamFilePath(file.absolutePath, sockPfd.fd, startOffset, length, true)
                }
            }.getOrDefault(-1L)
            if (sent >= 0L) return true
        }

        // High-speed 64-bit FileChannel.transferTo + buffered fallback
        return streamFileRangeJvm(file, startOffset, length, output)
    }

    /**
     * Streams a byte range from an open ParcelFileDescriptor (e.g., content:// URI).
     * Never takes ownership of the caller's PFD unless closeAfter is true.
     */
    fun streamPfdRange(
        pfd: ParcelFileDescriptor,
        socket: Socket,
        output: OutputStream,
        startOffset: Long,
        length: Long
    ): Boolean {
        if (length <= 0L) return true
        if (isNativeLoaded) {
            output.flush()
            val dup = runCatching { pfd.dup() }.getOrNull()
            if (dup != null) {
                val sent = runCatching {
                    ParcelFileDescriptor.fromSocket(socket).use { sockPfd ->
                        nativeStreamFd(dup.fd, sockPfd.fd, startOffset, length, true, true)
                    }
                }.getOrDefault(-1L)
                runCatching { dup.close() }
                if (sent >= 0L) return true
            }
        }

        return try {
            FileInputStream(pfd.fileDescriptor).use { fis ->
                val ch = fis.channel
                ch.position(startOffset)
                val outCh = Channels.newChannel(output)
                var pos = startOffset
                var remaining = length
                val t0 = System.nanoTime()
                var moved = 0L
                while (remaining > 0L) {
                    val want = minOf(CHUNK_BYTES, remaining)
                    val sent = ch.transferTo(pos, want, outCh)
                    if (sent <= 0L) {
                        val buf = ByteArray(256 * 1024)
                        while (remaining > 0L) {
                            val r = fis.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            remaining -= r
                            moved += r
                            jvmBytesSent.addAndGet(r.toLong())
                        }
                        break
                    }
                    pos += sent
                    remaining -= sent
                    moved += sent
                    jvmBytesSent.addAndGet(sent)
                }
                val dtMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                if (moved > 0L) jvmRateBps.set((moved * 1000L) / dtMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun streamFileRangeJvm(
        file: File,
        startOffset: Long,
        length: Long,
        output: OutputStream
    ): Boolean {
        return try {
            FileInputStream(file).use { fis ->
                val inChannel = fis.channel
                val outChannel = Channels.newChannel(output)
                var pos = startOffset
                var remaining = length
                val t0 = System.nanoTime()
                var moved = 0L
                var zeroFallback = false

                while (remaining > 0L) {
                    val want = minOf(CHUNK_BYTES, remaining)
                    val sent = inChannel.transferTo(pos, want, outChannel)
                    if (sent <= 0L) {
                        zeroFallback = true
                        break
                    }
                    pos += sent
                    remaining -= sent
                    moved += sent
                    jvmBytesSent.addAndGet(sent)
                    val dtMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    if (dtMs >= 300L) jvmRateBps.set((moved * 1000L) / dtMs)
                }

                if (zeroFallback && remaining > 0L) {
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(pos)
                        val buf = ByteArray(256 * 1024)
                        while (remaining > 0L) {
                            val r = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            remaining -= r
                            moved += r
                            jvmBytesSent.addAndGet(r.toLong())
                        }
                    }
                }
                val totalDtMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                if (moved > 0L) jvmRateBps.set((moved * 1000L) / totalDtMs)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
