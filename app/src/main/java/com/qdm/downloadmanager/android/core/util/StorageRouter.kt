package com.qdm.downloadmanager.android.core.util

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.net.URLDecoder
import java.util.Locale

object StorageRouter {

    val ALL_FOLDERS = listOf(
        "Downloads/QDM/FaselHD",
        "Downloads/QDM/YouTube",
        "Downloads/QDM/Facebook",
        "Downloads/QDM/Instagram",
        "Downloads/QDM/TikTok",
        "Downloads/QDM/Videos",
        "Downloads/QDM/Music",
        "Downloads/QDM/Documents",
        "Downloads/QDM/Programs",
        "Downloads/QDM/Compressed",
        "Downloads/QDM/WhatsAppStatus"
    )

    private val GENERIC_HLS_NAMES = Regex(
        """^(index|master|playlist|manifest|prog_index|\d+_hd\d+[a-z]?_playlist|video|stream|chunklist)(\.[a-z0-9]+)?$""",
        RegexOption.IGNORE_CASE
    )

    private val MIME_TO_EXT = mapOf(
        "application/vnd.android.package-archive" to "apk",
        "application/zip" to "zip",
        "application/x-zip-compressed" to "zip",
        "application/x-rar-compressed" to "rar",
        "application/vnd.rar" to "rar",
        "application/x-7z-compressed" to "7z",
        "application/x-tar" to "tar",
        "application/gzip" to "gz",
        "application/pdf" to "pdf",
        "application/msword" to "doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.ms-excel" to "xls",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/epub+zip" to "epub",
        "video/mp4" to "mp4",
        "video/x-matroska" to "mkv",
        "video/webm" to "webm",
        "video/quicktime" to "mov",
        "video/mp2t" to "ts",
        "video/3gpp" to "3gp",
        "video/avi" to "avi",
        "application/x-mpegurl" to "m3u8",
        "application/vnd.apple.mpegurl" to "m3u8",
        "audio/mpegurl" to "m3u8",
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/aac" to "aac",
        "audio/flac" to "flac",
        "audio/ogg" to "ogg",
        "audio/wav" to "wav",
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "text/plain" to "txt"
    )

    private val VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "ts", "avi", "m4v", "3gp", "flv", "wmv", "m3u8")
    private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "flac", "ogg", "wav", "opus")
    private val DOC_EXTS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "txt", "csv")
    private val PROGRAM_EXTS = setOf("apk", "xapk", "apks", "exe", "msi", "dmg", "deb")
    private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")

    fun ensureDirectories(context: Context): File {
        val base = getQdmRootDir(context)
        if (!base.exists()) base.mkdirs()
        ALL_FOLDERS.forEach { rel ->
            val subName = rel.removePrefix("Downloads/QDM/")
            val dir = File(base, subName)
            if (!dir.exists()) dir.mkdirs()
        }
        val pics = getScreenshotsDir()
        if (!pics.exists()) pics.mkdirs()
        return base
    }

    fun getQdmRootDir(context: Context): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val candidate = File(downloads, "QDM")
        val canUsePublic = runCatching {
            if (!candidate.exists()) candidate.mkdirs()
            candidate.exists() && candidate.isDirectory && candidate.canWrite()
        }.getOrDefault(false)

        return if (canUsePublic) {
            candidate
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "QDM")
                .apply { mkdirs() }
        }
    }

    fun getFolderDir(context: Context, folderRelativePath: String): File {
        val sub = folderRelativePath.removePrefix("Downloads/QDM/").removePrefix("Downloads/QDM").trim('/')
        val base = getQdmRootDir(context)
        val target = if (sub.isEmpty()) base else File(base, sub)
        if (!target.exists()) target.mkdirs()
        return target
    }

    /**
     * Android 10–15 MediaStore Downloads publisher: mirrors or creates a public Downloads/QDM/... entry cleanly.
     */
    fun createOrUpdateMediaStoreDownload(
        context: Context,
        folderRelativePath: String,
        fileName: String,
        mimeType: String?
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val sub = folderRelativePath.removePrefix("Downloads/").trim('/')
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType ?: "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$sub")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()
    }

    fun finalizeMediaStoreDownload(context: Context, uri: Uri?) {
        if (uri == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            context.contentResolver.update(uri, values, null, null)
        }
    }

    /**
     * Copies a completed file from app-private fallback storage into public Downloads/QDM via MediaStore if needed.
     */
    fun publishCompletedFileToMediaStoreIfNeeded(
        context: Context,
        file: File,
        folderRelativePath: String,
        mimeType: String?
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        if (file.absolutePath.startsWith(publicDownloads)) {
            scanMediaFile(context, file)
            return null
        }
        val uri = createOrUpdateMediaStoreDownload(context, folderRelativePath, file.name, mimeType) ?: return null
        return runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { inp -> inp.copyTo(out, 256 * 1024) }
            }
            finalizeMediaStoreDownload(context, uri)
            uri
        }.getOrNull()
    }

    fun getScreenshotsDir(): File {
        val pics = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        return File(pics, "QDM").apply { mkdirs() }
    }

    fun sanitizeFileName(raw: String): String {
        val trimmed = raw.trim()
            .replace(Regex("""[\\/:*?"<>|\x00-\x1F\x7F]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim('.', ' ')
        return if (trimmed.isBlank()) "QDM_Download_${System.currentTimeMillis()}" else trimmed.take(180)
    }

    fun isGenericHlsName(name: String): Boolean {
        val clean = name.substringAfterLast('/').substringBefore('?').trim()
        return GENERIC_HLS_NAMES.matches(clean)
    }

    fun extensionFromMime(mimeType: String?): String? {
        if (mimeType.isNullOrBlank()) return null
        val normalized = mimeType.substringBefore(';').trim().lowercase(Locale.US)
        return MIME_TO_EXT[normalized]
    }

    fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val starMatch = Regex("""filename\*\s*=\s*(?:UTF-8''|utf-8'')?([^;\r\n]+)""").find(header)
        if (starMatch != null) {
            val raw = starMatch.groupValues[1].trim().trim('"')
            val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            if (decoded.isNotBlank()) return decoded
        }
        val basicMatch = Regex("""filename\s*=\s*"?([^";\r\n]+)"?""").find(header)
        if (basicMatch != null) {
            val raw = basicMatch.groupValues[1].trim()
            val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            if (decoded.isNotBlank()) return decoded
        }
        return null
    }

    fun resolveFileNameAndExtension(
        explicitTitle: String?,
        contentDisposition: String?,
        url: String,
        mimeType: String?,
        isHls: Boolean,
        preferredHlsExt: String = "mp4"
    ): String {
        val cdName = parseContentDispositionFilename(contentDisposition)
        val urlPathName = extractUrlPathFileName(url)
        val mimeExt = extensionFromMime(mimeType)?.takeUnless { it == "txt" && isLikelyBinaryUrl(urlPathName) }

        val baseCandidate = when {
            isHls && !explicitTitle.isNullOrBlank() && !isGenericHlsName(explicitTitle) -> explicitTitle
            !cdName.isNullOrBlank() -> cdName
            !explicitTitle.isNullOrBlank() &&
                !(explicitTitle.endsWith(".txt", true) && mimeExt != null && mimeExt != "txt") &&
                !(isHls && isGenericHlsName(explicitTitle)) -> explicitTitle
            !urlPathName.isNullOrBlank() && !(isHls && isGenericHlsName(urlPathName)) -> urlPathName
            !explicitTitle.isNullOrBlank() -> explicitTitle
            else -> "QDM_File_${System.currentTimeMillis()}"
        }

        val sanitized = sanitizeFileName(baseCandidate)
        val existingExt = sanitized.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)
        val hasValidExt = existingExt.length in 2..5 && existingExt.all { it.isLetterOrDigit() }

        return when {
            isHls -> {
                val baseNoExt = if (existingExt in setOf("m3u8", "ts", "mp4", "mkv", "mov")) {
                    sanitized.substringBeforeLast('.')
                } else sanitized
                "$baseNoExt.${preferredHlsExt.lowercase(Locale.US)}"
            }
            hasValidExt && !(existingExt == "txt" && mimeExt != null && mimeExt != "txt") -> sanitized
            mimeExt != null -> {
                val stem = if (existingExt == "txt") sanitized.substringBeforeLast('.') else sanitized
                "$stem.$mimeExt"
            }
            !urlPathName.isNullOrBlank() && urlPathName.contains('.') -> {
                val urlExt = urlPathName.substringAfterLast('.').lowercase(Locale.US)
                if (urlExt.length in 2..5 && urlExt.all { it.isLetterOrDigit() }) "$sanitized.$urlExt" else sanitized
            }
            else -> sanitized
        }
    }

    private fun extractUrlPathFileName(url: String): String? {
        val withoutQuery = url.substringBefore('#').substringBefore('?')
        val lastSeg = withoutQuery.substringAfterLast('/')
        if (lastSeg.isBlank()) return null
        return runCatching { URLDecoder.decode(lastSeg, "UTF-8") }.getOrDefault(lastSeg)
    }

    private fun isLikelyBinaryUrl(urlName: String?): Boolean {
        if (urlName.isNullOrBlank()) return false
        val ext = urlName.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in PROGRAM_EXTS || ext in ARCHIVE_EXTS || ext in VIDEO_EXTS || ext in AUDIO_EXTS || ext == "pdf"
    }

    fun routeFolder(url: String, fileName: String, referer: String? = null, isWhatsApp: Boolean = false): String {
        if (isWhatsApp) return "Downloads/QDM/WhatsAppStatus"
        val combined = "$url ${referer.orEmpty()}".lowercase(Locale.US)
        return when {
            "fasel" in combined || "faselhd" in combined -> "Downloads/QDM/FaselHD"
            "youtube.com" in combined || "youtu.be" in combined -> "Downloads/QDM/YouTube"
            "facebook.com" in combined || "fb.watch" in combined || "fb.com" in combined -> "Downloads/QDM/Facebook"
            "instagram.com" in combined || "instagr.am" in combined -> "Downloads/QDM/Instagram"
            "tiktok.com" in combined || "vm.tiktok" in combined -> "Downloads/QDM/TikTok"
            else -> {
                val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
                when (ext) {
                    in VIDEO_EXTS -> "Downloads/QDM/Videos"
                    in AUDIO_EXTS -> "Downloads/QDM/Music"
                    in DOC_EXTS -> "Downloads/QDM/Documents"
                    in PROGRAM_EXTS -> "Downloads/QDM/Programs"
                    in ARCHIVE_EXTS -> "Downloads/QDM/Compressed"
                    else -> "Downloads/QDM/Videos"
                }
            }
        }
    }

    fun scanMediaFile(context: Context, file: File) {
        if (!file.exists()) return
        runCatching {
            MediaScannerConnection.scanFile(
                context.applicationContext,
                arrayOf(file.absolutePath),
                null,
                null
            )
        }
    }
}
