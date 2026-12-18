package com.qdm.downloadmanager.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.core.util.FormatUtils
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.data.model.DownloadKind
import com.qdm.downloadmanager.android.data.model.YtDlpFormatOption
import com.qdm.downloadmanager.android.ui.CaptureDialogState
import com.qdm.downloadmanager.android.ui.FormatPickerState
import com.qdm.downloadmanager.android.ui.theme.AmberContainer
import com.qdm.downloadmanager.android.ui.theme.AmberWarn
import com.qdm.downloadmanager.android.ui.theme.ElectricBlueBright
import com.qdm.downloadmanager.android.ui.theme.ElectricBlueContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.ObsidianBorder
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHigh

@Composable
fun AddUrlDialog(
    onDismiss: () -> Unit,
    onSubmitUrl: (String) -> Unit
) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_add_url)) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(R.string.capture_url_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("add_url_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { if (url.trim().startsWith("http")) onSubmitUrl(url.trim()) },
                enabled = url.trim().startsWith("http"),
                modifier = Modifier.testTag("add_url_confirm")
            ) {
                Text(stringResource(R.string.action_download_now))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureDownloadDialog(
    state: CaptureDialogState,
    onDismiss: () -> Unit,
    onDownload: (fileName: String, folder: String, containerExt: String, startNow: Boolean) -> Unit,
    onResumeExisting: () -> Unit
) {
    var fileName by remember(state.probed) {
        mutableStateOf(state.probed?.suggestedFileName ?: state.request.rawTitle ?: "")
    }
    var selectedFolder by remember(state.probed) {
        mutableStateOf(state.probed?.folderCategory ?: StorageRouter.ALL_FOLDERS.first())
    }
    var containerExt by remember { mutableStateOf("mp4") }
    var folderExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(state.probed) {
        state.probed?.let {
            fileName = it.suggestedFileName
            selectedFolder = it.folderCategory
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.capture_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.isLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.capture_analyzing))
                    }
                } else {
                    val probed = state.probed
                    if (state.refreshMatch != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AmberContainer, RoundedCornerShape(12.dp))
                                .border(1.dp, AmberWarn.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.capture_refresh_match_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = AmberWarn
                            )
                            Text(
                                text = stringResource(R.string.capture_refresh_match_body),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Button(
                                onClick = onResumeExisting,
                                colors = ButtonDefaults.buttonColors(containerColor = AmberWarn),
                                modifier = Modifier.fillMaxWidth().testTag("refresh_resume_existing_btn")
                            ) {
                                Text(stringResource(R.string.action_resume_existing))
                            }
                        }
                    }

                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text(stringResource(R.string.capture_filename_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("capture_filename_input")
                    )

                    if (!probed?.probeError.isNullOrBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(com.qdm.downloadmanager.android.ui.theme.CoralContainer, RoundedCornerShape(10.dp))
                                .border(1.dp, com.qdm.downloadmanager.android.ui.theme.CoralError.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = probed!!.probeError!!,
                                color = com.qdm.downloadmanager.android.ui.theme.CoralError,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    // Detected metadata badges
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if ((probed?.contentLength ?: -1L) > 0L)
                                FormatUtils.formatBytes3Decimal(probed!!.contentLength)
                            else "—",
                            fontFamily = JetBrainsMonoFamily,
                            color = EmeraldPrimary,
                            modifier = Modifier
                                .background(EmeraldContainer, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            text = if (probed?.acceptsRange == true) stringResource(R.string.capture_range_supported)
                            else stringResource(R.string.capture_range_unknown),
                            color = ElectricBlueBright,
                            modifier = Modifier
                                .background(ElectricBlueContainer, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    if (probed?.kind == DownloadKind.HLS_STREAM) {
                        Text(stringResource(R.string.capture_format_label), style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("mp4", "mkv").forEach { ext ->
                                FilterChip(
                                    selected = containerExt == ext,
                                    onClick = { containerExt = ext },
                                    label = { Text(ext.uppercase()) }
                                )
                            }
                        }
                    }

                    ExposedDropdownMenuBox(
                        expanded = folderExpanded,
                        onExpandedChange = { folderExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = selectedFolder,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.capture_folder_label)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = folderExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = folderExpanded,
                            onDismissRequest = { folderExpanded = false }
                        ) {
                            StorageRouter.ALL_FOLDERS.forEach { folder ->
                                DropdownMenuItem(
                                    text = { Text(folder) },
                                    onClick = { selectedFolder = folder; folderExpanded = false }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!state.isLoading) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { onDownload(fileName, selectedFolder, containerExt, false) },
                        modifier = Modifier.testTag("capture_add_paused")
                    ) {
                        Text(stringResource(R.string.action_add_paused))
                    }
                    Button(
                        onClick = { onDownload(fileName, selectedFolder, containerExt, true) },
                        modifier = Modifier.testTag("capture_download_now")
                    ) {
                        Text(
                            if (state.refreshMatch != null) stringResource(R.string.action_download_new_copy)
                            else stringResource(R.string.action_download_now)
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormatPickerBottomSheet(
    state: FormatPickerState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onFallbackStandard: () -> Unit,
    onConfirm: (format: YtDlpFormatOption, fileName: String, folder: String, subs: Boolean, startNow: Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var audioOnlyTab by remember { mutableStateOf(false) }
    var selectedFormat by remember(state.info) {
        mutableStateOf(state.info?.formats?.firstOrNull { !it.isAudioOnly } ?: state.info?.formats?.firstOrNull())
    }
    var fileName by remember(state.info) { mutableStateOf(state.info?.title ?: state.request.rawTitle ?: "") }
    var selectedFolder by remember(state.info) { mutableStateOf(state.info?.platformFolder ?: "Downloads/QDM/Videos") }
    var downloadSubs by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.format_picker_title), style = MaterialTheme.typography.titleLarge)

            when {
                state.isLoading -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.capture_analyzing))
                    }
                }
                state.error != null -> {
                    Text(stringResource(R.string.capture_ytdlp_error), color = MaterialTheme.colorScheme.error)
                    Text(
                        text = state.error,
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ObsidianSurfaceHigh, RoundedCornerShape(10.dp))
                            .padding(10.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onRetry, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.action_retry))
                        }
                        OutlinedButton(onClick = onFallbackStandard, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.action_standard_capture))
                        }
                    }
                }
                state.info != null -> {
                    val info = state.info
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text(stringResource(R.string.capture_filename_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !audioOnlyTab,
                            onClick = {
                                audioOnlyTab = false
                                selectedFormat = info.formats.firstOrNull { !it.isAudioOnly }
                            },
                            label = { Text(stringResource(R.string.format_video_tab)) }
                        )
                        FilterChip(
                            selected = audioOnlyTab,
                            onClick = {
                                audioOnlyTab = true
                                selectedFormat = info.formats.firstOrNull { it.isAudioOnly }
                            },
                            label = { Text(stringResource(R.string.format_audio_tab)) }
                        )
                    }

                    val filtered = info.formats.filter { it.isAudioOnly == audioOnlyTab }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered) { fmt ->
                            val isSel = selectedFormat?.formatId == fmt.formatId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (isSel) EmeraldContainer else ObsidianSurfaceHigh,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .border(
                                        1.dp,
                                        if (isSel) EmeraldPrimary else ObsidianBorder,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { selectedFormat = fmt }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = fmt.label,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (fmt.fileSizeBytes > 0L) FormatUtils.formatBytes3Decimal(fmt.fileSizeBytes) else "—",
                                    fontFamily = JetBrainsMonoFamily,
                                    color = EmeraldPrimary,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    if (info.hasSubtitles) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { downloadSubs = !downloadSubs }
                        ) {
                            Checkbox(checked = downloadSubs, onCheckedChange = { downloadSubs = it })
                            Text(stringResource(R.string.format_subtitles_label))
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                selectedFormat?.let { onConfirm(it, fileName, selectedFolder, downloadSubs, false) }
                            },
                            enabled = selectedFormat != null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.action_add_paused))
                        }
                        Button(
                            onClick = {
                                selectedFormat?.let { onConfirm(it, fileName, selectedFolder, downloadSubs, true) }
                            },
                            enabled = selectedFormat != null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.action_download_now))
                        }
                    }
                }
            }
        }
    }
}
