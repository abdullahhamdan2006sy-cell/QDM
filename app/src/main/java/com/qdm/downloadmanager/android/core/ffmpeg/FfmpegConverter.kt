package com.qdm.downloadmanager.android.core.ffmpeg

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.core.ytdlp.YtDlpEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

data class RemuxResult(
    val success: Boolean,
    val outputFile: File? = null,
    val exitCode: Int = -1,
    val stderrTail: String = ""
)

class FfmpegConverter(
    private val context: Context,
    private val ytDlpEngine: YtDlpEngine,
    private val logger: DiagnosticLogger
) {
    private data class TrackProbe(
        val hasVideo: Boolean,
        val hasAudio: Boolean,
        val isAacAudio: Boolean,
        val isHevcVideo: Boolean
    )

    /**
     * Bulletproof TS -> MP4/MKV/MOV/MP3 converter using youtubedl-android's initialized FFmpeg environment.
     * - Writes to .tmp.<ext>
     * - Conditional -bsf:a aac_adtstoasc (for AAC in MP4/MOV) & -tag:v hvc1 (for HEVC in MP4/MOV)
     * - -movflags +faststart for instant Samsung Player & LAN streaming seek
     * - Fallback re-encode audio (-c:v copy -c:a aac -b:a 192k)
     * - Strict ftyp magic bytes + MediaExtractor track verification
     * - NEVER silently renames .ts to .mp4, NEVER deletes a working .ts on failure
     */
    suspend fun convert(
        inputFile: File,
        targetContainer: String,
        targetOutputFile: File? = null
    ): RemuxResult = withContext(Dispatchers.IO) {
        if (!inputFile.exists() || inputFile.length() == 0L) {
            return@withContext RemuxResult(false, exitCode = -1, stderrTail = "Input file missing or empty: ${inputFile.absolutePath}")
        }

        val initRes = ytDlpEngine.ensureInitialized(requireFfmpeg = true)
        if (initRes.isFailure) {
            val msg = "FFmpeg runtime init failed: ${initRes.exceptionOrNull()?.message}"
            logger.error("FfmpegConverter", msg)
            return@withContext RemuxResult(false, exitCode = -1, stderrTail = msg)
        }

        val ffmpegBinary = locateFfmpegBinary()
        if (ffmpegBinary == null) {
            val msg = "FFmpeg binary not found in youtubedl-android runtime directories"
            logger.error("FfmpegConverter", msg)
            return@withContext RemuxResult(false, exitCode = -1, stderrTail = msg)
        }

        val ext = targetContainer.lowercase(Locale.US).trimStart('.')
        val desiredOut = targetOutputFile ?: File(
            inputFile.parentFile,
            "${inputFile.nameWithoutExtension}.$ext"
        )
        val tempOut = File(desiredOut.parentFile, "${desiredOut.nameWithoutExtension}.tmp.$ext")
        if (tempOut.exists()) tempOut.delete()

        val probe = probeTracks(inputFile)
        val isMp4Like = ext in setOf("mp4", "mov", "m4v")

        val primaryArgs = buildList {
            add(ffmpegBinary.absolutePath)
            add("-y")
            add("-hide_banner")
            add("-loglevel"); add("error")
            add("-fflags"); add("+genpts")
            add("-avoid_negative_ts"); add("make_zero")
            add("-i"); add(inputFile.absolutePath)

            if (ext == "mp3") {
                add("-vn")
                add("-c:a"); add("libmp3lame")
                add("-b:a"); add("192k")
            } else {
                add("-c"); add("copy")
                if (isMp4Like && probe.isAacAudio) {
                    add("-bsf:a"); add("aac_adtstoasc")
                }
                if (isMp4Like && probe.isHevcVideo) {
                    add("-tag:v"); add("hvc1")
                }
                if (isMp4Like) {
                    add("-movflags"); add("+faststart")
                }
            }
            add(tempOut.absolutePath)
        }

        var attempt = runProcess(ffmpegBinary, primaryArgs)
        var valid = attempt.first == 0 && validateOutput(tempOut, ext)

        // Fallback: if copy-remux failed for MP4/MOV/MKV, transcode audio to AAC 192k while copying video
        if (!valid && ext != "mp3") {
            if (tempOut.exists()) tempOut.delete()
            logger.warn("FfmpegConverter", "Primary copy-remux failed (exit ${attempt.first}), retrying with AAC audio fallback")
            val fallbackArgs = buildList {
                add(ffmpegBinary.absolutePath)
                add("-y")
                add("-hide_banner")
                add("-loglevel"); add("error")
                add("-fflags"); add("+genpts")
                add("-avoid_negative_ts"); add("make_zero")
                add("-i"); add(inputFile.absolutePath)
                add("-c:v"); add("copy")
                if (isMp4Like && probe.isHevcVideo) {
                    add("-tag:v"); add("hvc1")
                }
                add("-c:a"); add("aac")
                add("-b:a"); add("192k")
                if (isMp4Like) {
                    add("-movflags"); add("+faststart")
                }
                add(tempOut.absolutePath)
            }
            attempt = runProcess(ffmpegBinary, fallbackArgs)
            valid = attempt.first == 0 && validateOutput(tempOut, ext)
        }

        val tail = attempt.second.lineSequence().toList().takeLast(10).joinToString("\n").ifBlank {
            if (!valid && attempt.first == 0) "Output validation failed (missing ftyp or unreadable tracks)" else ""
        }

        return@withContext if (valid) {
            if (desiredOut.exists() && desiredOut.absolutePath != inputFile.absolutePath) {
                desiredOut.delete()
            }
            val renamed = if (desiredOut.absolutePath == inputFile.absolutePath) {
                val backup = File(desiredOut.parentFile, "${desiredOut.nameWithoutExtension}.bak.${desiredOut.extension}")
                inputFile.renameTo(backup)
                val ok = tempOut.renameTo(desiredOut)
                if (ok) backup.delete() else backup.renameTo(inputFile)
                ok
            } else {
                tempOut.renameTo(desiredOut)
            }
            if (renamed) {
                logger.info("FfmpegConverter", "Converted ${inputFile.name} -> ${desiredOut.name} successfully")
                RemuxResult(true, outputFile = desiredOut, exitCode = 0, stderrTail = tail)
            } else {
                tempOut.delete()
                RemuxResult(false, exitCode = -2, stderrTail = "Failed to finalize output file rename")
            }
        } else {
            if (tempOut.exists()) tempOut.delete()
            logger.error("FfmpegConverter", "Conversion failed for ${inputFile.name} (exit ${attempt.first})", tail)
            RemuxResult(false, exitCode = attempt.first, stderrTail = tail)
        }
    }

    private fun runProcess(binary: File, args: List<String>): Pair<Int, String> {
        return runCatching {
            val pb = ProcessBuilder(args)
            val env = pb.environment()
            val libDirs = buildList {
                binary.parentFile?.parentFile?.let { usr ->
                    val lib = File(usr, "lib")
                    if (lib.exists()) add(lib.absolutePath)
                }
                add(context.applicationInfo.nativeLibraryDir)
                val ytdlRoot = File(context.noBackupFilesDir, "youtubedl-android/packages")
                ytdlRoot.listFiles()?.forEach { pkg ->
                    val pkgLib = File(pkg, "usr/lib")
                    if (pkgLib.exists()) add(pkgLib.absolutePath)
                }
            }.distinct().joinToString(":")
            env["LD_LIBRARY_PATH"] = libDirs
            env["HOME"] = context.filesDir.absolutePath
            pb.redirectErrorStream(false)
            val process = pb.start()
            val stderr = process.errorStream.bufferedReader().readText()
            process.inputStream.bufferedReader().readText()
            val code = process.waitFor()
            code to stderr
        }.getOrElse { err ->
            -1 to (err.message ?: err.toString())
        }
    }

    private fun locateFfmpegBinary(): File? {
        val noBackup = context.noBackupFilesDir
        val candidates = listOf(
            File(noBackup, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.filesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
            ?: candidates.firstOrNull { it.exists() }?.also { it.setExecutable(true) }
    }

    private fun probeTracks(file: File): TrackProbe {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var hasVideo = false
            var hasAudio = false
            var isAac = false
            var isHevc = false
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME)?.lowercase(Locale.US).orEmpty()
                when {
                    mime.startsWith("video/") -> {
                        hasVideo = true
                        if (mime.contains("hevc") || mime.contains("h265")) isHevc = true
                    }
                    mime.startsWith("audio/") -> {
                        hasAudio = true
                        if (mime.contains("mp4a") || mime.contains("aac")) isAac = true
                    }
                }
            }
            TrackProbe(hasVideo, hasAudio, isAac, isHevc)
        } catch (_: Throwable) {
            // Default to assuming AAC/H264 for MPEG-TS streams when MediaExtractor needs remuxed header
            TrackProbe(hasVideo = true, hasAudio = true, isAacAudio = true, isHevcVideo = false)
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Validates ftyp magic bytes (for MP4/MOV) AND readable audio/video tracks via MediaExtractor.
     */
    fun validateOutput(file: File, ext: String): Boolean {
        if (!file.exists() || file.length() < 1024L) return false
        if (ext in setOf("mp4", "mov", "m4v")) {
            val hasFtyp = runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val header = ByteArray(16)
                    val read = raf.read(header)
                    if (read < 12) return@use false
                    header[4] == 'f'.code.toByte() &&
                        header[5] == 't'.code.toByte() &&
                        header[6] == 'y'.code.toByte() &&
                        header[7] == 'p'.code.toByte()
                }
            }.getOrDefault(false)
            if (!hasFtyp) return false
        }
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var playableTrack = false
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    playableTrack = true
                    break
                }
            }
            playableTrack
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }
}
