package com.qdm.downloadmanager.android.ui

import android.app.Application
import android.content.Intent
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qdm.downloadmanager.android.QdmApp
import com.qdm.downloadmanager.android.core.intent.IntentCaptureParser
import com.qdm.downloadmanager.android.core.util.HeaderCodec
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.db.DiagnosticLogEntity
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.model.AppLanguage
import com.qdm.downloadmanager.android.data.model.DownloadKind
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.data.model.IncomingCaptureRequest
import com.qdm.downloadmanager.android.data.model.LiveProgress
import com.qdm.downloadmanager.android.data.model.ProbedMedia
import com.qdm.downloadmanager.android.data.model.RefreshCandidate
import com.qdm.downloadmanager.android.data.model.YtDlpFormatOption
import com.qdm.downloadmanager.android.data.model.YtDlpMediaInfo
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import com.qdm.downloadmanager.android.service.DownloadForegroundService
import com.qdm.downloadmanager.android.stream.LocalStreamService
import com.qdm.downloadmanager.android.stream.StreamUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class DownloadsFilterTab { ALL, ACTIVE, PAUSED, COMPLETED }

data class CaptureDialogState(
    val request: IncomingCaptureRequest,
    val probed: ProbedMedia? = null,
    val isLoading: Boolean = true,
    val error: String? = null,
    val refreshMatch: RefreshCandidate? = null
)

data class FormatPickerState(
    val request: IncomingCaptureRequest,
    val isLoading: Boolean = true,
    val info: YtDlpMediaInfo? = null,
    val error: String? = null
)

class QdmViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as QdmApp
    private val dao = app.database.qdmDao()

    val tasks: StateFlow<List<DownloadTaskEntity>> = dao.observeAllTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val logs: StateFlow<List<DiagnosticLogEntity>> = dao.observeLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val liveProgress: StateFlow<Map<Long, LiveProgress>> = app.progressBus.progress

    val settings: StateFlow<QdmSettings> = app.preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), QdmSettings())

    val streamState: StateFlow<StreamUiState> = LocalStreamService.state

    private val _captureDialog = MutableStateFlow<CaptureDialogState?>(null)
    val captureDialog: StateFlow<CaptureDialogState?> = _captureDialog.asStateFlow()

    private val _formatPicker = MutableStateFlow<FormatPickerState?>(null)
    val formatPicker: StateFlow<FormatPickerState?> = _formatPicker.asStateFlow()

    private val _selectedTaskId = MutableStateFlow<Long?>(null)
    val selectedTaskId: StateFlow<Long?> = _selectedTaskId.asStateFlow()

    private val _showStreamSheet = MutableStateFlow<DownloadTaskEntity?>(null)
    val showStreamSheet: StateFlow<DownloadTaskEntity?> = _showStreamSheet.asStateFlow()

    private val _events = MutableSharedFlow<String>()
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun handleIncomingIntent(intent: Intent?) {
        val req = IntentCaptureParser.parseIncomingIntent(intent, app.logger) ?: return
        submitCaptureRequest(req)
    }

    fun submitCaptureRequest(req: IncomingCaptureRequest) {
        if (req.fromShare && IntentCaptureParser.isSocialMediaUrl(req.url)) {
            openYtDlpAnalysis(req)
        } else {
            openStandardProbe(req)
        }
    }

    fun openStandardProbe(req: IncomingCaptureRequest) {
        _formatPicker.value = null
        _captureDialog.value = CaptureDialogState(request = req, isLoading = true)
        viewModelScope.launch {
            val probed = app.prober.probe(req, preferredHlsExt = "mp4")
            val candidate = findRefreshMatch(probed.suggestedFileName, req.rawTitle ?: probed.suggestedFileName)
            _captureDialog.value = CaptureDialogState(
                request = req,
                probed = probed,
                isLoading = false,
                refreshMatch = candidate
            )
        }
    }

    fun openYtDlpAnalysis(req: IncomingCaptureRequest) {
        _captureDialog.value = null
        _formatPicker.value = FormatPickerState(request = req, isLoading = true)
        viewModelScope.launch {
            val res = app.ytDlpEngine.analyzeUrl(req.url, req.headers)
            if (res.isSuccess) {
                _formatPicker.value = FormatPickerState(request = req, isLoading = false, info = res.getOrNull())
            } else {
                _formatPicker.value = FormatPickerState(
                    request = req,
                    isLoading = false,
                    error = res.exceptionOrNull()?.message ?: "yt-dlp failed"
                )
            }
        }
    }

    private suspend fun findRefreshMatch(sanitized: String, title: String): RefreshCandidate? {
        val list = withContext(Dispatchers.IO) {
            dao.findRefreshCandidates(StorageRouter.sanitizeFileName(sanitized), title.trim())
        }
        val match = list.firstOrNull() ?: return null
        return RefreshCandidate(
            taskId = match.id,
            title = match.title,
            downloadedBytes = match.downloadedBytes,
            totalBytes = match.totalBytes,
            completedSegments = match.completedSegments,
            totalSegments = match.totalSegments,
            waitingForRefresh = match.waitingForRefresh
        )
    }

    fun dismissCaptureDialog() { _captureDialog.value = null }
    fun dismissFormatPicker() { _formatPicker.value = null }

    fun confirmResumeExisting(candidate: RefreshCandidate, newUrl: String, headers: Map<String, String>, startNow: Boolean) {
        _captureDialog.value = null
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                dao.refreshTaskLink(
                    id = candidate.taskId,
                    newUrl = newUrl,
                    headersJson = HeaderCodec.toJson(headers),
                    status = if (startNow) DownloadStatus.QUEUED.name else DownloadStatus.PAUSED.name
                )
            }
            app.logger.info("RefreshLink", "Updated link for existing task #${candidate.taskId} preserving downloaded bytes")
            if (startNow) {
                DownloadForegroundService.startTask(app, candidate.taskId)
            }
            _events.emit("Link updated — resuming existing download")
        }
    }

    fun confirmNewDownload(
        url: String,
        fileName: String,
        folderRelativePath: String,
        containerExt: String,
        probed: ProbedMedia?,
        headers: Map<String, String>,
        secureUri: Boolean,
        startNow: Boolean
    ) {
        _captureDialog.value = null
        viewModelScope.launch {
            val isHls = probed?.kind == DownloadKind.HLS_STREAM
            val cleanName = StorageRouter.resolveFileNameAndExtension(
                explicitTitle = fileName,
                contentDisposition = null,
                url = url,
                mimeType = probed?.mimeType,
                isHls = isHls,
                preferredHlsExt = containerExt
            )
            val entity = DownloadTaskEntity(
                title = fileName.trim().ifBlank { cleanName },
                sanitizedFileName = cleanName,
                url = url,
                headersJson = HeaderCodec.toJson(headers),
                secureUri = secureUri,
                kind = (probed?.kind ?: DownloadKind.HTTP_DIRECT).name,
                status = if (startNow) DownloadStatus.QUEUED.name else DownloadStatus.PAUSED.name,
                folderRelativePath = folderRelativePath,
                targetContainer = if (isHls) containerExt.lowercase() else cleanName.substringAfterLast('.', "mp4").lowercase(),
                mimeType = probed?.mimeType,
                totalBytes = probed?.contentLength ?: -1L,
                acceptsRange = probed?.acceptsRange ?: false,
                etag = probed?.etag,
                lastModified = probed?.lastModified,
                threads = 0
            )
            val id = withContext(Dispatchers.IO) { dao.insertTask(entity) }
            if (startNow) DownloadForegroundService.startTask(app, id)
        }
    }

    fun confirmYtDlpDownload(
        info: YtDlpMediaInfo,
        format: YtDlpFormatOption,
        fileName: String,
        folderRelativePath: String,
        downloadSubtitles: Boolean,
        headers: Map<String, String>,
        startNow: Boolean
    ) {
        _formatPicker.value = null
        viewModelScope.launch {
            val cleanBase = StorageRouter.sanitizeFileName(fileName.ifBlank { info.title })
                .substringBeforeLast('.')
            val finalName = "$cleanBase.${format.ext}"
            val entity = DownloadTaskEntity(
                title = fileName.ifBlank { info.title },
                sanitizedFileName = finalName,
                url = info.sourceUrl,
                headersJson = HeaderCodec.toJson(headers),
                kind = DownloadKind.YTDLP_MEDIA.name,
                status = if (startNow) DownloadStatus.QUEUED.name else DownloadStatus.PAUSED.name,
                folderRelativePath = folderRelativePath,
                targetContainer = format.ext,
                totalBytes = format.fileSizeBytes,
                durationMs = info.durationSec * 1000L,
                ytdlpFormatId = format.formatId,
                downloadSubtitles = downloadSubtitles,
                threads = 0
            )
            val id = withContext(Dispatchers.IO) { dao.insertTask(entity) }
            if (startNow) DownloadForegroundService.startTask(app, id)
        }
    }

    fun togglePlayPause(task: DownloadTaskEntity) {
        if (task.statusEnum.isActive) {
            DownloadForegroundService.pauseTask(app, task.id)
        } else {
            DownloadForegroundService.startTask(app, task.id)
        }
    }

    fun retryTask(taskId: Long) {
        DownloadForegroundService.startTask(app, taskId)
    }

    fun updateLinkAndHeaders(taskId: Long, newUrl: String, headers: Map<String, String>, retryNow: Boolean) {
        app.orchestrator.updateLinkAndHeaders(taskId, newUrl, headers, retryNow)
    }

    fun armRefreshLink(taskId: Long) {
        app.orchestrator.armRefreshLink(taskId)
    }

    fun deleteTask(taskId: Long, deleteFile: Boolean) {
        _selectedTaskId.value = null
        app.orchestrator.deleteTask(taskId, deleteFile)
    }

    fun convertTaskFormat(taskId: Long, container: String) {
        app.orchestrator.convertTaskFormat(taskId, container) { ok, msg ->
            viewModelScope.launch {
                _events.emit(if (ok) "Converted: $msg" else "Conversion failed: ${msg.take(120)}")
            }
        }
    }

    fun selectTask(taskId: Long?) { _selectedTaskId.value = taskId }

    private var activeExternalCast: QuadrupleCast? = null

    private data class QuadrupleCast(
        val taskId: Long,
        val filePath: String,
        val sourceUri: String,
        val title: String,
        val headersJson: String
    )

    fun openStreamSheet(task: DownloadTaskEntity, preferHotspot: Boolean = false) {
        activeExternalCast = QuadrupleCast(task.id, task.filePath, task.url, task.title, task.headersJson)
        _showStreamSheet.value = task
        val isLive = task.statusEnum != DownloadStatus.COMPLETED
        val s = settings.value
        LocalStreamService.start(
            context = app,
            taskId = task.id,
            filePath = task.filePath,
            title = task.title,
            isLive = isLive,
            preferHotspot = preferHotspot,
            port = s.streamPort,
            preBufferPercent = s.preBufferPercent,
            keepAlive = s.streamKeepAlive,
            sourceUri = task.url,
            headersJson = task.headersJson
        )
    }

    fun openStreamForAnySource(
        taskId: Long,
        filePath: String,
        sourceUri: String,
        title: String,
        headersJson: String,
        preferHotspot: Boolean = false
    ) {
        val existing = tasks.value.firstOrNull { it.id == taskId && taskId > 0L }
        if (existing != null) {
            openStreamSheet(existing, preferHotspot)
            return
        }
        val synthetic = DownloadTaskEntity(
            id = taskId,
            title = title.ifBlank { "QDM Stream" },
            sanitizedFileName = title.ifBlank { "stream.mp4" },
            url = sourceUri,
            headersJson = headersJson,
            filePath = filePath,
            status = DownloadStatus.COMPLETED.name
        )
        activeExternalCast = QuadrupleCast(taskId, filePath, sourceUri, synthetic.title, headersJson)
        _showStreamSheet.value = synthetic
        val s = settings.value
        LocalStreamService.start(
            context = app,
            taskId = taskId,
            filePath = filePath,
            title = synthetic.title,
            isLive = false,
            preferHotspot = preferHotspot,
            port = s.streamPort,
            preBufferPercent = s.preBufferPercent,
            keepAlive = s.streamKeepAlive,
            sourceUri = sourceUri,
            headersJson = headersJson
        )
    }

    fun rebindStream(preferHotspot: Boolean) {
        val cast = activeExternalCast
        val task = _showStreamSheet.value ?: return
        val s = settings.value
        LocalStreamService.start(
            context = app,
            taskId = cast?.taskId ?: task.id,
            filePath = cast?.filePath ?: task.filePath,
            title = cast?.title ?: task.title,
            isLive = task.statusEnum != DownloadStatus.COMPLETED,
            preferHotspot = preferHotspot,
            port = s.streamPort,
            preBufferPercent = s.preBufferPercent,
            keepAlive = s.streamKeepAlive,
            sourceUri = cast?.sourceUri ?: task.url,
            headersJson = cast?.headersJson ?: task.headersJson
        )
    }

    fun stopStream() {
        LocalStreamService.stop(app)
    }

    fun dismissStreamSheet() {
        _showStreamSheet.value = null
    }

    fun updateSettings(transform: (QdmSettings) -> QdmSettings) {
        viewModelScope.launch { app.preferences.update(transform) }
    }

    fun resetAllSettings() {
        viewModelScope.launch {
            app.preferences.resetAll()
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        }
    }

    fun addBookmark(title: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        updateSettings { s ->
            val current = s.bookmarks.toMutableList()
            if (current.none { it.url == cleanUrl }) {
                current.add(0, com.qdm.downloadmanager.android.data.model.BookmarkItem(title.ifBlank { cleanUrl }, cleanUrl))
            }
            val arr = org.json.JSONArray()
            current.forEach { b ->
                arr.put(org.json.JSONObject().put("title", b.title).put("url", b.url))
            }
            s.copy(bookmarksJson = arr.toString())
        }
    }

    fun removeBookmark(url: String) {
        updateSettings { s ->
            val arr = org.json.JSONArray()
            s.bookmarks.filterNot { it.url == url }.forEach { b ->
                arr.put(org.json.JSONObject().put("title", b.title).put("url", b.url))
            }
            s.copy(bookmarksJson = arr.toString())
        }
    }

    fun setLanguage(lang: AppLanguage) {
        viewModelScope.launch {
            app.preferences.update { it.copy(language = lang) }
            val locales = if (lang == AppLanguage.SYSTEM) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(lang.tag)
            }
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }

    fun clearLogs() {
        viewModelScope.launch { withContext(Dispatchers.IO) { dao.clearLogs() } }
    }

    fun exportLogs(onExported: (File) -> Unit) {
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                val all = dao.getAllLogs()
                val dir = StorageRouter.getFolderDir(app, "Downloads/QDM/Documents")
                app.logger.exportToFile(dir, all)
            }
            StorageRouter.scanMediaFile(app, file)
            onExported(file)
        }
    }

    fun formatAllLogsText(): String = app.logger.formatLogsAsText(logs.value)
}
