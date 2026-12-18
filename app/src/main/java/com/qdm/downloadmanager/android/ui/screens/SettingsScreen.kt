package com.qdm.downloadmanager.android.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.qdm.downloadmanager.android.data.model.AppAccent
import com.qdm.downloadmanager.android.data.model.AppLanguage
import com.qdm.downloadmanager.android.data.model.SearchEngine
import com.qdm.downloadmanager.android.data.model.SubtitleEncoding
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import com.qdm.downloadmanager.android.ui.components.copyText
import com.qdm.downloadmanager.android.ui.theme.CoralContainer
import com.qdm.downloadmanager.android.ui.theme.CoralError
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.GlassCardBorder
import com.qdm.downloadmanager.android.ui.theme.GlassCardFill
import com.qdm.downloadmanager.android.ui.theme.IndigoBright
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.LocalLiquidGlass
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
    onResetSettings: () -> Unit,
    onClearLogs: () -> Unit,
    onExportLogs: ((File) -> Unit) -> Unit,
    onFormatAllLogs: () -> String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showLogsSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var uaText by remember(settings.userAgent) { mutableStateOf(settings.userAgent) }
    var speedLimitText by remember(settings.speedLimitKbPerSec) { mutableStateOf(settings.speedLimitKbPerSec.toString()) }
    var minChunkText by remember(settings.minChunkSizeKb) { mutableStateOf(settings.minChunkSizeKb.toString()) }
    var portText by remember(settings.streamPort) { mutableStateOf(settings.streamPort.toString()) }
    var ssidText by remember(settings.hotspotSsid) { mutableStateOf(settings.hotspotSsid) }
    var passText by remember(settings.hotspotPassword) { mutableStateOf(settings.hotspotPassword) }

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
        // 1. Download Engine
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
                valueRange = 0f..10f,
                steps = 9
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
                        onUpdateSettings { s -> s.copy(minChunkSizeKb = (minChunkText.toIntOrNull() ?: 256).coerceIn(64, 4096)) }
                    },
                    label = { Text(stringResource(R.string.settings_min_chunk)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            ToggleRow(stringResource(R.string.settings_wifi_only), settings.wifiOnly) { c ->
                onUpdateSettings { it.copy(wifiOnly = c) }
            }
            ToggleRow(stringResource(R.string.settings_force_single_stream), settings.forceSingleStream) { c ->
                onUpdateSettings { it.copy(forceSingleStream = c) }
            }
            ToggleRow(stringResource(R.string.settings_pause_on_error), settings.pauseOnError) { c ->
                onUpdateSettings { it.copy(pauseOnError = c) }
            }
            ToggleRow(stringResource(R.string.settings_auto_resume), settings.autoResume) { c ->
                onUpdateSettings { it.copy(autoResume = c) }
            }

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

            Text(
                text = "${stringResource(R.string.settings_storage_location)}: ${settings.downloadLocationLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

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
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("all_files_access_button")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (hasAllFiles) stringResource(R.string.settings_storage_access_done)
                    else stringResource(R.string.settings_storage_access)
                )
            }
        }

        // 2. Streaming & Casting
        SettingsCard(stringResource(R.string.settings_section_streaming)) {
            OutlinedTextField(
                value = portText,
                onValueChange = {
                    portText = it.filter(Char::isDigit).take(5)
                    val parsed = portText.toIntOrNull()
                    if (parsed != null && parsed in 1024..65535) {
                        onUpdateSettings { s -> s.copy(streamPort = parsed) }
                    }
                },
                label = { Text(stringResource(R.string.settings_stream_port)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("settings_stream_port_input")
            )

            Text("${stringResource(R.string.settings_prebuffer_pct)}: ${settings.preBufferPercent}%")
            Slider(
                value = settings.preBufferPercent.toFloat(),
                onValueChange = { v -> onUpdateSettings { it.copy(preBufferPercent = v.toInt()) } },
                valueRange = 1f..25f
            )

            ToggleRow(stringResource(R.string.settings_stream_keep_alive), settings.streamKeepAlive) { c ->
                onUpdateSettings { it.copy(streamKeepAlive = c) }
            }
            ToggleRow(stringResource(R.string.settings_keep_awake_cast), settings.keepScreenAwakeCasting) { c ->
                onUpdateSettings { it.copy(keepScreenAwakeCasting = c) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ssidText,
                    onValueChange = {
                        ssidText = it
                        onUpdateSettings { s -> s.copy(hotspotSsid = it) }
                    },
                    label = { Text(stringResource(R.string.stream_hotspot_ssid)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = passText,
                    onValueChange = {
                        passText = it
                        onUpdateSettings { s -> s.copy(hotspotPassword = it) }
                    },
                    label = { Text(stringResource(R.string.stream_hotspot_password)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 3. Video Player
        SettingsCard(stringResource(R.string.settings_section_player)) {
            Text(stringResource(R.string.settings_default_speed), style = MaterialTheme.typography.titleSmall)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                    FilterChip(
                        selected = kotlin.math.abs(settings.defaultPlaybackSpeed - spd) < 0.01f,
                        onClick = { onUpdateSettings { it.copy(defaultPlaybackSpeed = spd) } },
                        label = { Text("${spd}x") }
                    )
                }
            }

            Text("${stringResource(R.string.settings_default_boost)}: ${settings.defaultVolumeBoost}%")
            Slider(
                value = settings.defaultVolumeBoost.toFloat(),
                onValueChange = { v -> onUpdateSettings { it.copy(defaultVolumeBoost = v.toInt()) } },
                valueRange = 100f..200f
            )

            Text(stringResource(R.string.settings_default_aspect), style = MaterialTheme.typography.titleSmall)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Fit", 1 to "Fill", 2 to "Zoom", 3 to "16:9").forEach { (mode, label) ->
                    FilterChip(
                        selected = settings.defaultAspectRatio == mode,
                        onClick = { onUpdateSettings { it.copy(defaultAspectRatio = mode) } },
                        label = { Text(label) }
                    )
                }
            }

            ToggleRow(stringResource(R.string.settings_auto_resume_playback), settings.autoResumePlayback) { c ->
                onUpdateSettings { it.copy(autoResumePlayback = c) }
            }
            ToggleRow(stringResource(R.string.settings_burned_in_autoscale), settings.burnedInAutoScale) { c ->
                onUpdateSettings { it.copy(burnedInAutoScale = c) }
            }

            Text("${stringResource(R.string.settings_subtitle_size)}: ${settings.subtitleFontSizeSp} sp")
            Slider(
                value = settings.subtitleFontSizeSp.toFloat(),
                onValueChange = { v -> onUpdateSettings { it.copy(subtitleFontSizeSp = v.toInt()) } },
                valueRange = 12f..32f
            )

            Text(stringResource(R.string.settings_subtitle_encoding), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SubtitleEncoding.entries.forEach { enc ->
                    FilterChip(
                        selected = settings.subtitleEncoding == enc,
                        onClick = { onUpdateSettings { it.copy(subtitleEncoding = enc) } },
                        label = { Text(enc.label, maxLines = 1) }
                    )
                }
            }

            Text("${stringResource(R.string.settings_subtitle_bg_opacity)}: ${(settings.subtitleBgOpacity * 100).toInt()}%")
            Slider(
                value = settings.subtitleBgOpacity,
                onValueChange = { v -> onUpdateSettings { it.copy(subtitleBgOpacity = v) } },
                valueRange = 0f..1f
            )
        }

        // 4. Appearance & Language
        SettingsCard(stringResource(R.string.settings_section_appearance)) {
            Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleSmall)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

            Text(stringResource(R.string.settings_theme_accent), style = MaterialTheme.typography.titleSmall)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.themeAccent == AppAccent.INDIGO_VIOLET,
                    onClick = { onUpdateSettings { it.copy(themeAccent = AppAccent.INDIGO_VIOLET) } },
                    label = { Text(stringResource(R.string.accent_indigo_violet)) }
                )
                FilterChip(
                    selected = settings.themeAccent == AppAccent.EMERALD_CYAN,
                    onClick = { onUpdateSettings { it.copy(themeAccent = AppAccent.EMERALD_CYAN) } },
                    label = { Text(stringResource(R.string.accent_emerald_cyan)) }
                )
                FilterChip(
                    selected = settings.themeAccent == AppAccent.ELECTRIC_BLUE,
                    onClick = { onUpdateSettings { it.copy(themeAccent = AppAccent.ELECTRIC_BLUE) } },
                    label = { Text(stringResource(R.string.accent_electric_blue)) }
                )
            }

            ToggleRow(stringResource(R.string.settings_liquid_glass), settings.liquidGlassEnabled) { c ->
                onUpdateSettings { it.copy(liquidGlassEnabled = c) }
            }
        }

        // 5. Browser, Storage & Diagnostics
        SettingsCard(stringResource(R.string.settings_section_browser_storage)) {
            Text(stringResource(R.string.settings_search_engine), style = MaterialTheme.typography.titleSmall)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchEngine.entries.forEach { se ->
                    FilterChip(
                        selected = settings.defaultSearchEngine == se,
                        onClick = { onUpdateSettings { it.copy(defaultSearchEngine = se) } },
                        label = { Text(se.label) }
                    )
                }
            }

            ToggleRow(stringResource(R.string.browser_safe_search), settings.safeSearchEnabled) { c ->
                onUpdateSettings { it.copy(safeSearchEnabled = c) }
            }
            ToggleRow(stringResource(R.string.browser_ad_block), settings.adBlockEnabled) { c ->
                onUpdateSettings { it.copy(adBlockEnabled = c) }
            }

            OutlinedButton(
                onClick = {
                    runCatching {
                        WebView(context).apply {
                            clearCache(true)
                            clearHistory()
                            destroy()
                        }
                        CookieManager.getInstance().removeAllCookies(null)
                        CookieManager.getInstance().flush()
                        WebStorage.getInstance().deleteAllData()
                    }
                    Toast.makeText(context, context.getString(R.string.settings_browser_cleared), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("clear_browser_cache_button")
            ) {
                Icon(Icons.Default.CleaningServices, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_clear_browser))
            }

            Button(
                onClick = {
                    runCatching {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    }
                },
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("disable_battery_opt_button")
            ) {
                Icon(Icons.Default.BatteryChargingFull, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isIgnoringBattery) stringResource(R.string.settings_battery_opt_done)
                    else stringResource(R.string.settings_battery_opt)
                )
            }

            OutlinedButton(
                onClick = { showLogsSheet = true },
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_error_log_button")
            ) {
                Icon(Icons.Default.BugReport, contentDescription = null, tint = EmeraldPrimary)
                Spacer(Modifier.width(8.dp))
                Text("${stringResource(R.string.settings_error_log)} (${logs.size})")
            }

            OutlinedButton(
                onClick = { showResetConfirm = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("reset_settings_button")
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = null, tint = CoralError)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_reset_all))
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    text = stringResource(R.string.settings_about),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = IndigoBright,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(84.dp))
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text(stringResource(R.string.settings_reset_all)) },
            text = { Text(stringResource(R.string.settings_reset_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetSettings()
                        Toast.makeText(context, context.getString(R.string.settings_reset_done), Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralContainer, contentColor = CoralError)
                ) {
                    Text(stringResource(R.string.settings_reset_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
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
    val glassOn = LocalLiquidGlass.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (glassOn) GlassCardFill else ObsidianSurface, shape)
            .border(1.dp, if (glassOn) GlassCardBorder else ObsidianBorder, shape)
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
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
