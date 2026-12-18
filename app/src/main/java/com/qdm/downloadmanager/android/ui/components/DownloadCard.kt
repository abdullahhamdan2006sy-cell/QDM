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
import com.qdm.downloadmanager.android.ui.theme.ElectricBlue
import com.qdm.downloadmanager.android.ui.theme.ElectricBlueBright
import com.qdm.downloadmanager.android.ui.theme.ElectricBlueContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.ObsidianBorder
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurface
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHighest
import com.qdm.downloadmanager.android.ui.theme.TextSecondary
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
    val status = live?.status ?: task.statusEnum
    val downloaded = live?.downloadedBytes ?: task.downloadedBytes
    val total = live?.totalBytes ?: task.totalBytes
    val isEstimated = live?.isEstimatedTotal ?: task.isEstimatedTotal
    val speed = live?.speedBytesPerSec ?: task.speedBytesPerSec
    val eta = live?.etaSeconds ?: task.etaSeconds
    val doneSegs = live?.completedSegments ?: task.completedSegments
    val totalSegs = live?.totalSegments ?: task.totalSegments
    val progress = FormatUtils.formatPercent(downloaded, total)

    val ext = task.targetContainer.uppercase(Locale.US)
    val isVideo = ext in setOf("MP4", "MKV", "MOV", "WEBM", "TS", "AVI", "M4V", "3GP") || task.kindEnum == DownloadKind.HLS_STREAM
    val hasPlayableBytes = isVideo && task.filePath.isNotBlank() && runCatching {
        val f = File(task.filePath)
        f.exists() && f.length() > 64 * 1024L
    }.getOrDefault(false)

    val (statusLabel, statusFg, statusBg) = when (status) {
        DownloadStatus.DOWNLOADING -> Triple(stringResource(R.string.status_downloading), EmeraldPrimary, EmeraldContainer)
        DownloadStatus.QUEUED -> Triple(stringResource(R.string.status_queued), ElectricBlueBright, ElectricBlueContainer)
        DownloadStatus.PROBING -> Triple(stringResource(R.string.status_probing), ElectricBlueBright, ElectricBlueContainer)
        DownloadStatus.REMUXING -> Triple(stringResource(R.string.status_remuxing), AmberWarn, AmberContainer)
        DownloadStatus.PAUSED -> Triple(stringResource(R.string.status_paused), TextSecondary, ObsidianSurfaceHighest)
        DownloadStatus.COMPLETED -> Triple(stringResource(R.string.status_completed), EmeraldPrimary, EmeraldContainer)
        DownloadStatus.FAILED -> Triple(stringResource(R.string.status_failed), CoralError, CoralContainer)
        DownloadStatus.WAITING_REFRESH -> Triple(stringResource(R.string.status_waiting_refresh), AmberWarn, AmberContainer)
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, ObsidianBorder, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onCardClick)
            .testTag("download_card_${task.id}")
    ) {
        // Strict LTR isolation inside card so Arabic UI never overlaps filenames, sizes, speeds, or segments
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                // Row 1: Filename, status/format badges, Play/Pause & Overflow
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                textDirection = TextDirection.ContentOrLtr
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(5.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusBadge(statusLabel, statusFg, statusBg)
                            StatusBadge(ext, ElectricBlueBright, ElectricBlueContainer)
                            if (task.kindEnum == DownloadKind.HLS_STREAM) {
                                StatusBadge("HLS", EmeraldPrimary, EmeraldContainer)
                            } else if (task.kindEnum == DownloadKind.YTDLP_MEDIA) {
                                StatusBadge("YT", AmberWarn, AmberContainer)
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
                                    status.isActive -> Icons.Default.Pause
                                    else -> Icons.Default.PlayArrow
                                },
                                contentDescription = stringResource(
                                    if (status.isActive) R.string.action_pause else R.string.action_resume
                                ),
                                tint = if (status.isActive) AmberWarn else EmeraldPrimary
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

                // Full-width progress bar
                LinearProgressIndicator(
                    progress = { if (status == DownloadStatus.COMPLETED) 1f else progress },
                    color = when (status) {
                        DownloadStatus.FAILED -> CoralError
                        DownloadStatus.WAITING_REFRESH, DownloadStatus.REMUXING -> AmberWarn
                        DownloadStatus.COMPLETED -> EmeraldPrimary
                        else -> ElectricBlue
                    },
                    trackColor = ObsidianSurfaceHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                )

                Spacer(Modifier.height(8.dp))

                // Row 2: Live 3-decimal counter, %, speed, ETA, and full segment count (never truncated!)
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
                        text = if (status == DownloadStatus.COMPLETED) "100.0%" else FormatUtils.formatPercentLabel(downloaded, total),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = EmeraldPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (status.isActive || totalSegs > 0) {
                    Spacer(Modifier.height(3.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (speed > 0L) "${FormatUtils.formatSpeed(speed)} • ETA ${FormatUtils.formatEta(eta)}"
                            else if (status == DownloadStatus.REMUXING) stringResource(R.string.status_remuxing)
                            else "",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                        if (totalSegs > 0) {
                            Text(
                                text = "Seg $doneSegs/$totalSegs",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = ElectricBlueBright,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Direct Watch Now + Stream to Laptop actions (no need to open player first!)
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
                                containerColor = ElectricBlueContainer,
                                contentColor = ElectricBlueBright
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
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(label: String, fg: Color, bg: Color) {
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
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
