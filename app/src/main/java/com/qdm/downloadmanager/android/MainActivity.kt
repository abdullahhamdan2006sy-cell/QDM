package com.qdm.downloadmanager.android

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.data.model.IncomingCaptureRequest
import com.qdm.downloadmanager.android.player.VideoPlayerActivity
import com.qdm.downloadmanager.android.ui.QdmViewModel
import com.qdm.downloadmanager.android.ui.components.AddUrlDialog
import com.qdm.downloadmanager.android.ui.components.CaptureDownloadDialog
import com.qdm.downloadmanager.android.ui.components.DownloadDetailsSheet
import com.qdm.downloadmanager.android.ui.components.FormatPickerBottomSheet
import com.qdm.downloadmanager.android.ui.components.OledDimmerOverlay
import com.qdm.downloadmanager.android.ui.components.StreamToLaptopSheet
import com.qdm.downloadmanager.android.ui.screens.BrowserScreen
import com.qdm.downloadmanager.android.ui.screens.DownloadsScreen
import com.qdm.downloadmanager.android.ui.screens.SettingsScreen
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.ObsidianBg
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurface
import com.qdm.downloadmanager.android.ui.theme.QdmTheme
import java.io.File

private enum class QdmTab { DOWNLOADS, BROWSER, SETTINGS }

@UnstableApi
class MainActivity : AppCompatActivity() {

    private val viewModel: QdmViewModel by viewModels()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntentIfNeeded(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            QdmTheme(
                accent = settings.themeAccent,
                liquidGlassEnabled = settings.liquidGlassEnabled
            ) {
                val tasks by viewModel.tasks.collectAsStateWithLifecycle()
                val logs by viewModel.logs.collectAsStateWithLifecycle()
                val liveProgress by viewModel.liveProgress.collectAsStateWithLifecycle()
                val captureState by viewModel.captureDialog.collectAsStateWithLifecycle()
                val formatState by viewModel.formatPicker.collectAsStateWithLifecycle()
                val selectedTaskId by viewModel.selectedTaskId.collectAsStateWithLifecycle()
                val streamSheetTask by viewModel.showStreamSheet.collectAsStateWithLifecycle()
                val streamState by viewModel.streamState.collectAsStateWithLifecycle()

                var currentTab by remember { mutableStateOf(QdmTab.DOWNLOADS) }
                var showAddDialog by remember { mutableStateOf(false) }
                var oledDimmerOn by remember { mutableStateOf(false) }
                val snackbarHostState = remember { SnackbarHostState() }

                val notifPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) {}

                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    viewModel.events.collect { msg ->
                        snackbarHostState.showSnackbar(msg)
                    }
                }

                // BackHandler on secondary tabs returns to Downloads
                if (currentTab != QdmTab.DOWNLOADS) {
                    BackHandler { currentTab = QdmTab.DOWNLOADS }
                }

                Box(Modifier.fillMaxSize()) {
                    Scaffold(
                        containerColor = ObsidianBg,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        topBar = {
                            TopAppBar(
                                title = {
                                    Text(
                                        text = when (currentTab) {
                                            QdmTab.DOWNLOADS -> stringResource(R.string.app_name)
                                            QdmTab.BROWSER -> stringResource(R.string.nav_browser)
                                            QdmTab.SETTINGS -> stringResource(R.string.nav_settings)
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                },
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = ObsidianBg)
                            )
                        },
                        floatingActionButton = {
                            if (currentTab == QdmTab.DOWNLOADS) {
                                FloatingActionButton(
                                    onClick = { showAddDialog = true },
                                    containerColor = EmeraldPrimary,
                                    contentColor = ObsidianBg,
                                    modifier = Modifier.testTag("fab_add_download")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.action_add_url))
                                }
                            }
                        },
                        bottomBar = {
                            NavigationBar(containerColor = ObsidianSurface) {
                                NavigationBarItem(
                                    selected = currentTab == QdmTab.DOWNLOADS,
                                    onClick = { currentTab = QdmTab.DOWNLOADS },
                                    icon = {
                                        Icon(
                                            if (currentTab == QdmTab.DOWNLOADS) Icons.Filled.Download else Icons.Outlined.Download,
                                            contentDescription = null
                                        )
                                    },
                                    label = { Text(stringResource(R.string.nav_downloads)) },
                                    modifier = Modifier.testTag("nav_downloads")
                                )
                                NavigationBarItem(
                                    selected = currentTab == QdmTab.BROWSER,
                                    onClick = { currentTab = QdmTab.BROWSER },
                                    icon = {
                                        Icon(
                                            if (currentTab == QdmTab.BROWSER) Icons.Filled.Public else Icons.Outlined.Public,
                                            contentDescription = null
                                        )
                                    },
                                    label = { Text(stringResource(R.string.nav_browser)) },
                                    modifier = Modifier.testTag("nav_browser")
                                )
                                NavigationBarItem(
                                    selected = currentTab == QdmTab.SETTINGS,
                                    onClick = { currentTab = QdmTab.SETTINGS },
                                    icon = {
                                        Icon(
                                            if (currentTab == QdmTab.SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                                            contentDescription = null
                                        )
                                    },
                                    label = { Text(stringResource(R.string.nav_settings)) },
                                    modifier = Modifier.testTag("nav_settings")
                                )
                            }
                        }
                    ) { innerPadding ->
                        Box(Modifier.fillMaxSize().padding(innerPadding)) {
                            when (currentTab) {
                                QdmTab.DOWNLOADS -> DownloadsScreen(
                                    tasks = tasks,
                                    liveProgress = liveProgress,
                                    onCardClick = { viewModel.selectTask(it.id) },
                                    onPlayPause = { viewModel.togglePlayPause(it) },
                                    onWatchNow = { launchPlayer(it) },
                                    onStreamToLaptop = { viewModel.openStreamSheet(it) },
                                    onRefreshLink = {
                                        viewModel.armRefreshLink(it.id)
                                        Toast.makeText(this@MainActivity, getString(R.string.details_refresh_armed), Toast.LENGTH_LONG).show()
                                    }
                                )
                                QdmTab.BROWSER -> BrowserScreen(
                                    settings = settings,
                                    onToggleSafeSearch = { v -> viewModel.updateSettings { it.copy(safeSearchEnabled = v) } },
                                    onToggleAdBlock = { v -> viewModel.updateSettings { it.copy(adBlockEnabled = v) } },
                                    onAddBookmark = { t, u -> viewModel.addBookmark(t, u) },
                                    onRemoveBookmark = { u -> viewModel.removeBookmark(u) },
                                    onCaptureMedia = { req -> viewModel.submitCaptureRequest(req) }
                                )
                                QdmTab.SETTINGS -> SettingsScreen(
                                    settings = settings,
                                    logs = logs,
                                    onLanguageSelected = { viewModel.setLanguage(it) },
                                    onUpdateSettings = { viewModel.updateSettings(it) },
                                    onResetSettings = { viewModel.resetAllSettings() },
                                    onClearLogs = { viewModel.clearLogs() },
                                    onExportLogs = { viewModel.exportLogs(it) },
                                    onFormatAllLogs = { viewModel.formatAllLogsText() }
                                )
                            }
                        }
                    }

                    if (oledDimmerOn) {
                        OledDimmerOverlay(onWake = { oledDimmerOn = false })
                    }
                }

                if (showAddDialog) {
                    AddUrlDialog(
                        onDismiss = { showAddDialog = false },
                        onSubmitUrl = { url ->
                            showAddDialog = false
                            viewModel.submitCaptureRequest(IncomingCaptureRequest(url = url, rawTitle = null, mimeType = null, fromShare = true))
                        }
                    )
                }

                captureState?.let { state ->
                    CaptureDownloadDialog(
                        state = state,
                        onDismiss = { viewModel.dismissCaptureDialog() },
                        onDownload = { fileName, folder, ext, startNow ->
                            viewModel.confirmNewDownload(
                                url = state.probed?.url ?: state.request.url,
                                fileName = fileName,
                                folderRelativePath = folder,
                                containerExt = ext,
                                probed = state.probed,
                                headers = state.probed?.headers ?: state.request.headers,
                                secureUri = state.request.secureUri,
                                startNow = startNow
                            )
                        },
                        onResumeExisting = {
                            state.refreshMatch?.let { match ->
                                viewModel.confirmResumeExisting(
                                    candidate = match,
                                    newUrl = state.probed?.url ?: state.request.url,
                                    headers = state.probed?.headers ?: state.request.headers,
                                    startNow = true
                                )
                            }
                        }
                    )
                }

                formatState?.let { state ->
                    FormatPickerBottomSheet(
                        state = state,
                        onDismiss = { viewModel.dismissFormatPicker() },
                        onRetry = { viewModel.openYtDlpAnalysis(state.request) },
                        onFallbackStandard = { viewModel.openStandardProbe(state.request) },
                        onConfirm = { fmt, fileName, folder, subs, startNow ->
                            state.info?.let { info ->
                                viewModel.confirmYtDlpDownload(
                                    info = info,
                                    format = fmt,
                                    fileName = fileName,
                                    folderRelativePath = folder,
                                    downloadSubtitles = subs,
                                    headers = state.request.headers,
                                    startNow = startNow
                                )
                            }
                        }
                    )
                }

                val selectedTask = tasks.firstOrNull { it.id == selectedTaskId }
                if (selectedTask != null) {
                    DownloadDetailsSheet(
                        task = selectedTask,
                        live = liveProgress[selectedTask.id],
                        onDismiss = { viewModel.selectTask(null) },
                        onWatchNow = { launchPlayer(selectedTask) },
                        onStreamToLaptop = { viewModel.openStreamSheet(selectedTask) },
                        onRetry = { viewModel.retryTask(selectedTask.id) },
                        onRefreshLink = {
                            viewModel.armRefreshLink(selectedTask.id)
                            Toast.makeText(this@MainActivity, getString(R.string.details_refresh_armed), Toast.LENGTH_LONG).show()
                        },
                        onEditLinkAndHeaders = { newUrl, headers, retryNow ->
                            viewModel.updateLinkAndHeaders(selectedTask.id, newUrl, headers, retryNow)
                        },
                        onConvertFormat = { ext -> viewModel.convertTaskFormat(selectedTask.id, ext) },
                        onOpenExternally = { openExternally(selectedTask) },
                        onDelete = { deleteFile -> viewModel.deleteTask(selectedTask.id, deleteFile) }
                    )
                }

                if (streamSheetTask != null) {
                    StreamToLaptopSheet(
                        state = streamState,
                        settings = settings,
                        onDismiss = { viewModel.dismissStreamSheet() },
                        onRebindMode = { hotspot -> viewModel.rebindStream(hotspot) },
                        onSaveHotspotCredentials = { ssid, pass ->
                            viewModel.updateSettings { it.copy(hotspotSsid = ssid, hotspotPassword = pass) }
                        },
                        onStopStream = { viewModel.stopStream() },
                        onEnableOledDimmer = { oledDimmerOn = true }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentIfNeeded(intent)
    }

    private fun handleIntentIfNeeded(intent: Intent?) {
        if (intent == null) return
        val streamTaskId = intent.getLongExtra(EXTRA_OPEN_STREAM_TASK_ID, -1L)
        val streamPath = intent.getStringExtra(EXTRA_OPEN_STREAM_PATH).orEmpty()
        val streamUri = intent.getStringExtra(EXTRA_OPEN_STREAM_URI).orEmpty()
        if (streamTaskId > 0L || streamPath.isNotBlank() || streamUri.isNotBlank()) {
            val streamTitle = intent.getStringExtra(EXTRA_OPEN_STREAM_TITLE).orEmpty()
            val streamHeaders = intent.getStringExtra(EXTRA_OPEN_STREAM_HEADERS).orEmpty()
            viewModel.openStreamForAnySource(
                taskId = streamTaskId,
                filePath = streamPath,
                sourceUri = streamUri,
                title = streamTitle,
                headersJson = streamHeaders
            )
            return
        }
        viewModel.handleIncomingIntent(intent)
    }

    private fun launchPlayer(task: DownloadTaskEntity) {
        val isLive = task.statusEnum != DownloadStatus.COMPLETED
        VideoPlayerActivity.launch(
            context = this,
            taskId = task.id,
            filePath = task.filePath,
            title = task.title,
            durationMs = task.durationMs,
            positionMs = task.lastPlaybackPositionMs,
            isLive = isLive,
            headersJson = task.headersJson
        )
    }

    private fun openExternally(task: DownloadTaskEntity) {
        val file = File(task.filePath)
        if (!file.exists()) return
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrNull() ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, task.mimeType ?: "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, task.title)) }
    }

    companion object {
        const val EXTRA_OPEN_STREAM_TASK_ID = "extra_open_stream_task_id"
        const val EXTRA_OPEN_STREAM_PATH = "extra_open_stream_path"
        const val EXTRA_OPEN_STREAM_URI = "extra_open_stream_uri"
        const val EXTRA_OPEN_STREAM_TITLE = "extra_open_stream_title"
        const val EXTRA_OPEN_STREAM_HEADERS = "extra_open_stream_headers"
    }
}
