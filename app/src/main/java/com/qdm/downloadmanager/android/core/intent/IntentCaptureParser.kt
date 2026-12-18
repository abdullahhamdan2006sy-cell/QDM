package com.qdm.downloadmanager.android.core.intent

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.qdm.downloadmanager.android.core.util.DiagnosticLogger
import com.qdm.downloadmanager.android.data.model.IncomingCaptureRequest
import java.util.Locale

object IntentCaptureParser {

    private val SOCIAL_HOSTS = listOf(
        "youtube.com", "youtu.be", "m.youtube.com",
        "facebook.com", "fb.watch", "m.facebook.com", "fb.com",
        "instagram.com", "instagr.am",
        "tiktok.com", "vm.tiktok.com", "vt.tiktok.com",
        "twitter.com", "x.com", "reddit.com", "vimeo.com", "dailymotion.com"
    )

    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)

    fun isSocialMediaUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase(Locale.US).orEmpty() }.getOrDefault("")
        return SOCIAL_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    fun parseIncomingIntent(intent: Intent?, logger: DiagnosticLogger?): IncomingCaptureRequest? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action == Intent.ACTION_MAIN) return null

        val extraKeys = intent.extras?.keySet()?.sorted()?.joinToString(", ") ?: "none"
        val dataUri = intent.data
        val safeHostPath = dataUri?.let { "${it.scheme}://${it.host ?: ""}${it.path ?: ""}" } ?: "null"
        logger?.info(
            "IntentRouter",
            "Incoming $action -> $safeHostPath",
            "type=${intent.type ?: "null"}, extras=[$extraKeys]"
        )

        return when (action) {
            Intent.ACTION_VIEW -> {
                val url = dataUri?.toString()?.takeIf {
                    it.startsWith("http://", true) || it.startsWith("https://", true)
                } ?: return null
                val extras = intent.extras
                val rawTitle = extractPriorityTitle(extras)
                val headers = extractHeaders(extras)
                val secureUri = extras?.getBoolean("secure_uri", false) ?: false
                IncomingCaptureRequest(
                    url = url,
                    rawTitle = rawTitle,
                    mimeType = intent.type,
                    headers = headers,
                    secureUri = secureUri,
                    fromShare = false
                )
            }
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
                val match = URL_REGEX.find(sharedText) ?: return null
                val url = match.value.trimEnd('.', ',', ';', ')', ']')
                val title = extractPriorityTitle(intent.extras)
                IncomingCaptureRequest(
                    url = url,
                    rawTitle = title,
                    mimeType = intent.type,
                    headers = extractHeaders(intent.extras),
                    fromShare = true
                )
            }
            else -> null
        }
    }

    /**
     * Exact priority required by spec:
     * com.android.extra.filename -> title -> EXTRA_TITLE / EXTRA_SUBJECT
     */
    private fun extractPriorityTitle(extras: Bundle?): String? {
        if (extras == null) return null
        val candidates = listOf(
            extras.getString("com.android.extra.filename"),
            extras.getString("title"),
            extras.getString(Intent.EXTRA_TITLE),
            extras.getString(Intent.EXTRA_SUBJECT)
        )
        return candidates.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    /**
     * Reads android.media.intent.extra.HTTP_HEADERS Bundle and fallback headers Bundle.
     */
    @Suppress("DEPRECATION")
    private fun extractHeaders(extras: Bundle?): Map<String, String> {
        if (extras == null) return emptyMap()
        val result = linkedMapOf<String, String>()
        val primaryBundle = extras.getBundle("android.media.intent.extra.HTTP_HEADERS")
        val fallbackBundle = extras.getBundle("headers")
        listOfNotNull(fallbackBundle, primaryBundle).forEach { bundle ->
            bundle.keySet().forEach { key ->
                val value = bundle.get(key)?.toString()
                if (!key.isNullOrBlank() && !value.isNullOrBlank()) {
                    result[key] = value
                }
            }
        }
        // Fallback array format ["Key: Value"]
        extras.getStringArray("android.media.intent.extra.HTTP_HEADERS")?.forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                if (k.isNotBlank() && v.isNotBlank()) result[k] = v
            }
        }
        return result
    }
}
