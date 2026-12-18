package com.qdm.downloadmanager.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.core.util.FormatUtils
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.model.DownloadKind
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.data.model.LiveProgress
import com.qdm.downloadmanager.android.ui.theme.AmberContainer
import com.qdm.downloadmanager.android.ui.theme.AmberWarn
import com.qdm.downloadmanager.android.ui.theme.CoralContainer
import com.qdm.downloadmanager.android.ui.theme.CoralError
import com.qdm.downloadmanager.android.ui.theme.EmeraldContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.GlassCardBorder
import com.qdm.downloadmanager.android.ui.theme.GlassCardFill
import com.qdm.downloadmanager.android.ui.theme.IndigoBright
import com.qdm.downloadmanager.android.ui.theme.IndigoContainer
import com.qdm.downloadmanager.android.ui.theme.IndigoPrimary
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.LocalLiquidGlass
import com.qdm.downloadmanager.android.ui.theme.ObsidianBorder
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurface
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHighest
import com.qdm.downloadmanager.android.ui.theme.TextMuted
import com.qdm.downloadmanager.android.ui.theme.TextSecondary
import com.qdm.downloadmanager.android.ui.theme.VioletBright
import com.qdm.downloadmanager.android.ui.theme.VioletContainer
import java.io.File
import java.util.Locale

@Composable
fun DownloadCard(
    task: DownloadTaskEntity,
    live: LiveProgress?,
    onCardClick: () -> Unit,
    onPlayPause: () -> Unit,
    onWatchNow: () -> Unit,
    onStreamToLaptop: () -> Unit,
    onRefreshLink: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glassOn = LocalLiquidGlass.current
    val status = live?.status ?: task.statusEnum
    val downloaded = live?.downloadedBytes ?: task.downloadedBytes
    val total = live?.totalBytes ?: task.totalBytes
    val isEstimated = live?.isEstimatedTotal ?: task.isEstimatedTotal

    // ZERO fake metrics: strictly require real downloaded bytes before displaying threads, speed, or ETA
    val isActuallyTransferring = downloaded > 0L && status == DownloadStatus.DOWNLOADING
    val speed = if (isActuallyTransferring) (live?.speedBytesPerSec ?: task.speedBytesPerSec).coerceAtLeast(0L) else 0L
    val eta = if (isActuallyTransferring && speed > 0L) (live?.etaSeconds ?: task.etaSeconds) else -1L
    val activeThreads = if (isActuallyTransferring) (live?.activeThreads ?: task.threads).coerceAtLeast(0) else 0
    val isConnecting = status == DownloadStatus.PROBING ||
        (status == DownloadStatus.QUEUED) ||
        (status == DownloadStatus.DOWNLOADING && downloaded <= 0L)

    val doneSegs = live?.completedSegments ?: task.completedSegments
    val totalSegs = live?.totalSegments ?: task.totalSegments
    val progress = FormatUtils.formatPercent(downloaded, total)

    val ext = task.targetContainer.uppercase(Locale.US)
    val isVideo = ext in setOf("MP4", "MKV", "MOV", "WEBM", "TS", "AVI", "M4V", "3GP") || task.kindEnum == DownloadKind.HLS_STREAM
    val hasPlayableBytes = isVideo && task.filePath.isNotBlank() && runCatching {
        val f = File(task.filePath)
        f.exists() && f.length() > 64 * 1024L
    }.getOrDefault(false)

    val (statusLabel, statusFg, statusBg) = when {
        status == DownloadStatus.PROBING || (status == DownloadStatus.DOWNLOADING && downloaded <= 0L) ->
            Triple(stringResource(R.string.status_connecting), IndigoBright, IndigoContainer)
        status == DownloadStatus.DOWNLOADING ->
            Triple(stringResource(R.string.status_downloading), EmeraldPrimary, EmeraldContainer)
        status == DownloadStatus.QUEUED ->
            Triple(stringResource(R.string.status_queued), IndigoBright, IndigoContainer)
        status == DownloadStatus.REMUXING ->
            Triple(stringResource(R.string.status_remuxing), AmberWarn, AmberContainer)
        status == DownloadStatus.PAUSED ->
            Triple(stringResource(R.string.status_paused), TextSecondary, ObsidianSurfaceHighest)
        status == DownloadStatus.COMPLETED ->
            Triple(stringResource(R.string.status_completed), EmeraldPrimary, EmeraldContainer)
        status == DownloadStatus.FAILED ->
            Triple(stringResource(R.string.status_failed), CoralError, CoralContainer)
        else ->
            Triple(stringResource(R.string.status_waiting_refresh), AmberWarn, AmberContainer)
    }

    val shape = RoundedCornerShape(20.dp)
    val cardBorder = if (glassOn) {
        Brush.linearGradient(listOf(GlassCardBorder, Color(0x18FFFFFF)))
    } else {
        Brush.linearGradient(listOf(ObsidianBorder, ObsidianBorder))
    }

    Card(
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = if (glassOn) GlassCardFill else ObsidianSurface),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, cardBorder, shape)
            .clip(shape)
            .clickable(onClick = onCardClick)
            .testTag("download_card_${task.id}")
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                textDirection = TextDirection.ContentOrLtr,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusBadge(statusLabel, statusFg, statusBg)
                            StatusBadge(ext, VioletBright, VioletContainer)
                            if (task.kindEnum == DownloadKind.HLS_STREAM) {
                                StatusBadge("HLS", EmeraldPrimary, EmeraldContainer)
                            } else if (task.kindEnum == DownloadKind.YTDLP_MEDIA) {
                                StatusBadge("YT", AmberWarn, AmberContainer)
                            }
                            if (activeThreads > 0) {
                                StatusBadge(
                                    stringResource(R.string.card_threads_active, activeThreads),
                                    IndigoBright,
                                    IndigoContainer
                                )
                            }
                        }
                    }

                    if (status != DownloadStatus.COMPLETED && status != DownloadStatus.REMUXING) {
                        IconButton(
                            onClick = {
                                if (status == DownloadStatus.WAITING_REFRESH) onRefreshLink()
                                else onPlayPause()
                            },
                            modifier = Modifier.testTag("download_toggle_${task.id}")
                        ) {
                            Icon(
                                imageVector = when {
                                    status == DownloadStatus.WAITING_REFRESH -> Icons.Default.Refresh
                                    status == DownloadStatus.FAILED -> Icons.Default.Refresh
                                    status.isActive -> Icons.Default.Pause
                                    else -> Icons.Default.PlayArrow
                                },
                                contentDescription = stringResource(
                                    when {
                                        status == DownloadStatus.FAILED -> R.string.action_retry
                                        status.isActive -> R.string.action_pause
                                        else -> R.string.action_resume
                                    }
                                ),
                                tint = when {
                                    status == DownloadStatus.FAILED -> CoralError
                                    status.isActive -> AmberWarn
                                    else -> EmeraldPrimary
                                }
                            )
                        }
                    }
                    IconButton(
                        onClick = onCardClick,
                        modifier = Modifier.testTag("download_more_${task.id}")
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.action_more),
                            tint = TextSecondary
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (isConnecting && downloaded <= 0L) {
                    LinearProgressIndicator(
                        color = IndigoPrimary,
                        trackColor = ObsidianSurfaceHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { if (status == DownloadStatus.COMPLETED) 1f else progress },
                        color = when (status) {
                            DownloadStatus.FAILED -> CoralError
                            DownloadStatus.WAITING_REFRESH, DownloadStatus.REMUXING -> AmberWarn
                            DownloadStatus.COMPLETED -> EmeraldPrimary
                            else -> MaterialTheme.colorScheme.primary
                        },
                        trackColor = ObsidianSurfaceHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                }

                Spacer(Modifier.height(8.dp))

                val sizeLine = buildString {
                    append(FormatUtils.formatBytes3Decimal(downloaded))
                    if (total > 0L) {
                        append(" / ")
                        append(FormatUtils.formatBytes3Decimal(total, prefixTilde = isEstimated && status != DownloadStatus.COMPLETED))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = sizeLine,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = when {
                            status == DownloadStatus.COMPLETED -> "100.0%"
                            downloaded <= 0L && status != DownloadStatus.FAILED -> "—"
                            else -> FormatUtils.formatPercentLabel(downloaded, total)
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = if (status == DownloadStatus.COMPLETED) EmeraldPrimary else IndigoBright,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                val telemetryText = when {
                    status == DownloadStatus.REMUXING -> stringResource(R.string.status_remuxing)
                    isConnecting -> stringResource(R.string.status_connecting)
                    isActuallyTransferring && speed > 0L -> {
                        val etaText = if (eta >= 0L) FormatUtils.formatEta(eta) else "—"
                        "${FormatUtils.formatSpeed(speed)} • ETA $etaText"
                    }
                    status.isActive -> "—"
                    else -> ""
                }

                if (telemetryText.isNotEmpty() || totalSegs > 0) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = telemetryText,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = if (isConnecting) IndigoBright else TextSecondary
                        )
                        if (totalSegs > 0) {
                            Text(
                                text = "Seg $doneSegs/$totalSegs",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = EmeraldPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Clear inline root-cause banner on FAILED state with direct Retry action
                if (status == DownloadStatus.FAILED && !task.lastError.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CoralContainer, RoundedCornerShape(10.dp))
                            .border(1.dp, CoralError.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = CoralError,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = task.lastError,
                            color = CoralError,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Direct Play + Stream to Laptop actions (completed or in-progress videos)
                if (hasPlayableBytes || (isVideo && downloaded > 0L && task.filePath.isNotBlank())) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onWatchNow,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = EmeraldContainer,
                                contentColor = EmeraldPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("watch_now_${task.id}")
                        ) {
                            Icon(Icons.Default.SmartDisplay, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.action_watch_now),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onStreamToLaptop,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = IndigoContainer,
                                contentColor = IndigoBright
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("stream_laptop_${task.id}")
                        ) {
                            Icon(Icons.Default.Cast, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.action_stream_laptop),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (status == DownloadStatus.FAILED) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onPlayPause,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = CoralContainer,
                                contentColor = CoralError
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("retry_failed_${task.id}")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_retry), maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onCardClick,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = IndigoContainer,
                                contentColor = IndigoBright
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("edit_failed_${task.id}")
                        ) {
                            Text(stringResource(R.string.action_edit_url_headers), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(label: String, fg: Color, bg: Color) {
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(7.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
