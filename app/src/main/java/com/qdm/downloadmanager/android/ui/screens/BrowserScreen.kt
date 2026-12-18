package com.qdm.downloadmanager.android.ui.screens

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.data.model.IncomingCaptureRequest
import com.qdm.downloadmanager.android.data.model.SniffedMediaItem
import com.qdm.downloadmanager.android.data.prefs.QdmSettings
import com.qdm.downloadmanager.android.ui.theme.CoralContainer
import com.qdm.downloadmanager.android.ui.theme.CoralError
import com.qdm.downloadmanager.android.ui.theme.EmeraldContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.IndigoBright
import com.qdm.downloadmanager.android.ui.theme.IndigoContainer
import com.qdm.downloadmanager.android.ui.theme.JetBrainsMonoFamily
import com.qdm.downloadmanager.android.ui.theme.ObsidianBg
import com.qdm.downloadmanager.android.ui.theme.ObsidianBorder
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurface
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurfaceHigh
import com.qdm.downloadmanager.android.ui.theme.TextSecondary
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
    onAddBookmark: (title: String, url: String) -> Unit,
    onRemoveBookmark: (url: String) -> Unit,
    onCaptureMedia: (IncomingCaptureRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val homeUrl = remember(settings.defaultSearchEngine, settings.safeSearchEnabled) {
        when (settings.defaultSearchEngine) {
            com.qdm.downloadmanager.android.data.model.SearchEngine.DUCKDUCKGO ->
                if (settings.safeSearchEnabled) "https://duckduckgo.com/?kp=1" else "https://duckduckgo.com/"
            com.qdm.downloadmanager.android.data.model.SearchEngine.GOOGLE -> "https://www.google.com/"
            com.qdm.downloadmanager.android.data.model.SearchEngine.BING -> "https://www.bing.com/"
            com.qdm.downloadmanager.android.data.model.SearchEngine.BRAVE -> "https://search.brave.com/"
        }
    }

    var address by remember { mutableStateOf(homeUrl) }
    var currentTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var showSniffedSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var blockedBanner by remember { mutableStateOf(false) }
    val sniffed = remember { mutableStateListOf<SniffedMediaItem>() }
    val animatedProgress by animateFloatAsState(targetValue = (progress / 100f).coerceIn(0f, 1f), label = "webProgress")

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
                webViewRef = null
            }
        }
    }

    fun navigate(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        val url = when {
            trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> settings.defaultSearchEngine.queryPrefix + Uri.encode(trimmed)
        }
        val lower = url.lowercase(Locale.US)
        if (settings.safeSearchEnabled && BLOCKED_ADULT_KEYWORDS.any { it in lower }) {
            blockedBanner = true
            return
        }
        blockedBanner = false
        loadError = null
        address = url
        sniffed.clear()
        webViewRef?.loadUrl(url)
    }

    Box(modifier = modifier.fillMaxSize().background(ObsidianBg)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Always-visible Top Toolbar
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurface)
                        .border(1.dp, ObsidianBorder.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = address,
                            onValueChange = { address = it },
                            placeholder = { Text(stringResource(R.string.browser_url_hint), maxLines = 1) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { navigate(address) }),
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = ObsidianSurfaceHigh,
                                unfocusedContainerColor = ObsidianSurfaceHigh,
                                focusedBorderColor = IndigoBright,
                                unfocusedBorderColor = ObsidianBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_url_input")
                        )
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                if (isLoading) webViewRef?.stopLoading() else webViewRef?.reload()
                            },
                            modifier = Modifier.testTag("browser_reload_stop")
                        ) {
                            Icon(
                                imageVector = if (isLoading) Icons.Default.Close else Icons.Default.Refresh,
                                contentDescription = stringResource(if (isLoading) R.string.action_stop else R.string.action_refresh),
                                tint = IndigoBright
                            )
                        }
                    }

                    // Thin animated loading bar
                    if (isLoading && progress in 1..99) {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            color = EmeraldPrimary,
                            trackColor = ObsidianBg,
                            modifier = Modifier.fillMaxWidth().height(3.dp)
                        )
                    }

                    // Navigation controls + Quick toggles row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { webViewRef?.goBack() },
                                enabled = canGoBack,
                                modifier = Modifier.testTag("browser_back")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                            }
                            IconButton(
                                onClick = { webViewRef?.goForward() },
                                enabled = canGoForward,
                                modifier = Modifier.testTag("browser_forward")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = stringResource(R.string.action_forward))
                            }
                            IconButton(
                                onClick = { navigate(homeUrl) },
                                modifier = Modifier.testTag("browser_home")
                            ) {
                                Icon(Icons.Default.Home, contentDescription = stringResource(R.string.browser_home))
                            }
                            IconButton(
                                onClick = { showBookmarksSheet = true },
                                modifier = Modifier.testTag("browser_bookmarks")
                            ) {
                                Icon(Icons.Default.Bookmark, contentDescription = stringResource(R.string.browser_bookmarks), tint = IndigoBright)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(end = 6.dp)) {
                            FilterChip(
                                selected = settings.safeSearchEnabled,
                                onClick = { onToggleSafeSearch(!settings.safeSearchEnabled) },
                                leadingIcon = { Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                label = { Text(stringResource(R.string.browser_safe_search), fontSize = 11.sp, maxLines = 1) }
                            )
                            FilterChip(
                                selected = settings.adBlockEnabled,
                                onClick = { onToggleAdBlock(!settings.adBlockEnabled) },
                                label = { Text(stringResource(R.string.browser_ad_block), fontSize = 11.sp, maxLines = 1) }
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = blockedBanner) {
                Box(
                    modifier = Modifier.fillMaxWidth().background(CoralContainer).padding(12.dp)
                ) {
                    Text(stringResource(R.string.browser_blocked_adult), color = CoralError, style = MaterialTheme.typography.bodySmall)
                }
            }

            AnimatedVisibility(visible = loadError != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CoralContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = loadError ?: "",
                        color = CoralError,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { loadError = null; webViewRef?.reload() }) {
                        Text(stringResource(R.string.action_retry), color = EmeraldPrimary)
                    }
                }
            }

            // Hardware-accelerated non-blocking WebView with dark obsidian background (fixes black screen!)
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.parseColor("#070B16"))
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        val webSettings = this.settings
                        webSettings.javaScriptEnabled = true
                        webSettings.domStorageEnabled = true
                        webSettings.databaseEnabled = true
                        webSettings.useWideViewPort = true
                        webSettings.loadWithOverviewMode = true
                        webSettings.builtInZoomControls = true
                        webSettings.displayZoomControls = false
                        webSettings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        webSettings.cacheMode = WebSettings.LOAD_DEFAULT
                        webSettings.userAgentString = settings.userAgent
                        webSettings.mediaPlaybackRequiresUserGesture = false

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                isLoading = newProgress in 1..99
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) currentTitle = title
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                isLoading = true
                                loadError = null
                                if (!url.isNullOrBlank()) address = url
                                canGoBack = view?.canGoBack() ?: false
                                canGoForward = view?.canGoForward() ?: false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                progress = 100
                                if (!url.isNullOrBlank()) address = url
                                canGoBack = view?.canGoBack() ?: false
                                canGoForward = view?.canGoForward() ?: false
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    isLoading = false
                                    loadError = error?.description?.toString() ?: "Page failed to load"
                                }
                            }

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
                                            val title = view.title?.takeIf { it.isNotBlank() }
                                                ?: reqUrl.substringAfterLast('/').substringBefore('?')
                                            val mime = if (reqUrl.contains(".m3u8", true)) "application/x-mpegurl" else "video/mp4"
                                            sniffed.add(0, SniffedMediaItem(reqUrl, title, mime, view.url.orEmpty()))
                                        }
                                    }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }
                        }
                        loadUrl(address)
                        webViewRef = this
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .background(ObsidianBg)
            )
        }

        // Floating Detected Media Grabber Pill
        ExtendedFloatingActionButton(
            onClick = { showSniffedSheet = true },
            containerColor = if (sniffed.isNotEmpty()) EmeraldPrimary else ObsidianSurfaceHigh,
            contentColor = if (sniffed.isNotEmpty()) ObsidianBg else IndigoBright,
            shape = CircleShape,
            icon = { Icon(Icons.Default.Download, contentDescription = stringResource(R.string.browser_sniffed_title)) },
            text = {
                Text(
                    text = if (sniffed.isNotEmpty()) {
                        stringResource(R.string.browser_media_found, sniffed.size)
                    } else {
                        stringResource(R.string.browser_grabber)
                    },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("browser_sniffed_button")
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
                    Text(stringResource(R.string.browser_no_media), color = TextSecondary, modifier = Modifier.padding(vertical = 16.dp))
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
                                    Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Text(
                                            item.url,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp,
                                            color = TextSecondary
                                        )
                                    }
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
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldContainer, contentColor = EmeraldPrimary)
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

    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.browser_bookmarks), style = MaterialTheme.typography.titleLarge)
                    Button(
                        onClick = { onAddBookmark(currentTitle.ifBlank { address }, address) },
                        colors = ButtonDefaults.buttonColors(containerColor = IndigoContainer, contentColor = IndigoBright),
                        modifier = Modifier.testTag("bookmark_add_current")
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.browser_add_bookmark))
                    }
                }

                LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(settings.bookmarks, key = { it.url }) { bm ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ObsidianSurfaceHigh, RoundedCornerShape(12.dp))
                                .clickable {
                                    showBookmarksSheet = false
                                    navigate(bm.url)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(bm.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(bm.url, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            IconButton(onClick = { onRemoveBookmark(bm.url) }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete), tint = CoralError)
                            }
                        }
                    }
                }
            }
        }
    }
}
