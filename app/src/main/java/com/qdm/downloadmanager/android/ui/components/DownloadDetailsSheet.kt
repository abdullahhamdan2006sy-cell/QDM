package com.qdm.downloadmanager.android.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.core.util.FormatUtils
import com.qdm.downloadmanager.android.core.util.HeaderCodec
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.model.LiveProgress
import com.qdm.downloadmanager.android.ui.theme.AmberWarn
import com.qdm.downloadmanager.android.ui.theme.CoralContainer
import com.qdm.downloadmanager.android.ui.theme.CoralError
import com.qdm.downloadmanager.android.ui.theme.ElectricBlueContainer
import com.qdm.downloadmanager.android.ui.theme.ElectricBlueBright
import com.qdm.downloadmanager.android.ui.theme.EmeraldContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHigh
import com.qdm.downloadmanager.android.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadDetailsSheet(
    task: DownloadTaskEntity,
    live: LiveProgress?,
    onDismiss: () -> Unit,
    onWatchNow: () -> Unit,
    onStreamToLaptop: () -> Unit,
    onRefreshLink: () -> Unit,
    onConvertFormat: (String) -> Unit,
    onOpenExternally: () -> Unit,
    onDelete: (deleteFile: Boolean) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var headersExpanded by remember { mutableStateOf(false) }
    var deleteFile by remember { mutableStateOf(true) }
    var selectedConvertExt by remember { mutableStateOf("mp4") }

    val headers = remember(task.headersJson) { HeaderCodec.fromJson(task.headersJson) }
    val downloaded = live?.downloadedBytes ?: task.downloadedBytes
    val total = live?.totalBytes ?: task.totalBytes
    val speed = live?.speedBytesPerSec ?: task.speedBytesPerSec
    val eta = live?.etaSeconds ?: task.etaSeconds

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(stringResource(R.string.details_title), style = MaterialTheme.typography.titleLarge)
            Text(task.title, style = MaterialTheme.typography.titleMedium, color = EmeraldPrimary)

            // Primary Watch + Stream actions
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { onDismiss(); onWatchNow() },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldContainer, contentColor = EmeraldPrimary),
                    modifier = Modifier.weight(1f).testTag("details_watch_now")
                ) {
                    Icon(Icons.Default.SmartDisplay, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_watch_now), maxLines = 1)
                }
                Button(
                    onClick = { onDismiss(); onStreamToLaptop() },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlueContainer, contentColor = ElectricBlueBright),
                    modifier = Modifier.weight(1f).testTag("details_stream_laptop")
                ) {
                    Icon(Icons.Default.Cast, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_stream_laptop), maxLines = 1)
                }
            }

            // Copyable URL (LTR isolated)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurfaceHigh, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.details_url), style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                        TextButton(onClick = { copyText(context, "URL", task.url) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_copy_url))
                        }
                    }
                    Text(task.url, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                }
            }

            // Collapsible HTTP Headers
            if (headers.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurfaceHigh, RoundedCornerShape(12.dp))
                        .clickable { headersExpanded = !headersExpanded }
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${stringResource(R.string.details_headers)} (${headers.size})", style = MaterialTheme.typography.labelMedium)
                        Icon(if (headersExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                    }
                    AnimatedVisibility(visible = headersExpanded) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                headers.forEach { (k, v) ->
                                    Text("$k: $v", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = TextSecondary)
                                }
                            }
                        }
                    }
                }
            }

            // Telemetry rows
            DetailRow(stringResource(R.string.details_save_path), task.filePath.ifBlank { task.folderRelativePath })
            DetailRow(
                stringResource(R.string.details_bytes),
                "${FormatUtils.formatBytes3Decimal(downloaded)} / ${FormatUtils.formatBytes3Decimal(total, task.isEstimatedTotal)}"
            )
            DetailRow(
                stringResource(R.string.details_speed_eta),
                "${FormatUtils.formatSpeed(speed)} • ETA ${FormatUtils.formatEta(eta)}"
            )
            DetailRow(stringResource(R.string.details_threads_retries), "${task.threads} / ${task.retries}")
            if (task.durationMs > 0L) {
                DetailRow(stringResource(R.string.details_duration), FormatUtils.formatDurationMs(task.durationMs))
            }
            if (task.totalSegments > 0) {
                DetailRow(
                    stringResource(R.string.details_segments),
                    "${live?.completedSegments ?: task.completedSegments} / ${task.totalSegments}"
                )
            }

            // Full non-truncated error / FFmpeg stderr + Copy Error
            if (!task.lastError.isNullOrBlank() || !task.ffmpegStderr.isNullOrBlank()) {
                val combined = buildString {
                    if (!task.lastError.isNullOrBlank()) appendLine(task.lastError)
                    if (!task.ffmpegStderr.isNullOrBlank()) append(task.ffmpegStderr)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CoralContainer, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.details_error_output),
                            color = CoralError,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge
                        )
                        TextButton(onClick = { copyText(context, "QDM Error", combined) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = CoralError)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_copy_error), color = CoralError)
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(combined, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = CoralError)
                    }
                }
            }

            HorizontalDivider()

            // Refresh Link (resume without restarting)
            OutlinedButton(
                onClick = { onRefreshLink(); onDismiss() },
                modifier = Modifier.fillMaxWidth().testTag("details_refresh_link")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, tint = AmberWarn)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_refresh_link))
            }

            // Convert Format (MP4 / MKV / MOV / MP3)
            Text(stringResource(R.string.action_convert_format), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("mp4", "mkv", "mov", "mp3").forEach { fmt ->
                    FilterChip(
                        selected = selectedConvertExt == fmt,
                        onClick = { selectedConvertExt = fmt },
                        label = { Text(fmt.uppercase()) }
                    )
                }
            }
            OutlinedButton(
                onClick = { onConvertFormat(selectedConvertExt) },
                modifier = Modifier.fillMaxWidth().testTag("details_convert_format")
            ) {
                Icon(Icons.Default.SwapHoriz, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("${stringResource(R.string.action_convert_format)} → ${selectedConvertExt.uppercase()}")
            }

            OutlinedButton(
                onClick = onOpenExternally,
                modifier = Modifier.fillMaxWidth().testTag("details_open_external")
            ) {
                Icon(Icons.Default.OpenInNew, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_open_externally))
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { deleteFile = !deleteFile }) {
                Checkbox(checked = deleteFile, onCheckedChange = { deleteFile = it })
                Text(stringResource(R.string.details_delete_file_checkbox))
            }
            Button(
                onClick = { onDelete(deleteFile) },
                colors = ButtonDefaults.buttonColors(containerColor = CoralContainer, contentColor = CoralError),
                modifier = Modifier.fillMaxWidth().testTag("details_delete_button")
            ) {
                Icon(Icons.Default.Delete, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_delete))
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = TextSecondary)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(value, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
        }
    }
}

fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, context.getString(R.string.details_copied), Toast.LENGTH_SHORT).show()
}
