package com.qdm.downloadmanager.android.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.core.util.FormatUtils
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProSettingsDrawer(
    resolutionLabel: String,
    isPlaying: Boolean,
    bufferedFraction: Float,
    decoderLabel: String,
    dspConfig: AudioDspConfig,
    onDspConfigChange: (AudioDspConfig) -> Unit,
    onJumpToTimeMs: (Long) -> Unit,
    subtitleLabel: String,
    subtitleSizeSp: Int,
    onSubtitleSizeChange: (Int) -> Unit,
    subtitleBgOpacity: Float,
    onSubtitleOpacityChange: (Float) -> Unit,
    subtitleRtl: Boolean,
    onToggleSubtitleRtl: () -> Unit,
    subtitleSyncMs: Long,
    onSubtitleSyncChange: (Long) -> Unit,
    onLoadSubtitle: () -> Unit,
    onClearSubtitle: () -> Unit,
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    autoPlayNext: Boolean,
    onToggleAutoPlayNext: () -> Unit,
    onOpenExternal: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var jumpInput by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .width(340.dp)
            .fillMaxHeight()
            .padding(10.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(PlayerBlueprintTokens.DrawerGlassBg)
            .border(1.dp, PlayerBlueprintTokens.GlassBorder, RoundedCornerShape(24.dp))
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(stringResource(R.string.player_pro_settings), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.testTag("player_close_settings")) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White)
            }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Diagnostics
            SectionLabel("Diagnostics")
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DiagTile("Resolution", resolutionLabel, Modifier.weight(1f))
                        DiagTile("State", if (isPlaying) "Playing" else "Paused", Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DiagTile("Buffered", "${(bufferedFraction * 100).toInt()}%", Modifier.weight(1f))
                        DiagTile("Audio Boost", "${dspConfig.volumeBoostPct}%", Modifier.weight(1f))
                    }
                    DiagTile("Decoder / Engine", decoderLabel, Modifier.fillMaxWidth())
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // 100% Software DSP Audio Engine
            SectionLabel(stringResource(R.string.player_dsp_section))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.player_menu_volume_boost), color = Color.White, fontSize = 13.sp)
                Text("${dspConfig.volumeBoostPct}%", color = PlayerBlueprintTokens.AccentEmerald, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp)
            }
            Slider(
                value = dspConfig.volumeBoostPct.toFloat(),
                onValueChange = { onDspConfigChange(dspConfig.copy(volumeBoostPct = it.toInt())) },
                valueRange = 0f..200f,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = PlayerBlueprintTokens.AccentEmerald
                )
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.player_dolby_atmos), color = Color.White, fontSize = 13.sp)
                Switch(
                    checked = dspConfig.dolbyAtmosEnabled,
                    onCheckedChange = { onDspConfigChange(dspConfig.copy(dolbyAtmosEnabled = it)) }
                )
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DolbyAtmosProfile.entries.forEach { prof ->
                        FilterChip(
                            selected = dspConfig.dolbyProfile == prof,
                            onClick = { onDspConfigChange(dspConfig.copy(dolbyProfile = prof)) },
                            label = { Text(prof.label, fontSize = 11.sp) }
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.player_eq_title), color = Color.White, fontSize = 13.sp)
                Text(dspConfig.eqPreset.label, color = PlayerBlueprintTokens.AccentIndigo, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    EqPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = dspConfig.eqPreset == preset,
                            onClick = {
                                val bands = if (preset == EqPreset.CUSTOM) dspConfig.customBandsDb else preset.bandsDb.toList()
                                onDspConfigChange(dspConfig.copy(eqPreset = preset, customBandsDb = bands))
                            },
                            label = { Text(preset.label, fontSize = 11.sp) }
                        )
                    }
                }
            }

            // 5-band custom EQ sliders (60Hz, 230Hz, 910Hz, 3.6k, 14k)
            val activeBands = if (dspConfig.eqPreset == EqPreset.CUSTOM) dspConfig.customBandsDb else dspConfig.eqPreset.bandsDb.toList()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    EqPreset.BAND_LABELS.forEachIndexed { idx, label ->
                        val v = activeBands.getOrElse(idx) { 0f }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(label, color = Color.White.copy(alpha = 0.8f), fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, modifier = Modifier.width(42.dp))
                            Slider(
                                value = v,
                                onValueChange = { nv ->
                                    val mutable = activeBands.toMutableList()
                                    mutable[idx] = nv
                                    onDspConfigChange(dspConfig.copy(eqPreset = EqPreset.CUSTOM, customBandsDb = mutable))
                                },
                                valueRange = EqPreset.MIN_DB..EqPreset.MAX_DB,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = PlayerBlueprintTokens.AccentEmerald,
                                    activeTrackColor = PlayerBlueprintTokens.AccentIndigo
                                )
                            )
                            Text(
                                text = String.format(Locale.US, "%+.0f", v),
                                color = Color.White,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                modifier = Modifier.width(26.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // Jump to Time
            SectionLabel(stringResource(R.string.player_jump_time))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = jumpInput,
                        onValueChange = { jumpInput = it },
                        placeholder = { Text("HH:MM:SS", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { parseJumpTimeMs(jumpInput)?.let(onJumpToTimeMs) },
                        colors = ButtonDefaults.buttonColors(containerColor = PlayerBlueprintTokens.AccentEmerald, contentColor = PlayerBlueprintTokens.BgObsidian)
                    ) {
                        Text("Go")
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // Subtitles
            SectionLabel(stringResource(R.string.player_menu_subtitles))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onLoadSubtitle, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.player_menu_load_subtitle), fontSize = 11.sp, maxLines = 1)
                }
                TextButton(onClick = onClearSubtitle) {
                    Text(stringResource(R.string.action_clear), color = PlayerBlueprintTokens.AccentWarn)
                }
            }
            Text(subtitleLabel, color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.settings_subtitle_size), color = Color.White, fontSize = 12.sp)
                Text("${subtitleSizeSp}px", color = PlayerBlueprintTokens.AccentEmerald, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
            }
            Slider(value = subtitleSizeSp.toFloat(), onValueChange = { onSubtitleSizeChange(it.toInt()) }, valueRange = 14f..44f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.settings_subtitle_bg_opacity), color = Color.White, fontSize = 12.sp)
                Text("${(subtitleBgOpacity * 100).toInt()}%", color = PlayerBlueprintTokens.AccentEmerald, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
            }
            Slider(value = subtitleBgOpacity, onValueChange = onSubtitleOpacityChange, valueRange = 0f..1f)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                FilterChip(selected = subtitleRtl, onClick = onToggleSubtitleRtl, label = { Text(if (subtitleRtl) "RTL" else "LTR") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onSubtitleSyncChange((subtitleSyncMs - 500L).coerceIn(-5000L, 5000L)) }) { Text("-0.5s") }
                    Text(String.format(Locale.US, "%+.1fs", subtitleSyncMs / 1000f), color = Color.White, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                    TextButton(onClick = { onSubtitleSyncChange((subtitleSyncMs + 500L).coerceIn(-5000L, 5000L)) }) { Text("+0.5s") }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // Playback
            SectionLabel(stringResource(R.string.player_playback_section))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { s ->
                        FilterChip(
                            selected = kotlin.math.abs(speed - s) < 0.02f,
                            onClick = { onSpeedChange(s) },
                            label = { Text("${s}x", fontSize = 11.sp) }
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.player_autoplay_next), color = Color.White, fontSize = 13.sp)
                Switch(checked = autoPlayNext, onCheckedChange = { onToggleAutoPlayNext() })
            }
            TextButton(onClick = onOpenExternal) {
                Text(stringResource(R.string.player_menu_open_external), color = PlayerBlueprintTokens.AccentIndigo)
            }
        }
    }
}

@Composable
fun FileExplorerDrawer(
    rootDir: File,
    currentDir: File,
    activeFilePath: String,
    onNavigateDir: (File) -> Unit,
    onSelectVideo: (File, List<File>) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var search by remember { mutableStateOf("") }
    val entries = remember(currentDir, search) {
        currentDir.listFiles()
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            ?.filter { search.isBlank() || it.name.contains(search, ignoreCase = true) }
            .orEmpty()
    }
    val videosInDir = remember(entries) {
        entries.filter { !it.isDirectory && it.extension.lowercase(Locale.US) in setOf("mp4", "mkv", "webm", "mov", "ts", "m4v", "m3u8") }
    }

    Column(
        modifier = modifier
            .width(340.dp)
            .fillMaxHeight()
            .padding(10.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(PlayerBlueprintTokens.DrawerGlassBg)
            .border(1.dp, PlayerBlueprintTokens.GlassBorder, RoundedCornerShape(24.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Downloads/QDM", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.testTag("player_close_explorer")) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                enabled = currentDir.canonicalPath != rootDir.canonicalPath,
                onClick = {
                    val parent = currentDir.parentFile
                    if (parent != null && parent.canonicalPath.startsWith(rootDir.canonicalPath)) {
                        onNavigateDir(parent)
                    }
                }
            ) {
                Text("↑ Up")
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(stringResource(R.string.search_downloads_hint), fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                enabled = videosInDir.size > 1,
                onClick = {
                    val idx = videosInDir.indexOfFirst { it.absolutePath == activeFilePath }
                    val prev = videosInDir[(idx - 1 + videosInDir.size) % videosInDir.size]
                    onSelectVideo(prev, videosInDir)
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Previous")
            }
            TextButton(
                enabled = videosInDir.size > 1,
                onClick = {
                    val idx = videosInDir.indexOfFirst { it.absolutePath == activeFilePath }
                    val next = videosInDir[(idx + 1) % videosInDir.size]
                    onSelectVideo(next, videosInDir)
                }
            ) {
                Text("Next")
                Spacer(Modifier.width(4.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
        LazyColumn(modifier = Modifier.weight(1f).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries, key = { it.absolutePath }) { f ->
                val isActive = f.absolutePath == activeFilePath
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isActive) PlayerBlueprintTokens.AccentIndigo.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.05f))
                        .border(1.dp, if (isActive) PlayerBlueprintTokens.AccentIndigo else Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                        .clickable {
                            if (f.isDirectory) onNavigateDir(f) else onSelectVideo(f, videosInDir)
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (f.isDirectory) Icons.Default.Folder else Icons.Default.VideoFile,
                        contentDescription = null,
                        tint = if (f.isDirectory) PlayerBlueprintTokens.AccentAmber else PlayerBlueprintTokens.AccentEmerald
                    )
                    Column(Modifier.weight(1f)) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(f.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (f.isDirectory) "Folder" else FormatUtils.formatBytes3Decimal(f.length()),
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(Locale.US),
        color = Color.White.copy(alpha = 0.65f),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp
    )
}

@Composable
private fun DiagTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(label, color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp)
        Text(value, color = Color.White, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun parseJumpTimeMs(raw: String): Long? {
    val parts = raw.trim().split(':').mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
        2 -> (parts[0] * 60 + parts[1]) * 1000L
        1 -> parts[0] * 1000L
        else -> null
    }
}
