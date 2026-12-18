package com.qdm.downloadmanager.android.player

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qdm.downloadmanager.android.core.util.FormatUtils
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import java.util.Locale

/**
 * Exact Soft Liquid Glass v1.2.0 design tokens synced with QDM Web Video Player blueprint.
 */
object PlayerBlueprintTokens {
    val BgObsidian = Color(0xFF060913)
    val BgNavy = Color(0xFF0A1020)
    val AccentIndigo = Color(0xFF7C83FF)
    val AccentEmerald = Color(0xFF34D399)
    val AccentWarn = Color(0xFFFB7185)
    val AccentAmber = Color(0xFFFBBF24)
    val GlassBg = Color(0x5C0E1626)       // rgba(14, 22, 38, 0.36)
    val DrawerGlassBg = Color(0xD80A1020) // Deep frosted drawer
    val GlassBorder = Color(0x24FFFFFF)   // rgba(255, 255, 255, 0.14)
    val PlayGradient = Brush.linearGradient(listOf(AccentIndigo, AccentEmerald))
}

@Composable
fun GlassPillContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(PlayerBlueprintTokens.GlassBg)
            .border(1.dp, PlayerBlueprintTokens.GlassBorder, CircleShape)
    ) {
        content()
    }
}

@Composable
fun QdmBrandBadge() {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(PlayerBlueprintTokens.PlayGradient)
                .padding(horizontal = 9.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "QDM",
                color = PlayerBlueprintTokens.BgObsidian,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp
            )
        }
    }
}

@Composable
fun LiveDownloadBadge(
    percent: Int,
    speedBytesPerSec: Long,
    onClick: () -> Unit
) {
    val speedMb = speedBytesPerSec.toDouble() / (1024.0 * 1024.0)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(CircleShape)
                .background(PlayerBlueprintTokens.AccentIndigo.copy(alpha = 0.24f))
                .border(1.dp, PlayerBlueprintTokens.AccentIndigo.copy(alpha = 0.5f), CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 9.dp, vertical = 4.dp)
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .background(PlayerBlueprintTokens.AccentEmerald, CircleShape)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = String.format(Locale.US, "LIVE • %d%% • %.1f MB/s", percent.coerceIn(0, 100), speedMb),
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = JetBrainsMonoFamily
            )
        }
    }
}

@Composable
fun NetworkModePill(isHotspot: Boolean) {
    val tint = if (isHotspot) PlayerBlueprintTokens.AccentAmber else PlayerBlueprintTokens.AccentEmerald
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.14f))
                .border(1.dp, tint.copy(alpha = 0.36f), CircleShape)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Icon(Icons.Default.Wifi, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (isHotspot) "Hotspot" else "Wi-Fi",
                color = tint,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun BatteryStatusPill(levelPct: Int, isCharging: Boolean) {
    val isLow = levelPct < 15 && !isCharging
    val inf = rememberInfiniteTransition(label = "batt_pulse")
    val pulseAlpha by if (isLow) {
        inf.animateFloat(
            initialValue = 1f,
            targetValue = 0.45f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "batt_alpha"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    }
    val bg = if (isLow) PlayerBlueprintTokens.AccentWarn.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.1f)
    val border = if (isLow) PlayerBlueprintTokens.AccentWarn else Color.Transparent

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .alpha(pulseAlpha)
                .clip(CircleShape)
                .background(bg)
                .border(1.dp, border, CircleShape)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = when {
                    isCharging -> Icons.Default.BatteryChargingFull
                    isLow -> Icons.Default.BatteryAlert
                    else -> Icons.Default.BatteryStd
                },
                contentDescription = "Battery $levelPct%",
                tint = if (isLow) PlayerBlueprintTokens.AccentWarn else if (isCharging) PlayerBlueprintTokens.AccentEmerald else Color.White,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = "$levelPct%${if (isCharging) "⚡" else ""}",
                color = Color.White,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun DualTrackSeekStrip(
    currentPosMs: Long,
    durationMs: Long,
    bufferedFraction: Float,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDur = durationMs.coerceAtLeast(1L)
    val playFrac = (currentPosMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(PlayerBlueprintTokens.GlassBg)
                .border(1.dp, PlayerBlueprintTokens.GlassBorder, CircleShape)
                .padding(horizontal = 14.dp, vertical = 2.dp)
        ) {
            Text(
                text = FormatUtils.formatDurationMs(currentPosMs),
                color = Color.White,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                // Background rail
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .background(Color.White.copy(alpha = 0.18f), CircleShape)
                )
                // Buffered rail
                Box(
                    Modifier
                        .fillMaxWidth(bufferedFraction.coerceIn(0f, 1f))
                        .height(5.dp)
                        .background(PlayerBlueprintTokens.AccentEmerald.copy(alpha = 0.42f), CircleShape)
                )
                // Played gradient rail
                Box(
                    Modifier
                        .fillMaxWidth(playFrac)
                        .height(5.dp)
                        .background(PlayerBlueprintTokens.PlayGradient, CircleShape)
                )
                Slider(
                    value = playFrac,
                    onValueChange = { f -> onSeek((f.coerceIn(0f, 1f) * safeDur).toLong()) },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.Transparent,
                        inactiveTrackColor = Color.Transparent
                    ),
                    modifier = Modifier.testTag("player_seek_bar")
                )
            }
            Text(
                text = FormatUtils.formatDurationMs(durationMs),
                color = Color.White.copy(alpha = 0.85f),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
fun AutoPlayNextBanner(
    nextName: String,
    secondsLeft: Int,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(260.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(PlayerBlueprintTokens.DrawerGlassBg)
            .border(1.dp, PlayerBlueprintTokens.GlassBorder, RoundedCornerShape(20.dp))
            .padding(14.dp)
    ) {
        androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Up Next in ${secondsLeft}s",
                color = PlayerBlueprintTokens.AccentEmerald,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = nextName,
                color = Color.White,
                fontSize = 13.sp,
                maxLines = 1
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(PlayerBlueprintTokens.PlayGradient)
                        .clickable(onClick = onPlayNow)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("Play Now", color = PlayerBlueprintTokens.BgObsidian, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.1f))
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }
        }
    }
}
