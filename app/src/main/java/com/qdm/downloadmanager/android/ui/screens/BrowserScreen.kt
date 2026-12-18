package com.qdm.downloadmanager.android.ui.screens

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.data.model.IncomingCaptureRequest
import com.qdm.downloadmanager.android.data.model.SniffedMediaItem
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurface
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHigh
import java.io.ByteArrayInputStream
import java.util.Locale

private val AD_HOSTS = setOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com",
    "adservice.google.com", "popads.net", "popcash.net", "propellerads.com",
    "adsterra.com", "exoclick.com", "taboola.com", "outbrain.com"
)

private val BLOCKED_ADULT_KEYWORDS = listOf(
    "pornhub", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "onlyfans", "stripchat"
)

private val MEDIA_EXT_REGEX = Regex("""\.(m3u8|mp4|mkv|webm|mov|mp3|m4a)(\?|#|$)""", RegexOption.IGNORE_CASE)

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    settings: QdmSettings,
    onToggleSafeSearch: (Boolean) -> Unit,
    onToggleAdBlock: (Boolean) -> Unit,
    onCaptureMedia: (IncomingCaptureRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    var address by remember { mutableStateOf("https://duckduckgo.com/?kp=1") }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var showSniffedSheet by remember { mutableStateOf(false) }
    var blockedBanner by remember { mutableStateOf(false) }
    val sniffed = remember { mutableStateListOf<SniffedMediaItem>() }

    fun navigate(raw: String) {
        val trimmed = raw.trim()
        val url = when {
            trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> {
                val safeFlag = if (settings.safeSearchEnabled) "&kp=1" else ""
                "https://duckduckgo.com/?q=${Uri.encode(trimmed)}$safeFlag"
            }
        }
        val lower = url.lowercase(Locale.US)
        if (settings.safeSearchEnabled && BLOCKED_ADULT_KEYWORDS.any { it in lower }) {
            blockedBanner = true
            return
        }
        blockedBanner = false
        address = url
        sniffed.clear()
        webViewRef?.loadUrl(url)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Browser URL Bar + actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { webViewRef?.goBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
            }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                placeholder = { Text(stringResource(R.string.browser_url_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigate(address) }),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).testTag("browser_url_input")
            )
            IconButton(onClick = { webViewRef?.reload() }) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
            }
            IconButton(
                onClick = { showSniffedSheet = true },
                modifier = Modifier.testTag("browser_sniffed_button")
            ) {
                BadgedBox(
                    badge = {
                        if (sniffed.isNotEmpty()) {
                            Badge { Text("${sniffed.size}") }
                        }
                    }
                ) {
                    Icon(Icons.Default.Download, contentDescription = stringResource(R.string.browser_sniffed_title), tint = if (sniffed.isNotEmpty()) EmeraldPrimary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }

        // Toggles row: Safe Search + Ad Blocker
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurface)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = settings.safeSearchEnabled,
                onClick = { onToggleSafeSearch(!settings.safeSearchEnabled) },
                leadingIcon = { Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text(stringResource(R.string.browser_safe_search)) }
            )
            FilterChip(
                selected = settings.adBlockEnabled,
                onClick = { onToggleAdBlock(!settings.adBlockEnabled) },
                label = { Text(stringResource(R.string.browser_ad_block)) }
            )
        }

        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
        }

        if (blockedBanner) {
            Box(
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(12.dp)
            ) {
                Text(stringResource(R.string.browser_blocked_adult), color = MaterialTheme.colorScheme.error)
            }
        }

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    val webSettings = this.settings
                    webSettings.javaScriptEnabled = true
                    webSettings.domStorageEnabled = true
                    webSettings.userAgentString = settings.userAgent
                    webSettings.mediaPlaybackRequiresUserGesture = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString() ?: return null
                            val host = request.url.host?.lowercase(Locale.US).orEmpty()

                            if (settings.adBlockEnabled && AD_HOSTS.any { host == it || host.endsWith(".$it") }) {
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            if (MEDIA_EXT_REGEX.containsMatchIn(reqUrl)) {
                                view?.post {
                                    if (sniffed.none { it.url == reqUrl }) {
                                        val title = view.title?.takeIf { it.isNotBlank() } ?: reqUrl.substringAfterLast('/').substringBefore('?')
                                        val mime = if (reqUrl.contains(".m3u8", true)) "application/x-mpegurl" else "video/mp4"
                                        sniffed.add(0, SniffedMediaItem(reqUrl, title, mime, view.url.orEmpty()))
                                    }
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!url.isNullOrBlank()) address = url
                        }
                    }
                    loadUrl(address)
                    webViewRef = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }

    if (showSniffedSheet) {
        ModalBottomSheet(onDismissRequest = { showSniffedSheet = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(R.string.browser_sniffed_title), style = MaterialTheme.typography.titleLarge)
                if (sniffed.isEmpty()) {
                    Text(stringResource(R.string.browser_no_media), modifier = Modifier.padding(vertical = 16.dp))
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sniffed) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ObsidianSurfaceHigh, RoundedCornerShape(12.dp))
                                    .clickable {
                                        showSniffedSheet = false
                                        onCaptureMedia(
                                            IncomingCaptureRequest(
                                                url = item.url,
                                                rawTitle = item.title,
                                                mimeType = item.mimeType,
                                                headers = buildMap {
                                                    if (item.referer.isNotBlank()) put("Referer", item.referer)
                                                    put("User-Agent", settings.userAgent)
                                                }
                                            )
                                        )
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(item.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        showSniffedSheet = false
                                        onCaptureMedia(
                                            IncomingCaptureRequest(
                                                url = item.url,
                                                rawTitle = item.title,
                                                mimeType = item.mimeType,
                                                headers = buildMap {
                                                    if (item.referer.isNotBlank()) put("Referer", item.referer)
                                                    put("User-Agent", settings.userAgent)
                                                }
                                            )
                                        )
                                    }
                                ) {
                                    Text(stringResource(R.string.browser_download_this))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
