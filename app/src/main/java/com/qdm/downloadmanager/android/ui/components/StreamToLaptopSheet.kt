package com.qdm.downloadmanager.android.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import com.qdm.downloadmanager.android.stream.QrGenerator
import com.qdm.downloadmanager.android.stream.StreamUiState
import com.qdm.downloadmanager.android.ui.theme.CoralContainer
import com.qdm.downloadmanager.android.ui.theme.CoralError
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.ObsidianBorder
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHigh
import com.qdm.downloadmanager.android.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StreamToLaptopSheet(
    state: StreamUiState,
    settings: QdmSettings,
    onDismiss: () -> Unit,
    onRebindMode: (preferHotspot: Boolean) -> Unit,
    onSaveHotspotCredentials: (ssid: String, password: String) -> Unit,
    onStopStream: () -> Unit,
    onEnableOledDimmer: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var hotspotMode by remember(state.isHotspot) { mutableStateOf(state.isHotspot) }
    var ssid by remember(settings.hotspotSsid) { mutableStateOf(settings.hotspotSsid) }
    var password by remember(settings.hotspotPassword) { mutableStateOf(settings.hotspotPassword) }
    var wifiQrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var wifiQrError by remember { mutableStateOf<String?>(null) }

    val streamQrBitmap = remember(state.url) {
        if (state.url.isNotBlank()) QrGenerator.generate(state.url, 420) else null
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.stream_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.stream_subtitle), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)

            // Router Wi-Fi vs Direct Phone Hotspot toggle
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !hotspotMode,
                    onClick = { hotspotMode = false; onRebindMode(false) },
                    leadingIcon = { Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.stream_mode_wifi)) },
                    modifier = Modifier.testTag("stream_mode_wifi")
                )
                FilterChip(
                    selected = hotspotMode,
                    onClick = { hotspotMode = true; onRebindMode(true) },
                    leadingIcon = { Icon(Icons.Default.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.stream_mode_hotspot)) },
                    modifier = Modifier.testTag("stream_mode_hotspot")
                )
            }

            if (state.error != null) {
                Text(state.error, color = CoralError, style = MaterialTheme.typography.bodyMedium)
            } else if (!state.running || state.url.isBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.stream_preparing_server))
                }
            } else {
                // Stream URL box (LTR)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ObsidianSurfaceHigh, RoundedCornerShape(14.dp))
                            .border(1.dp, ObsidianBorder, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.stream_active_clients, state.port),
                                color = EmeraldPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(state.url, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp)
                        }
                        IconButton(onClick = { copyText(context, "QDM Stream URL", state.url) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.action_copy_url), tint = EmeraldPrimary)
                        }
                    }
                }

                // Stream URL QR Code
                if (streamQrBitmap != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(stringResource(R.string.stream_url_qr_label), style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                        Box(
                            modifier = Modifier
                                .background(Color.White, RoundedCornerShape(16.dp))
                                .padding(10.dp)
                        ) {
                            Image(
                                bitmap = streamQrBitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.stream_url_qr_label),
                                modifier = Modifier.size(180.dp)
                            )
                        }
                    }
                }
            }

            // Hotspot Wi-Fi QR section (separate from Stream URL QR!)
            if (hotspotMode) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurfaceHigh, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(stringResource(R.string.stream_wifi_qr_label), style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = ssid,
                        onValueChange = { ssid = it },
                        label = { Text(stringResource(R.string.stream_hotspot_ssid)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("hotspot_ssid_input")
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.stream_hotspot_password)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("hotspot_password_input")
                        )
                        Button(
                            onClick = {
                                if (ssid.isBlank()) {
                                    wifiQrError = context.getString(R.string.stream_wifi_qr_empty)
                                    wifiQrBitmap = null
                                } else {
                                    wifiQrError = null
                                    onSaveHotspotCredentials(ssid, password)
                                    val payload = QrGenerator.buildWifiPayload(ssid, password)
                                    wifiQrBitmap = QrGenerator.generate(payload, 380)
                                }
                            },
                            modifier = Modifier.height(52.dp).testTag("generate_wifi_qr_button")
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_generate_qr), maxLines = 1)
                        }
                    }
                    if (wifiQrError != null) {
                        Text(wifiQrError!!, color = CoralError, style = MaterialTheme.typography.bodySmall)
                    }
                    if (wifiQrBitmap != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .background(Color.White, RoundedCornerShape(14.dp))
                                .padding(8.dp)
                        ) {
                            Image(
                                bitmap = wifiQrBitmap!!.asImageBitmap(),
                                contentDescription = stringResource(R.string.stream_wifi_qr_label),
                                modifier = Modifier.size(156.dp)
                            )
                        }
                    }
                }
            }

            // OLED Black Dimmer + Stop buttons
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onDismiss(); onEnableOledDimmer() },
                    modifier = Modifier.weight(1f).testTag("stream_oled_button")
                ) {
                    Icon(Icons.Default.DarkMode, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.stream_oled_dimmer), maxLines = 1)
                }
                Button(
                    onClick = { onStopStream(); onDismiss() },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralContainer, contentColor = CoralError),
                    modifier = Modifier.weight(1f).testTag("stream_stop_button")
                ) {
                    Icon(Icons.Default.StopCircle, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_stop_streaming), maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun OledDimmerOverlay(onWake: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onWake() })
            }
            .testTag("oled_dimmer_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.stream_oled_hint),
            color = Color(0xFF1E293B),
            style = MaterialTheme.typography.bodySmall
        )
    }
}
