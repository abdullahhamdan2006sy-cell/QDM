package com.qdm.downloadmanager.android.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.qdm.downloadmanager.android.MainActivity
import com.qdm.downloadmanager.android.QdmApp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.core.util.FormatUtils
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.stream.NetworkHelper
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.QdmTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@UnstableApi
class VideoPlayerActivity : AppCompatActivity() {

    private var activePlayer: ExoPlayer? = null
    private var activeTaskId: Long = -1L
    private var isInPip by mutableStateOf(false)
    private var currentTitle by mutableStateOf("")
    private var currentUri by mutableStateOf<Uri?>(null)
    private var currentFilePath by mutableStateOf("")
    private var currentHeadersJson by mutableStateOf("")
    private var knownTotalDurationMs by mutableLongStateOf(0L)
    private var initialPositionMs by mutableLongStateOf(0L)
    private var isLiveDownload by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        readLaunchIntent(intent)

        setContent {
            QdmTheme {
                QdmPlayerScreen(
                    taskId = activeTaskId,
                    videoUri = currentUri,
                    filePath = currentFilePath,
                    title = currentTitle,
                    knownDurationMs = knownTotalDurationMs,
                    startPositionMs = initialPositionMs,
                    isLive = isLiveDownload,
                    isInPip = isInPip,
                    onPlayerCreated = { activePlayer = it },
                    onSwitchVideo = { file ->
                        activeTaskId = -1L
                        currentFilePath = file.absolutePath
                        currentUri = Uri.fromFile(file)
                        currentTitle = file.name
                        initialPositionMs = 0L
                        knownTotalDurationMs = 0L
                        isLiveDownload = false
                    },
                    onBack = { finish() },
                    onEnterPip = { enterPipMode() },
                    onCastToLaptop = { openStreamInMain() },
                    onOpenExternal = { openExternally() },
                    onCycleOrientation = { cycleOrientation() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readLaunchIntent(intent)
    }

    private fun readLaunchIntent(intent: Intent?) {
        activeTaskId = intent?.getLongExtra(EXTRA_TASK_ID, -1L) ?: -1L
        currentFilePath = intent?.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        currentHeadersJson = intent?.getStringExtra(EXTRA_HEADERS_JSON).orEmpty()
        currentTitle = intent?.getStringExtra(EXTRA_TITLE)
            ?: intent?.data?.lastPathSegment
            ?: getString(R.string.player_app_label)
        knownTotalDurationMs = intent?.getLongExtra(EXTRA_TOTAL_DURATION_MS, 0L) ?: 0L
        initialPositionMs = intent?.getLongExtra(EXTRA_POSITION_MS, 0L) ?: 0L
        isLiveDownload = intent?.getBooleanExtra(EXTRA_IS_LIVE, false) ?: false
        currentUri = intent?.data ?: currentFilePath.takeIf { it.isNotBlank() }?.let { Uri.fromFile(File(it)) }
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPip = isInPictureInPictureMode
    }

    private var rotStep = 0
    private fun cycleOrientation() {
        rotStep = (rotStep + 1) % 3
        requestedOrientation = when (rotStep) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            2 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun openStreamInMain() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_STREAM_TASK_ID, activeTaskId)
            putExtra(MainActivity.EXTRA_OPEN_STREAM_PATH, currentFilePath)
            putExtra(MainActivity.EXTRA_OPEN_STREAM_URI, currentUri?.toString().orEmpty())
            putExtra(MainActivity.EXTRA_OPEN_STREAM_TITLE, currentTitle)
            putExtra(MainActivity.EXTRA_OPEN_STREAM_HEADERS, currentHeadersJson)
        }
        startActivity(intent)
    }

    private fun openExternally() {
        val uri = when {
            currentFilePath.isNotBlank() && File(currentFilePath).exists() -> runCatching {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", File(currentFilePath))
            }.getOrNull()
            else -> currentUri
        } ?: return
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(viewIntent, currentTitle)) }
    }

    override fun onStop() {
        super.onStop()
        val app = application as QdmApp
        if (activeTaskId > 0L) {
            app.orchestrator.clearWatchPriority(activeTaskId)
            val pos = activePlayer?.currentPosition ?: 0L
            if (pos > 0L) {
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    runCatching { app.database.qdmDao().updatePlaybackPosition(activeTaskId, pos) }
                }
            }
        }
    }

    companion object {
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_HEADERS_JSON = "extra_headers_json"
        const val EXTRA_TOTAL_DURATION_MS = "extra_total_duration_ms"
        const val EXTRA_POSITION_MS = "extra_position_ms"
        const val EXTRA_IS_LIVE = "extra_is_live"

        fun launch(
            context: Context,
            taskId: Long,
            filePath: String,
            title: String,
            durationMs: Long,
            positionMs: Long,
            isLive: Boolean,
            headersJson: String = ""
        ) {
            val intent = Intent(context, VideoPlayerActivity::class.java).apply {
                putExtra(EXTRA_TASK_ID, taskId)
                putExtra(EXTRA_FILE_PATH, filePath)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_HEADERS_JSON, headersJson)
                putExtra(EXTRA_TOTAL_DURATION_MS, durationMs)
                putExtra(EXTRA_POSITION_MS, positionMs)
                putExtra(EXTRA_IS_LIVE, isLive)
            }
            context.startActivity(intent)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun QdmPlayerScreen(
    taskId: Long,
    videoUri: Uri?,
    filePath: String,
    title: String,
    knownDurationMs: Long,
    startPositionMs: Long,
    isLive: Boolean,
    isInPip: Boolean,
    onPlayerCreated: (ExoPlayer) -> Unit,
    onSwitchVideo: (File) -> Unit,
    onBack: () -> Unit,
    onEnterPip: () -> Unit,
    onCastToLaptop: () -> Unit,
    onOpenExternal: () -> Unit,
    onCycleOrientation: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as QdmApp
    val scope = rememberCoroutineScope()
    val dspProcessor = remember { QdmAudioDspProcessor() }

    var useSoftwareDecoder by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var screenLocked by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var currentPosMs by remember { mutableLongStateOf(startPositionMs) }
    var playerDurationMs by remember { mutableLongStateOf(knownDurationMs) }
    var bufferedFraction by remember { mutableFloatStateOf(if (isLive) 0.05f else 1f) }
    var dlPercent by remember { mutableIntStateOf(if (isLive) 0 else 100) }
    var dlSpeedBps by remember { mutableLongStateOf(0L) }
    var resolutionLabel by remember { mutableStateOf("--") }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var temp2x by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableIntStateOf(0) }
    var autoPlayNext by remember { mutableStateOf(true) }
    var playlistFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var autoplayCountdown by remember { mutableStateOf<Pair<File, Int>?>(null) }

    var showSettingsDrawer by remember { mutableStateOf(false) }
    var showExplorerDrawer by remember { mutableStateOf(false) }
    var dspConfig by remember { mutableStateOf(AudioDspConfig()) }
    var subtitleSizeSp by remember { mutableIntStateOf(20) }
    var subtitleBgOpacity by remember { mutableFloatStateOf(0.58f) }
    var subtitleRtl by remember { mutableStateOf(true) }
    var subtitleSyncMs by remember { mutableLongStateOf(0L) }
    var subtitleLabel by remember { mutableStateOf("No subtitle loaded") }
    var externalCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }

    var batteryPct by remember { mutableIntStateOf(100) }
    var batteryCharging by remember { mutableStateOf(false) }
    var isHotspot by remember { mutableStateOf(false) }
    var gestureLabel by remember { mutableStateOf<String?>(null) }
    var brightness by remember { mutableFloatStateOf(0.75f) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    val qdmRoot = remember { StorageRouter.getQdmRootDir(context) }
    var explorerDir by remember { mutableStateOf(qdmRoot) }

    BackHandler(enabled = showSettingsDrawer || showExplorerDrawer) {
        showSettingsDrawer = false
        showExplorerDrawer = false
    }

    LaunchedEffect(Unit) {
        val prefs = app.preferences.settingsFlow.first()
        speed = prefs.defaultPlaybackSpeed
        aspectMode = prefs.defaultAspectRatio
        subtitleSizeSp = prefs.subtitleFontSizeSp.coerceIn(14, 44)
        subtitleBgOpacity = prefs.subtitleBgOpacity
        dspConfig = dspConfig.copy(volumeBoostPct = prefs.defaultVolumeBoost.coerceIn(0, 200))
        if (!prefs.autoResumePlayback) currentPosMs = 0L
        withContext(Dispatchers.IO) {
            isHotspot = NetworkHelper.findBestEndpoint(false)?.isHotspot == true
        }
    }

    LaunchedEffect(dspConfig) { dspProcessor.updateConfig(dspConfig) }

    val subPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching
                    val parsed = SubtitleParser.parse(SubtitleParser.decodeBytes(bytes))
                    withContext(Dispatchers.Main) {
                        externalCues = parsed
                        subtitleLabel = "${uri.lastPathSegment ?: "subtitle"} (${parsed.size} cues)"
                    }
                }
            }
        }
    }

    val exoPlayer = remember(useSoftwareDecoder, videoUri, filePath) {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(dspProcessor))
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
            }
        }.apply {
            setExtensionRendererMode(
                if (useSoftwareDecoder) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            )
            setEnableDecoderFallback(true)
        }
        val file = filePath.takeIf { it.isNotBlank() }?.let { File(it) }
        val mediaSourceFactory = if (taskId > 0L && file != null && isLive) {
            ProgressiveMediaSource.Factory(DataSource.Factory { GrowingDownloadDataSource(file, taskId, app.database.qdmDao()) })
        } else {
            DefaultMediaSourceFactory(context)
        }

        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                val targetUri = videoUri ?: file?.let { Uri.fromFile(it) }
                if (targetUri != null) {
                    setMediaItem(MediaItem.fromUri(targetUri))
                    prepare()
                    if (currentPosMs > 0L) seekTo(currentPosMs)
                    playWhenReady = true
                }
            }
    }

    DisposableEffect(exoPlayer) {
        onPlayerCreated(exoPlayer)
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                val win = (context as? AppCompatActivity)?.window ?: return
                if (playing) win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    resolutionLabel = "${videoSize.width}×${videoSize.height}"
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && autoPlayNext && playlistFiles.isNotEmpty()) {
                    val idx = playlistFiles.indexOfFirst { it.absolutePath == filePath }
                    if (idx >= 0 && idx + 1 < playlistFiles.size) {
                        autoplayCountdown = playlistFiles[idx + 1] to 5
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!useSoftwareDecoder) {
                    currentPosMs = exoPlayer.currentPosition.coerceAtLeast(currentPosMs)
                    useSoftwareDecoder = true
                    Toast.makeText(context, context.getString(R.string.player_sw_fallback), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, error.localizedMessage ?: context.getString(R.string.player_no_video), Toast.LENGTH_LONG).show()
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(speed, temp2x) {
        exoPlayer.playbackParameters = PlaybackParameters(if (temp2x) 2.0f else speed)
    }

    // Countdown for Auto-Play Next
    LaunchedEffect(autoplayCountdown?.first?.absolutePath) {
        val target = autoplayCountdown ?: return@LaunchedEffect
        var left = target.second
        while (left > 0) {
            delay(1000L)
            left--
            autoplayCountdown = target.first to left
        }
        autoplayCountdown = null
        onSwitchVideo(target.first)
    }

    // Live playback, battery, and download telemetry loop
    LaunchedEffect(exoPlayer, taskId) {
        var lastSave = 0L
        var lastBatCheck = 0L
        while (true) {
            currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val exoDur = exoPlayer.duration
            val effectiveDur = when {
                knownDurationMs > 0L -> maxOf(knownDurationMs, if (exoDur != C.TIME_UNSET) exoDur else 0L)
                exoDur != C.TIME_UNSET -> exoDur
                else -> 0L
            }
            if (effectiveDur > 0L) playerDurationMs = effectiveDur
            val exoBufFrac = if (effectiveDur > 0L) (exoPlayer.bufferedPosition.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f) else 0f

            if (taskId > 0L) {
                val live = app.progressBus.get(taskId)
                if (live != null && live.totalBytes > 0L) {
                    val f = (live.downloadedBytes.toFloat() / live.totalBytes.toFloat()).coerceIn(0f, 1f)
                    bufferedFraction = if (isLive) f else maxOf(f, exoBufFrac)
                    dlPercent = (f * 100).toInt()
                    dlSpeedBps = live.speedBytesPerSec
                    if (live.totalSegments > 0 && effectiveDur > 0L) {
                        val approxSeg = ((currentPosMs.toDouble() / effectiveDur) * live.totalSegments).toInt().coerceIn(0, live.totalSegments - 1)
                        app.orchestrator.setWatchPrioritySegment(taskId, approxSeg)
                    }
                } else {
                    val t = withContext(Dispatchers.IO) { app.database.qdmDao().getTask(taskId) }
                    if (t != null) {
                        dlSpeedBps = t.speedBytesPerSec
                        val f = if (t.statusEnum == DownloadStatus.COMPLETED) 1f else if (t.totalBytes > 0L) (t.downloadedBytes.toFloat() / t.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                        bufferedFraction = if (isLive) f else maxOf(f, exoBufFrac)
                        dlPercent = (f * 100).toInt()
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastSave >= 4_000L && currentPosMs > 0L) {
                    lastSave = now
                    withContext(Dispatchers.IO) { runCatching { app.database.qdmDao().updatePlaybackPosition(taskId, currentPosMs) } }
                }
            } else {
                bufferedFraction = exoBufFrac
            }

            val now = System.currentTimeMillis()
            if (now - lastBatCheck >= 5_000L) {
                lastBatCheck = now
                val bat = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lvl = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scl = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
                if (lvl >= 0) batteryPct = (lvl * 100) / scl
                val st = bat?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                batteryCharging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
            delay(250L)
        }
    }

    LaunchedEffect(gestureLabel) {
        if (gestureLabel != null && !temp2x) {
            delay(900L)
            gestureLabel = null
        }
    }

    val activeSubtitle = remember(externalCues, currentPosMs, subtitleSyncMs) {
        SubtitleParser.findActiveCue(externalCues, currentPosMs, subtitleSyncMs)
    }

    val aspectLabel = when (aspectMode) {
        0 -> stringResource(R.string.player_aspect_fit)
        1 -> stringResource(R.string.player_aspect_fill)
        2 -> stringResource(R.string.player_aspect_zoom)
        else -> stringResource(R.string.player_aspect_16_9)
    }

    Box(Modifier.fillMaxSize().background(PlayerBlueprintTokens.BgObsidian)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    player = exoPlayer
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    playerViewRef = this
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
                view.resizeMode = when (aspectMode) {
                    1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    3 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Gestures Layer (Persistent tap toggle, right Vol 0-200%, left Brightness 20-100%, double-tap ±10s, long-press 2×)
        if (!isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(screenLocked, playerDurationMs) {
                        detectTapGestures(
                            onTap = {
                                if (showSettingsDrawer || showExplorerDrawer) {
                                    showSettingsDrawer = false
                                    showExplorerDrawer = false
                                } else if (!screenLocked) {
                                    controlsVisible = !controlsVisible
                                }
                            },
                            onDoubleTap = { offset ->
                                if (screenLocked) return@detectTapGestures
                                val w = size.width.toFloat()
                                when {
                                    offset.x < w * 0.35f -> {
                                        exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                        gestureLabel = "-10s"
                                    }
                                    offset.x > w * 0.65f -> {
                                        val target = exoPlayer.currentPosition + 10_000L
                                        val maxAllowed = if (isLive && playerDurationMs > 0L) (playerDurationMs * bufferedFraction).toLong() else Long.MAX_VALUE
                                        exoPlayer.seekTo(minOf(target, maxAllowed).coerceAtLeast(0L))
                                        gestureLabel = "+10s"
                                    }
                                    else -> if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                }
                            },
                            onLongPress = {
                                if (!screenLocked) {
                                    temp2x = true
                                    gestureLabel = "2× Speed"
                                }
                            },
                            onPress = {
                                tryAwaitRelease()
                                if (temp2x) {
                                    temp2x = false
                                    gestureLabel = null
                                }
                            }
                        )
                    }
                    .pointerInput(screenLocked) {
                        if (screenLocked) return@pointerInput
                        detectVerticalDragGestures { change, dragAmount ->
                            val isLeft = change.position.x < size.width / 2f
                            val delta = -dragAmount / size.height.coerceAtLeast(1)
                            if (isLeft) {
                                brightness = (brightness + delta).coerceIn(0.20f, 1.0f)
                                (context as? AppCompatActivity)?.window?.attributes =
                                    (context as? AppCompatActivity)?.window?.attributes?.apply { screenBrightness = brightness }
                                gestureLabel = "${context.getString(R.string.player_brightness_label)} ${(brightness * 100).toInt()}%"
                            } else {
                                val nextVol = (dspConfig.volumeBoostPct + (delta * 180f).toInt()).coerceIn(0, 200)
                                dspConfig = dspConfig.copy(volumeBoostPct = nextVol)
                                gestureLabel = "${context.getString(R.string.player_volume_label)} $nextVol%"
                            }
                        }
                    }
                    .pointerInput(screenLocked, playerDurationMs, bufferedFraction) {
                        if (screenLocked) return@pointerInput
                        detectHorizontalDragGestures { _, dragAmount ->
                            if (playerDurationMs <= 0L) return@detectHorizontalDragGestures
                            val deltaMs = (dragAmount * 120f).toLong()
                            val maxReady = if (isLive) (playerDurationMs * bufferedFraction).toLong() else playerDurationMs
                            val next = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, maxReady.coerceAtLeast(0L))
                            exoPlayer.seekTo(next)
                            gestureLabel = FormatUtils.formatDurationMs(next)
                        }
                    }
            )
        }

        // Subtitle Overlay
        if (activeSubtitle != null && !isInPip) {
            CompositionLocalProvider(LocalLayoutDirection provides if (subtitleRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = if (controlsVisible && !screenLocked) 128.dp else 28.dp)
                        .background(Color.Black.copy(alpha = subtitleBgOpacity), RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = activeSubtitle.text,
                        color = Color.White,
                        fontSize = subtitleSizeSp.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        // Gesture / 2× Speed Pill
        AnimatedVisibility(
            visible = gestureLabel != null && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (temp2x) Alignment.TopCenter else Alignment.Center)
                .padding(top = if (temp2x) 74.dp else 0.dp, bottom = if (temp2x) 0.dp else 100.dp)
        ) {
            GlassPillContainer(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    text = gestureLabel.orEmpty(),
                    color = if (temp2x) PlayerBlueprintTokens.AccentEmerald else Color.White,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // Auto-Play Next Countdown Overlay
        autoplayCountdown?.let { (nextFile, left) ->
            AutoPlayNextBanner(
                nextName = nextFile.name,
                secondsLeft = left,
                onPlayNow = {
                    autoplayCountdown = null
                    onSwitchVideo(nextFile)
                },
                onCancel = { autoplayCountdown = null },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 128.dp)
            )
        }

        // Floating-Pill Soft Liquid Glass HUD
        if (!isInPip) {
            if (screenLocked) {
                Box(Modifier.align(Alignment.CenterStart).statusBarsPadding().padding(20.dp)) {
                    GlassPillContainer {
                        IconButton(
                            onClick = { screenLocked = false; controlsVisible = true },
                            modifier = Modifier.testTag("player_unlock_button")
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = stringResource(R.string.player_unlocked), tint = PlayerBlueprintTokens.AccentEmerald)
                        }
                    }
                }
            } else {
                AnimatedVisibility(visible = controlsVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        // Top Bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Top-Left Pill
                            GlassPillContainer(modifier = Modifier.weight(1f, fill = false)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(end = 10.dp)
                                ) {
                                    IconButton(onClick = onBack, modifier = Modifier.testTag("player_back_button")) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = Color.White)
                                    }
                                    QdmBrandBadge()
                                    Text(
                                        text = title,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isLive) {
                                        LiveDownloadBadge(dlPercent, dlSpeedBps) {}
                                    }
                                    NetworkModePill(isHotspot)
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            // Top-Right Pill: Battery, Cast ANY Video, Explorer, CC, Settings
                            GlassPillContainer {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                ) {
                                    BatteryStatusPill(batteryPct, batteryCharging)
                                    IconButton(onClick = onCastToLaptop, modifier = Modifier.testTag("player_cast_button")) {
                                        Icon(Icons.Default.Cast, contentDescription = stringResource(R.string.action_stream_laptop), tint = PlayerBlueprintTokens.AccentEmerald)
                                    }
                                    IconButton(onClick = { showExplorerDrawer = true; showSettingsDrawer = false }, modifier = Modifier.testTag("player_explorer_button")) {
                                        Icon(Icons.Default.FolderOpen, contentDescription = "Explorer", tint = Color.White)
                                    }
                                    IconButton(onClick = { showSettingsDrawer = true; showExplorerDrawer = false }, modifier = Modifier.testTag("player_cc_button")) {
                                        Icon(Icons.Default.ClosedCaption, contentDescription = stringResource(R.string.player_menu_subtitles), tint = Color.White)
                                    }
                                    IconButton(onClick = { showSettingsDrawer = true; showExplorerDrawer = false }, modifier = Modifier.testTag("player_settings_button")) {
                                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.player_pro_settings), tint = Color.White)
                                    }
                                }
                            }
                        }

                        // Center Cluster (-10s, 74dp glowing Play/Pause, +10s)
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(26.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GlassPillContainer {
                                IconButton(
                                    onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) },
                                    modifier = Modifier.size(56.dp).testTag("player_rewind_10")
                                ) {
                                    Icon(Icons.Default.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                                }
                            }
                            IconButton(
                                onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                modifier = Modifier
                                    .size(74.dp)
                                    .clip(CircleShape)
                                    .background(PlayerBlueprintTokens.PlayGradient)
                                    .testTag("player_play_pause")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = PlayerBlueprintTokens.BgObsidian,
                                    modifier = Modifier.size(38.dp)
                                )
                            }
                            GlassPillContainer {
                                IconButton(
                                    onClick = {
                                        val target = exoPlayer.currentPosition + 10_000L
                                        val clamp = if (isLive && playerDurationMs > 0L) minOf(target, (playerDurationMs * bufferedFraction).toLong()) else target
                                        exoPlayer.seekTo(clamp.coerceAtLeast(0L))
                                    },
                                    modifier = Modifier.size(56.dp).testTag("player_forward_10")
                                ) {
                                    Icon(Icons.Default.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(28.dp))
                                }
                            }
                        }

                        // Bottom Seek Strip + Floating Pills
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DualTrackSeekStrip(
                                currentPosMs = currentPosMs,
                                durationMs = playerDurationMs,
                                bufferedFraction = bufferedFraction,
                                onSeek = { target ->
                                    val maxAllowed = if (isLive && playerDurationMs > 0L) (playerDurationMs * bufferedFraction).toLong() else target
                                    val clamped = minOf(target, maxAllowed).coerceAtLeast(0L)
                                    currentPosMs = clamped
                                    exoPlayer.seekTo(clamped)
                                }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Bottom-Left Pill: Screenshot PNG ONLY
                                GlassPillContainer {
                                    IconButton(
                                        onClick = { captureScreenshot(context, playerViewRef, title) },
                                        modifier = Modifier.testTag("player_screenshot_button")
                                    ) {
                                        Icon(Icons.Default.Screenshot, contentDescription = stringResource(R.string.player_screenshot_saved), tint = Color.White)
                                    }
                                }
                                // Bottom-Right Pill: Aspect, Speed, Boost, PiP, Rotate, Lock
                                GlassPillContainer {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                                        TextButton(onClick = { aspectMode = (aspectMode + 1) % 4 }, modifier = Modifier.testTag("player_aspect_button")) {
                                            Icon(Icons.Default.AspectRatio, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(aspectLabel, color = Color.White, fontSize = 11.sp)
                                        }
                                        TextButton(
                                            onClick = {
                                                speed = when (speed) {
                                                    0.5f -> 0.75f
                                                    0.75f -> 1.0f
                                                    1.0f -> 1.25f
                                                    1.25f -> 1.5f
                                                    1.5f -> 2.0f
                                                    else -> 0.5f
                                                }
                                            },
                                            modifier = Modifier.testTag("player_speed_button")
                                        ) {
                                            Text(String.format(Locale.US, "%.2gx", speed), color = PlayerBlueprintTokens.AccentEmerald, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        TextButton(
                                            onClick = {
                                                val next = when {
                                                    dspConfig.volumeBoostPct < 100 -> 100
                                                    dspConfig.volumeBoostPct < 150 -> 150
                                                    dspConfig.volumeBoostPct < 200 -> 200
                                                    else -> 100
                                                }
                                                dspConfig = dspConfig.copy(volumeBoostPct = next)
                                            },
                                            modifier = Modifier.testTag("player_boost_button")
                                        ) {
                                            Text("${dspConfig.volumeBoostPct}%", color = if (dspConfig.volumeBoostPct > 100) PlayerBlueprintTokens.AccentAmber else Color.White, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                                        }
                                        IconButton(onClick = onEnterPip, modifier = Modifier.testTag("player_pip_button")) {
                                            Icon(Icons.Default.PictureInPictureAlt, contentDescription = "PiP", tint = Color.White, modifier = Modifier.size(19.dp))
                                        }
                                        IconButton(onClick = onCycleOrientation, modifier = Modifier.testTag("player_rotate_button")) {
                                            Icon(Icons.Default.ScreenRotation, contentDescription = "Rotate", tint = Color.White, modifier = Modifier.size(19.dp))
                                        }
                                        IconButton(onClick = { screenLocked = true; controlsVisible = false }, modifier = Modifier.testTag("player_lock_button")) {
                                            Icon(Icons.Default.LockOpen, contentDescription = stringResource(R.string.player_locked), tint = Color.White, modifier = Modifier.size(19.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pro Settings Drawer
        if (showSettingsDrawer && !isInPip) {
            ProSettingsDrawer(
                resolutionLabel = resolutionLabel,
                isPlaying = isPlaying,
                bufferedFraction = bufferedFraction,
                decoderLabel = if (useSoftwareDecoder) "Software Fallback • DSP" else "Hardware MediaCodec • DSP",
                dspConfig = dspConfig,
                onDspConfigChange = { dspConfig = it },
                onJumpToTimeMs = { ms -> exoPlayer.seekTo(ms.coerceIn(0L, playerDurationMs.coerceAtLeast(ms))) },
                subtitleLabel = subtitleLabel,
                subtitleSizeSp = subtitleSizeSp,
                onSubtitleSizeChange = { subtitleSizeSp = it },
                subtitleBgOpacity = subtitleBgOpacity,
                onSubtitleOpacityChange = { subtitleBgOpacity = it },
                subtitleRtl = subtitleRtl,
                onToggleSubtitleRtl = { subtitleRtl = !subtitleRtl },
                subtitleSyncMs = subtitleSyncMs,
                onSubtitleSyncChange = { subtitleSyncMs = it },
                onLoadSubtitle = { subPickerLauncher.launch(arrayOf("*/*")) },
                onClearSubtitle = {
                    externalCues = emptyList()
                    subtitleLabel = "No subtitle loaded"
                },
                speed = speed,
                onSpeedChange = { speed = it },
                autoPlayNext = autoPlayNext,
                onToggleAutoPlayNext = { autoPlayNext = !autoPlayNext },
                onOpenExternal = onOpenExternal,
                onClose = { showSettingsDrawer = false },
                modifier = Modifier.align(Alignment.CenterEnd).statusBarsPadding().navigationBarsPadding()
            )
        }

        // File Explorer Drawer
        if (showExplorerDrawer && !isInPip) {
            FileExplorerDrawer(
                rootDir = qdmRoot,
                currentDir = explorerDir,
                activeFilePath = filePath,
                onNavigateDir = { explorerDir = it },
                onSelectVideo = { file, list ->
                    playlistFiles = list
                    showExplorerDrawer = false
                    onSwitchVideo(file)
                },
                onClose = { showExplorerDrawer = false },
                modifier = Modifier.align(Alignment.CenterEnd).statusBarsPadding().navigationBarsPadding()
            )
        }
    }
}

private fun captureScreenshot(context: Context, playerView: PlayerView?, title: String) {
    val surfaceView = playerView?.videoSurfaceView as? SurfaceView
    if (surfaceView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N || surfaceView.width <= 0 || surfaceView.height <= 0) {
        Toast.makeText(context, context.getString(R.string.player_screenshot_failed), Toast.LENGTH_SHORT).show()
        return
    }
    val bitmap = Bitmap.createBitmap(surfaceView.width, surfaceView.height, Bitmap.Config.ARGB_8888)
    PixelCopy.request(
        surfaceView,
        bitmap,
        { copyResult ->
            if (copyResult == PixelCopy.SUCCESS) {
                runCatching {
                    val dir = StorageRouter.getScreenshotsDir()
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val cleanTitle = StorageRouter.sanitizeFileName(title).take(40)
                    val out = File(dir, "QDM_${cleanTitle}_$stamp.png")
                    FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    StorageRouter.scanMediaFile(context, out)
                    Toast.makeText(context, context.getString(R.string.player_screenshot_saved), Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, context.getString(R.string.player_screenshot_failed), Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(context, context.getString(R.string.player_screenshot_failed), Toast.LENGTH_SHORT).show()
            }
        },
        Handler(Looper.getMainLooper())
    )
}
