package com.qdm.downloadmanager.android.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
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
import com.qdm.downloadmanager.android.ui.theme.ElectricBlue
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.GlassPillBorder
import com.qdm.downloadmanager.android.ui.theme.GlassPillFill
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
                val builder = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                enterPictureInPictureMode(builder.build())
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
            isLive: Boolean
        ) {
            val intent = Intent(context, VideoPlayerActivity::class.java).apply {
                putExtra(EXTRA_TASK_ID, taskId)
                putExtra(EXTRA_FILE_PATH, filePath)
                putExtra(EXTRA_TITLE, title)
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
    onBack: () -> Unit,
    onEnterPip: () -> Unit,
    onCastToLaptop: () -> Unit,
    onOpenExternal: () -> Unit,
    onCycleOrientation: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as QdmApp
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val audioManager = remember { context.getSystemService(AudioManager::class.java) }

    var useSoftwareDecoder by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var screenLocked by remember { mutableStateOf(false) }
    var liveBadgeExpanded by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var currentPosMs by remember { mutableLongStateOf(startPositionMs) }
    var playerDurationMs by remember { mutableLongStateOf(knownDurationMs) }
    var downloadedFraction by remember { mutableFloatStateOf(if (isLive) 0.05f else 1f) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var temp2x by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableIntStateOf(0) } // 0=Fit, 1=Fill, 2=Zoom, 3=16:9
    var showMenu by remember { mutableStateOf(false) }
    var showMediaInfo by remember { mutableStateOf(false) }
    var showCcDialog by remember { mutableStateOf(false) }
    var volumeBoostPct by remember { mutableIntStateOf(100) }
    var burnedInAutoScale by remember { mutableStateOf(true) }
    var subtitleSyncMs by remember { mutableLongStateOf(0L) }
    var externalCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var sleepMinutes by remember { mutableIntStateOf(0) }
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    // Gesture overlay HUD
    var gestureLabel by remember { mutableStateOf<String?>(null) }
    var gestureProgress by remember { mutableFloatStateOf(0f) }
    var brightness by remember { mutableFloatStateOf(0.75f) }

    // Load full player defaults from QdmSettings
    LaunchedEffect(Unit) {
        val prefs = app.preferences.settingsFlow.first()
        burnedInAutoScale = prefs.burnedInAutoScale
        speed = prefs.defaultPlaybackSpeed
        volumeBoostPct = prefs.defaultVolumeBoost
        aspectMode = prefs.defaultAspectRatio
        if (!prefs.autoResumePlayback) {
            currentPosMs = 0L
        }
    }

    val subPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching
                    val text = SubtitleParser.decodeBytes(bytes)
                    val parsed = SubtitleParser.parse(text)
                    withContext(Dispatchers.Main) {
                        externalCues = parsed
                        Toast.makeText(context, "Loaded ${parsed.size} subtitles", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    // Build ExoPlayer with HW-first and automatic SW fallback at exact position
    val exoPlayer = remember(useSoftwareDecoder, videoUri, filePath) {
        val renderersFactory = DefaultRenderersFactory(context).apply {
            setExtensionRendererMode(
                if (useSoftwareDecoder) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            )
            setEnableDecoderFallback(true)
        }
        val file = filePath.takeIf { it.isNotBlank() }?.let { File(it) }
        val mediaSourceFactory = if (taskId > 0L && file != null && isLive) {
            val factory = DataSource.Factory { GrowingDownloadDataSource(file, taskId, app.database.qdmDao()) }
            ProgressiveMediaSource.Factory(factory)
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

    // LoudnessEnhancer for 100%-200% boost
    val loudnessEnhancer = remember(exoPlayer) {
        runCatching { LoudnessEnhancer(exoPlayer.audioSessionId) }.getOrNull()
    }
    LaunchedEffect(volumeBoostPct, loudnessEnhancer) {
        runCatching {
            val gainMb = ((volumeBoostPct - 100) * 18).coerceIn(0, 1800)
            loudnessEnhancer?.setTargetGain(gainMb)
            loudnessEnhancer?.enabled = volumeBoostPct > 100
        }
    }

    DisposableEffect(exoPlayer) {
        onPlayerCreated(exoPlayer)
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                val window = (context as? AppCompatActivity)?.window ?: return
                if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
            runCatching { loudnessEnhancer?.release() }
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Update speed (normal or temp 2x long-press)
    LaunchedEffect(speed, temp2x) {
        exoPlayer.playbackParameters = PlaybackParameters(if (temp2x) 2.0f else speed)
    }

    // Sleep timer countdown
    LaunchedEffect(sleepMinutes) {
        if (sleepMinutes > 0) {
            delay(sleepMinutes * 60_000L)
            exoPlayer.pause()
            sleepMinutes = 0
        }
    }

    // Progress + live growing buffer + Adaptive Watch-Priority Segment sync
    LaunchedEffect(exoPlayer, taskId) {
        var lastSave = 0L
        while (true) {
            currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val exoDur = exoPlayer.duration
            val effectiveDur = when {
                knownDurationMs > 0L -> maxOf(knownDurationMs, if (exoDur != C.TIME_UNSET) exoDur else 0L)
                exoDur != C.TIME_UNSET -> exoDur
                else -> 0L
            }
            if (effectiveDur > 0L) playerDurationMs = effectiveDur

            if (taskId > 0L) {
                val live = app.progressBus.get(taskId)
                if (live != null && live.totalBytes > 0L) {
                    downloadedFraction = (live.downloadedBytes.toFloat() / live.totalBytes.toFloat()).coerceIn(0f, 1f)
                    if (live.totalSegments > 0 && effectiveDur > 0L) {
                        val approxSeg = ((currentPosMs.toDouble() / effectiveDur) * live.totalSegments).toInt()
                            .coerceIn(0, live.totalSegments - 1)
                        app.orchestrator.setWatchPrioritySegment(taskId, approxSeg)
                    }
                } else {
                    val task = withContext(Dispatchers.IO) { app.database.qdmDao().getTask(taskId) }
                    if (task != null) {
                        downloadedFraction = if (task.statusEnum == DownloadStatus.COMPLETED) 1f
                        else if (task.totalBytes > 0L) (task.downloadedBytes.toFloat() / task.totalBytes).coerceIn(0f, 1f)
                        else 0.1f
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastSave >= 4_000L && currentPosMs > 0L) {
                    lastSave = now
                    withContext(Dispatchers.IO) {
                        runCatching { app.database.qdmDao().updatePlaybackPosition(taskId, currentPosMs) }
                    }
                }
            }
            delay(250L)
        }
    }

    // Clear gesture HUD
    LaunchedEffect(gestureLabel) {
        if (gestureLabel != null && !temp2x) {
            delay(900L)
            gestureLabel = null
        }
    }

    // Smooth ~200ms subtitle protection lift above bottom bar
    val subBottomPadding by animateDpAsState(
        targetValue = if (controlsVisible && !isInPip && !screenLocked) {
            with(density) { bottomBarHeightPx.toDp() } + 16.dp
        } else 22.dp,
        animationSpec = tween(durationMillis = 200),
        label = "subtitle_lift"
    )

    // Gentle top-anchor scale for burned-in subtitles when controls are visible
    val videoScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (burnedInAutoScale && controlsVisible && !isInPip && !screenLocked) 0.89f else 1f,
        animationSpec = tween(durationMillis = 200),
        label = "burned_in_scale"
    )

    val activeSubtitle = remember(externalCues, currentPosMs, subtitleSyncMs) {
        SubtitleParser.findActiveCue(externalCues, currentPosMs, subtitleSyncMs)
    }

    val aspectLabel = when (aspectMode) {
        0 -> stringResource(R.string.player_aspect_fit)
        1 -> stringResource(R.string.player_aspect_fill)
        2 -> stringResource(R.string.player_aspect_zoom)
        else -> stringResource(R.string.player_aspect_16_9)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Video Surface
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
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = videoScale
                    scaleY = videoScale
                    transformOrigin = TransformOrigin(0.5f, 0.08f)
                }
        )

        // Full MX Player Gestures Layer
        if (!isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(screenLocked, playerDurationMs) {
                        detectTapGestures(
                            onTap = {
                                if (!screenLocked) controlsVisible = !controlsVisible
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
                                        val clamp = if (playerDurationMs > 0L) minOf(target, (playerDurationMs * downloadedFraction).toLong()) else target
                                        exoPlayer.seekTo(clamp.coerceAtLeast(0L))
                                        gestureLabel = "+10s"
                                    }
                                    else -> {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    }
                                }
                            },
                            onLongPress = {
                                if (!screenLocked) {
                                    temp2x = true
                                    gestureLabel = context.getString(R.string.player_speed_2x)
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
                                brightness = (brightness + delta).coerceIn(0.05f, 1.0f)
                                (context as? AppCompatActivity)?.window?.attributes =
                                    (context as? AppCompatActivity)?.window?.attributes?.apply {
                                        screenBrightness = brightness
                                    }
                                gestureProgress = brightness
                                gestureLabel = "${context.getString(R.string.player_brightness_label)} ${(brightness * 100).toInt()}%"
                            } else if (audioManager != null) {
                                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                val step = if (delta > 0) 1 else -1
                                if (kotlin.math.abs(dragAmount) > 14f) {
                                    val next = (cur + step).coerceIn(0, maxVol)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                    gestureProgress = next.toFloat() / maxVol.coerceAtLeast(1)
                                    gestureLabel = "${context.getString(R.string.player_volume_label)} ${(gestureProgress * 100).toInt()}%"
                                }
                            }
                        }
                    }
                    .pointerInput(screenLocked, playerDurationMs, downloadedFraction) {
                        if (screenLocked) return@pointerInput
                        detectHorizontalDragGestures { _, dragAmount ->
                            if (playerDurationMs <= 0L) return@detectHorizontalDragGestures
                            val seekDeltaMs = (dragAmount * 120f).toLong()
                            val maxReady = if (isLive) (playerDurationMs * downloadedFraction).toLong() else playerDurationMs
                            val next = (exoPlayer.currentPosition + seekDeltaMs).coerceIn(0L, maxReady.coerceAtLeast(0L))
                            exoPlayer.seekTo(next)
                            gestureLabel = FormatUtils.formatDurationMs(next)
                        }
                    }
            )
        }

        // External / Arabic RTL Subtitle Overlay with ~200ms protected lift
        if (activeSubtitle != null && !isInPip) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = subBottomPadding)
                        .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = activeSubtitle.text,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        lineHeight = 24.sp
                    )
                }
            }
        }

        // Gesture Feedback Pill
        AnimatedVisibility(
            visible = gestureLabel != null && !isInPip,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.Center).padding(bottom = 110.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .background(GlassPillFill, CircleShape)
                    .border(1.dp, GlassPillBorder, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = if (gestureLabel?.contains("Brightness") == true || gestureLabel?.contains("السطوع") == true) {
                        Icons.Default.BrightnessHigh
                    } else Icons.Default.VolumeUp,
                    contentDescription = null,
                    tint = EmeraldPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = gestureLabel.orEmpty(),
                    color = Color.White,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Floating-Pill Minimal UI
        if (!isInPip) {
            if (screenLocked) {
                // Only Unlock Pill
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .statusBarsPadding()
                        .padding(20.dp)
                ) {
                    IconButton(
                        onClick = { screenLocked = false; controlsVisible = true },
                        modifier = Modifier
                            .background(GlassPillFill, CircleShape)
                            .border(1.dp, GlassPillBorder, CircleShape)
                            .testTag("player_unlock_button")
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = stringResource(R.string.player_unlocked), tint = EmeraldPrimary)
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = controlsVisible,
                    enter = fadeIn(spring()),
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Top Row Floating Pills
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Top-left compact pill: Back + single-line title + collapsible live badge
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .background(GlassPillFill, CircleShape)
                                    .border(1.dp, GlassPillBorder, CircleShape)
                                    .padding(end = 12.dp)
                            ) {
                                IconButton(
                                    onClick = onBack,
                                    modifier = Modifier.testTag("player_back_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = Color.White)
                                }
                                Text(
                                    text = title,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isLive) {
                                    Spacer(Modifier.width(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(ElectricBlue)
                                            .clickable { liveBadgeExpanded = !liveBadgeExpanded }
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Box(
                                            Modifier
                                                .size(6.dp)
                                                .background(EmeraldPrimary, CircleShape)
                                        )
                                        if (liveBadgeExpanded) {
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                text = stringResource(R.string.player_live_badge),
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.width(12.dp))

                            // Top-right floating pill: Cast, CC, ⋮ Menu
                            Box {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .background(GlassPillFill, CircleShape)
                                        .border(1.dp, GlassPillBorder, CircleShape)
                                ) {
                                    IconButton(
                                        onClick = onCastToLaptop,
                                        modifier = Modifier.testTag("player_cast_button")
                                    ) {
                                        Icon(Icons.Default.Cast, contentDescription = stringResource(R.string.action_stream_laptop), tint = EmeraldPrimary)
                                    }
                                    IconButton(
                                        onClick = { showCcDialog = true },
                                        modifier = Modifier.testTag("player_cc_button")
                                    ) {
                                        Icon(Icons.Default.ClosedCaption, contentDescription = stringResource(R.string.player_menu_subtitles), tint = Color.White)
                                    }
                                    IconButton(
                                        onClick = { showMenu = true },
                                        modifier = Modifier.testTag("player_menu_button")
                                    ) {
                                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.action_more), tint = Color.White)
                                    }
                                }

                                DropdownMenu(
                                    expanded = showMenu,
                                    onDismissRequest = { showMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("${stringResource(R.string.player_menu_subtitle_sync)}: ${String.format(Locale.US, "%+.1fs", subtitleSyncMs / 1000f)}") },
                                        onClick = { subtitleSyncMs += 500L }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("${stringResource(R.string.player_menu_subtitle_sync)} -0.5s") },
                                        onClick = { subtitleSyncMs -= 500L }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("${stringResource(R.string.player_menu_volume_boost)}: $volumeBoostPct%") },
                                        onClick = {
                                            volumeBoostPct = when (volumeBoostPct) {
                                                100 -> 130
                                                130 -> 160
                                                160 -> 200
                                                else -> 100
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                "${stringResource(R.string.player_menu_sleep_timer)}: " +
                                                    if (sleepMinutes == 0) stringResource(R.string.player_sleep_off)
                                                    else stringResource(R.string.player_sleep_minutes, sleepMinutes)
                                            )
                                        },
                                        onClick = {
                                            sleepMinutes = when (sleepMinutes) {
                                                0 -> 15
                                                15 -> 30
                                                30 -> 60
                                                else -> 0
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(stringResource(R.string.player_menu_burned_in_scale))
                                                Switch(
                                                    checked = burnedInAutoScale,
                                                    onCheckedChange = {
                                                        burnedInAutoScale = it
                                                        scope.launch { app.preferences.update { s -> s.copy(burnedInAutoScale = it) } }
                                                    }
                                                )
                                            }
                                        },
                                        onClick = {
                                            burnedInAutoScale = !burnedInAutoScale
                                            scope.launch { app.preferences.update { s -> s.copy(burnedInAutoScale = burnedInAutoScale) } }
                                        }
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.player_menu_open_external)) },
                                        onClick = { showMenu = false; onOpenExternal() }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.player_menu_media_info)) },
                                        onClick = { showMenu = false; showMediaInfo = true }
                                    )
                                }
                            }
                        }

                        // Center Translucent -10s / Play-Pause / +10s
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) },
                                modifier = Modifier
                                    .size(56.dp)
                                    .background(GlassPillFill, CircleShape)
                                    .border(1.dp, GlassPillBorder, CircleShape)
                                    .testTag("player_rewind_10")
                            ) {
                                Icon(Icons.Default.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                            IconButton(
                                onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                modifier = Modifier
                                    .size(72.dp)
                                    .background(EmeraldPrimary.copy(alpha = 0.88f), CircleShape)
                                    .testTag("player_play_pause")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color(0xFF042218),
                                    modifier = Modifier.size(38.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    val next = exoPlayer.currentPosition + 10_000L
                                    val clamp = if (isLive && playerDurationMs > 0L) minOf(next, (playerDurationMs * downloadedFraction).toLong()) else next
                                    exoPlayer.seekTo(clamp.coerceAtLeast(0L))
                                },
                                modifier = Modifier
                                    .size(56.dp)
                                    .background(GlassPillFill, CircleShape)
                                    .border(1.dp, GlassPillBorder, CircleShape)
                                    .testTag("player_forward_10")
                            ) {
                                Icon(Icons.Default.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }

                        // Bottom Area: MovieBox-style Seek Bar + Floating Bottom Pills
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .onSizeChanged { bottomBarHeightPx = it.height }
                        ) {
                            // Seek bar with translucent live downloaded buffer bar behind active track (LTR isolated)
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(GlassPillFill, CircleShape)
                                        .border(1.dp, GlassPillBorder, CircleShape)
                                        .padding(horizontal = 14.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = FormatUtils.formatDurationMs(currentPosMs),
                                        color = Color.White,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        // Live downloaded buffer bar behind seek slider
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .background(Color.White.copy(alpha = 0.16f), CircleShape)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(downloadedFraction.coerceIn(0f, 1f))
                                                .height(4.dp)
                                                .background(EmeraldPrimary.copy(alpha = 0.42f), CircleShape)
                                        )
                                        val dur = playerDurationMs.coerceAtLeast(1L)
                                        Slider(
                                            value = (currentPosMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f),
                                            onValueChange = { frac ->
                                                val maxAllowed = if (isLive) downloadedFraction.coerceAtLeast(0.01f) else 1f
                                                val clamped = frac.coerceIn(0f, maxAllowed)
                                                currentPosMs = (clamped * dur).toLong()
                                                exoPlayer.seekTo(currentPosMs)
                                            },
                                            colors = SliderDefaults.colors(
                                                thumbColor = EmeraldPrimary,
                                                activeTrackColor = EmeraldPrimary,
                                                inactiveTrackColor = Color.Transparent
                                            ),
                                            modifier = Modifier.testTag("player_seek_bar")
                                        )
                                    }
                                    Text(
                                        text = FormatUtils.formatDurationMs(playerDurationMs),
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Bottom-left pill: Screenshot ONLY (no GIF button!)
                                Row(
                                    modifier = Modifier
                                        .background(GlassPillFill, CircleShape)
                                        .border(1.dp, GlassPillBorder, CircleShape)
                                ) {
                                    IconButton(
                                        onClick = {
                                            captureScreenshot(context, playerViewRef, title)
                                        },
                                        modifier = Modifier.testTag("player_screenshot_button")
                                    ) {
                                        Icon(
                                            Icons.Default.Screenshot,
                                            contentDescription = stringResource(R.string.player_screenshot_saved),
                                            tint = Color.White
                                        )
                                    }
                                }

                                // Bottom-right pill: Aspect Ratio, PiP, Speed, Rotation, Screen Lock
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .background(GlassPillFill, CircleShape)
                                        .border(1.dp, GlassPillBorder, CircleShape)
                                        .padding(horizontal = 4.dp)
                                ) {
                                    TextButton(
                                        onClick = { aspectMode = (aspectMode + 1) % 4 },
                                        modifier = Modifier.testTag("player_aspect_button")
                                    ) {
                                        Icon(Icons.Default.AspectRatio, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(aspectLabel, color = Color.White, fontSize = 11.sp)
                                    }
                                    IconButton(
                                        onClick = onEnterPip,
                                        modifier = Modifier.testTag("player_pip_button")
                                    ) {
                                        Icon(Icons.Default.PictureInPictureAlt, contentDescription = "PiP", tint = Color.White, modifier = Modifier.size(20.dp))
                                    }
                                    TextButton(
                                        onClick = {
                                            speed = when (speed) {
                                                0.75f -> 1.0f
                                                1.0f -> 1.25f
                                                1.25f -> 1.5f
                                                1.5f -> 2.0f
                                                else -> 0.75f
                                            }
                                        },
                                        modifier = Modifier.testTag("player_speed_button")
                                    ) {
                                        Text(
                                            text = "${String.format(Locale.US, "%.2gx", speed)}",
                                            color = EmeraldPrimary,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    IconButton(
                                        onClick = onCycleOrientation,
                                        modifier = Modifier.testTag("player_rotate_button")
                                    ) {
                                        Icon(Icons.Default.ScreenRotation, contentDescription = "Rotate", tint = Color.White, modifier = Modifier.size(20.dp))
                                    }
                                    IconButton(
                                        onClick = { screenLocked = true; controlsVisible = false },
                                        modifier = Modifier.testTag("player_lock_button")
                                    ) {
                                        Icon(Icons.Default.LockOpen, contentDescription = stringResource(R.string.player_locked), tint = Color.White, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCcDialog) {
        AlertDialog(
            onDismissRequest = { showCcDialog = false },
            title = { Text(stringResource(R.string.player_menu_subtitles)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            showCcDialog = false
                            subPickerLauncher.launch(arrayOf("*/*"))
                        }
                    ) {
                        Text(stringResource(R.string.player_menu_load_subtitle))
                    }
                    TextButton(
                        onClick = {
                            externalCues = emptyList()
                            showCcDialog = false
                        }
                    ) {
                        Text(stringResource(R.string.player_sub_off))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCcDialog = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
    }

    if (showMediaInfo) {
        AlertDialog(
            onDismissRequest = { showMediaInfo = false },
            title = { Text(stringResource(R.string.player_menu_media_info)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Title: $title", style = MaterialTheme.typography.bodySmall)
                    Text("Path: ${filePath.ifBlank { videoUri.toString() }}", style = MaterialTheme.typography.bodySmall)
                    Text("Decoder: ${if (useSoftwareDecoder) "Software Fallback" else "Hardware MediaCodec"}", style = MaterialTheme.typography.bodySmall)
                    Text("Duration: ${FormatUtils.formatDurationMs(playerDurationMs)}", style = MaterialTheme.typography.bodySmall)
                    Text("Buffer: ${(downloadedFraction * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showMediaInfo = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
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
