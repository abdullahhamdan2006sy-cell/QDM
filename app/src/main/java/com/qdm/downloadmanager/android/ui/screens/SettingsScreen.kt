package com.qdm.downloadmanager.android.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.qdm.downloadmanager.android.data.db.DiagnosticLogEntity
import com.qdm.downloadmanager.android.data.model.AppLanguage
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import com.qdm.downloadmanager.android.ui.components.copyText
import com.qdm.downloadmanager.android.ui.theme.CoralError
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.ObsidianBorder
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurface
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHigh
import com.qdm.downloadmanager.android.ui.theme.TextSecondary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: QdmSettings,
    logs: List<DiagnosticLogEntity>,
    onLanguageSelected: (AppLanguage) -> Unit,
    onUpdateSettings: ((QdmSettings) -> QdmSettings) -> Unit,
    onClearLogs: () -> Unit,
    onExportLogs: ((File) -> Unit) -> Unit,
    onFormatAllLogs: () -> String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showLogsSheet by remember { mutableStateOf(false) }
    var uaText by remember(settings.userAgent) { mutableStateOf(settings.userAgent) }
    var speedLimitText by remember(settings.speedLimitKbPerSec) { mutableStateOf(settings.speedLimitKbPerSec.toString()) }
    var minChunkText by remember(settings.minChunkSizeKb) { mutableStateOf(settings.minChunkSizeKb.toString()) }

    val isIgnoringBattery = remember {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }
    val hasAllFiles = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Language Section
        SettingsCard(stringResource(R.string.settings_section_general)) {
            Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.language == AppLanguage.SYSTEM,
                    onClick = { onLanguageSelected(AppLanguage.SYSTEM) },
                    label = { Text(stringResource(R.string.lang_system)) },
                    modifier = Modifier.testTag("lang_system")
                )
                FilterChip(
                    selected = settings.language == AppLanguage.ENGLISH,
                    onClick = { onLanguageSelected(AppLanguage.ENGLISH) },
                    label = { Text(stringResource(R.string.lang_english)) },
                    modifier = Modifier.testTag("lang_en")
                )
                FilterChip(
                    selected = settings.language == AppLanguage.ARABIC,
                    onClick = { onLanguageSelected(AppLanguage.ARABIC) },
                    label = { Text(stringResource(R.string.lang_arabic)) },
                    modifier = Modifier.testTag("lang_ar")
                )
            }
        }

        // ADM-Style Download Engine Settings
        SettingsCard(stringResource(R.string.settings_section_engine)) {
            Text("${stringResource(R.string.settings_simultaneous)}: ${settings.simultaneousDownloads}")
            Slider(
                value = settings.simultaneousDownloads.toFloat(),
                onValueChange = { v -> onUpdateSettings { it.copy(simultaneousDownloads = v.toInt()) } },
                valueRange = 1f..8f,
                steps = 6
            )

            Text("${stringResource(R.string.settings_threads)}: ${settings.threadsPerDownload}")
            Slider(
                value = settings.threadsPerDownload.toFloat(),
                onValueChange = { v -> onUpdateSettings { it.copy(threadsPerDownload = v.toInt()) } },
                valueRange = 1f..16f,
                steps = 14
            )

            Text("${stringResource(R.string.settings_max_errors)}: ${settings.maxRetries}")
            Slider(
                value = settings.maxRetries.toFloat(),
                onValueChange = { v -> onUpdateSettings { it.copy(maxRetries = v.toInt()) } },
                valueRange = 1f..20f
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = speedLimitText,
                    onValueChange = {
                        speedLimitText = it.filter(Char::isDigit)
                        onUpdateSettings { s -> s.copy(speedLimitKbPerSec = speedLimitText.toIntOrNull() ?: 0) }
                    },
                    label = { Text(stringResource(R.string.settings_speed_limit)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = minChunkText,
                    onValueChange = {
                        minChunkText = it.filter(Char::isDigit)
                        onUpdateSettings { s -> s.copy(minChunkSizeKb = minChunkText.toIntOrNull() ?: 256) }
                    },
                    label = { Text(stringResource(R.string.settings_min_chunk)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            ToggleRow(
                label = stringResource(R.string.settings_pause_on_error),
                checked = settings.pauseOnError,
                onCheckedChange = { c -> onUpdateSettings { it.copy(pauseOnError = c) } }
            )
            ToggleRow(
                label = stringResource(R.string.settings_auto_resume),
                checked = settings.autoResume,
                onCheckedChange = { c -> onUpdateSettings { it.copy(autoResume = c) } }
            )

            OutlinedTextField(
                value = uaText,
                onValueChange = {
                    uaText = it
                    onUpdateSettings { s -> s.copy(userAgent = it) }
                },
                label = { Text(stringResource(R.string.settings_user_agent)) },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // System & Stability (Battery Optimization + Storage Access)
        SettingsCard(stringResource(R.string.settings_section_permissions)) {
            Button(
                onClick = {
                    runCatching {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("disable_battery_opt_button")
            ) {
                Icon(Icons.Default.BatteryChargingFull, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isIgnoringBattery) stringResource(R.string.settings_battery_opt_done)
                    else stringResource(R.string.settings_battery_opt)
                )
            }

            OutlinedButton(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        runCatching {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("all_files_access_button")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (hasAllFiles) stringResource(R.string.settings_storage_access_done)
                    else stringResource(R.string.settings_storage_access)
                )
            }
        }

        // Diagnostics Viewer
        SettingsCard(stringResource(R.string.settings_section_diagnostics)) {
            OutlinedButton(
                onClick = { showLogsSheet = true },
                modifier = Modifier.fillMaxWidth().testTag("open_error_log_button")
            ) {
                Icon(Icons.Default.BugReport, contentDescription = null, tint = EmeraldPrimary)
                Spacer(Modifier.width(8.dp))
                Text("${stringResource(R.string.settings_error_log)} (${logs.size})")
            }
            Text(
                stringResource(R.string.settings_about),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        Spacer(Modifier.height(80.dp))
    }

    if (showLogsSheet) {
        val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
        ModalBottomSheet(onDismissRequest = { showLogsSheet = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(R.string.settings_error_log), style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { copyText(context, "QDM Logs", onFormatAllLogs()) }) {
                        Text(stringResource(R.string.action_copy_all))
                    }
                    TextButton(onClick = {
                        onExportLogs { file ->
                            Toast.makeText(
                                context,
                                context.getString(R.string.settings_log_exported, file.name),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }) {
                        Text(stringResource(R.string.action_export_txt))
                    }
                    TextButton(onClick = onClearLogs) {
                        Text(stringResource(R.string.action_clear), color = CoralError)
                    }
                }
                HorizontalDivider()
                if (logs.isEmpty()) {
                    Text(stringResource(R.string.empty_logs_title), modifier = Modifier.padding(vertical = 24.dp))
                } else {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(logs, key = { it.id }) { entry ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(ObsidianSurfaceHigh, RoundedCornerShape(10.dp))
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        "[${timeFmt.format(Date(entry.timestamp))}] ${entry.level}/${entry.tag}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        color = if (entry.level == "ERROR") CoralError else EmeraldPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(entry.message, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                                    if (!entry.detail.isNullOrBlank()) {
                                        Text(entry.detail, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianSurface, RoundedCornerShape(18.dp))
            .border(1.dp, ObsidianBorder, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = EmeraldPrimary)
        content()
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
