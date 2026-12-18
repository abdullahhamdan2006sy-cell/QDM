package com.qdm.downloadmanager.android.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.qdm.downloadmanager.android.data.model.AppAccent
import com.qdm.downloadmanager.android.data.model.AppLanguage
import com.qdm.downloadmanager.android.data.model.BookmarkItem
import com.qdm.downloadmanager.android.data.model.SearchEngine
import com.qdm.downloadmanager.android.data.model.SubtitleEncoding
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "qdm_settings")

data class QdmSettings(
    // 1. Download Engine
    val simultaneousDownloads: Int = 3,
    val threadsPerDownload: Int = 8,
    val maxRetries: Int = 5,
    val speedLimitKbPerSec: Int = 0,
    val minChunkSizeKb: Int = 256,
    val wifiOnly: Boolean = false,
    val forceSingleStream: Boolean = false,
    val pauseOnError: Boolean = false,
    val autoResume: Boolean = true,
    val userAgent: String = DEFAULT_USER_AGENT,
    val downloadLocationLabel: String = "Downloads/QDM/",
    // 2. Streaming & Casting
    val streamPort: Int = 8080,
    val preBufferPercent: Int = 10,
    val streamKeepAlive: Boolean = true,
    val keepScreenAwakeCasting: Boolean = true,
    val hotspotSsid: String = "",
    val hotspotPassword: String = "",
    // 3. Video Player
    val defaultPlaybackSpeed: Float = 1.0f,
    val defaultVolumeBoost: Int = 100,
    val defaultAspectRatio: Int = 0,
    val autoResumePlayback: Boolean = true,
    val subtitleFontSizeSp: Int = 18,
    val subtitleEncoding: SubtitleEncoding = SubtitleEncoding.UTF8,
    val subtitleTextColorHex: String = "#FFFFFF",
    val subtitleBgOpacity: Float = 0.62f,
    val burnedInAutoScale: Boolean = true,
    // 4. Appearance & Language
    val language: AppLanguage = AppLanguage.SYSTEM,
    val themeAccent: AppAccent = AppAccent.INDIGO_VIOLET,
    val liquidGlassEnabled: Boolean = true,
    // 5. Browser & Storage
    val defaultSearchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val safeSearchEnabled: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val bookmarksJson: String = DEFAULT_BOOKMARKS_JSON
) {
    val bookmarks: List<BookmarkItem>
        get() = runCatching {
            val arr = JSONArray(bookmarksJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val t = o.optString("title")
                    val u = o.optString("url")
                    if (u.isNotBlank()) add(BookmarkItem(t.ifBlank { u }, u))
                }
            }
        }.getOrDefault(emptyList())

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; SM-A556B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

        val DEFAULT_BOOKMARKS_JSON = JSONArray().apply {
            put(JSONObject().put("title", "DuckDuckGo").put("url", "https://duckduckgo.com/?kp=1"))
            put(JSONObject().put("title", "Wikipedia").put("url", "https://www.wikipedia.org"))
            put(JSONObject().put("title", "GitHub").put("url", "https://github.com"))
        }.toString()
    }
}

class AppPreferences(private val context: Context) {

    private object Keys {
        val SIMULTANEOUS = intPreferencesKey("simultaneous_downloads")
        val THREADS = intPreferencesKey("threads_per_download")
        val MAX_RETRIES = intPreferencesKey("max_retries")
        val SPEED_LIMIT = intPreferencesKey("speed_limit_kb")
        val MIN_CHUNK = intPreferencesKey("min_chunk_kb")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val FORCE_SINGLE = booleanPreferencesKey("force_single_stream")
        val PAUSE_ON_ERROR = booleanPreferencesKey("pause_on_error")
        val AUTO_RESUME = booleanPreferencesKey("auto_resume")
        val USER_AGENT = stringPreferencesKey("user_agent")

        val STREAM_PORT = intPreferencesKey("stream_port")
        val PRE_BUFFER_PCT = intPreferencesKey("pre_buffer_pct")
        val STREAM_KEEP_ALIVE = booleanPreferencesKey("stream_keep_alive")
        val KEEP_AWAKE_CAST = booleanPreferencesKey("keep_awake_cast")
        val HOTSPOT_SSID = stringPreferencesKey("hotspot_ssid")
        val HOTSPOT_PASSWORD = stringPreferencesKey("hotspot_password")

        val DEFAULT_SPEED = floatPreferencesKey("default_playback_speed")
        val DEFAULT_BOOST = intPreferencesKey("default_volume_boost")
        val DEFAULT_ASPECT = intPreferencesKey("default_aspect_ratio")
        val AUTO_RESUME_PLAY = booleanPreferencesKey("auto_resume_playback")
        val SUB_FONT_SIZE = intPreferencesKey("subtitle_font_size")
        val SUB_ENCODING = stringPreferencesKey("subtitle_encoding")
        val SUB_COLOR = stringPreferencesKey("subtitle_text_color")
        val SUB_BG_OPACITY = floatPreferencesKey("subtitle_bg_opacity")
        val BURNED_IN_SCALE = booleanPreferencesKey("burned_in_auto_scale")

        val LANGUAGE = stringPreferencesKey("language")
        val ACCENT = stringPreferencesKey("theme_accent")
        val LIQUID_GLASS = booleanPreferencesKey("liquid_glass_enabled")

        val SEARCH_ENGINE = stringPreferencesKey("default_search_engine")
        val SAFE_SEARCH = booleanPreferencesKey("safe_search")
        val AD_BLOCK = booleanPreferencesKey("ad_block")
        val BOOKMARKS = stringPreferencesKey("bookmarks_json")
    }

    val settingsFlow: Flow<QdmSettings> = context.dataStore.data.map { p -> readSettings(p) }

    private fun readSettings(p: Preferences): QdmSettings {
        val langTag = p[Keys.LANGUAGE] ?: ""
        val accentKey = p[Keys.ACCENT] ?: AppAccent.INDIGO_VIOLET.key
        val seKey = p[Keys.SEARCH_ENGINE] ?: SearchEngine.DUCKDUCKGO.key
        val encName = p[Keys.SUB_ENCODING] ?: SubtitleEncoding.UTF8.charsetName
        return QdmSettings(
            simultaneousDownloads = (p[Keys.SIMULTANEOUS] ?: 3).coerceIn(1, 8),
            threadsPerDownload = (p[Keys.THREADS] ?: 8).coerceIn(1, 16),
            maxRetries = (p[Keys.MAX_RETRIES] ?: 5).coerceIn(0, 10),
            speedLimitKbPerSec = (p[Keys.SPEED_LIMIT] ?: 0).coerceAtLeast(0),
            minChunkSizeKb = (p[Keys.MIN_CHUNK] ?: 256).coerceIn(64, 4096),
            wifiOnly = p[Keys.WIFI_ONLY] ?: false,
            forceSingleStream = p[Keys.FORCE_SINGLE] ?: false,
            pauseOnError = p[Keys.PAUSE_ON_ERROR] ?: false,
            autoResume = p[Keys.AUTO_RESUME] ?: true,
            userAgent = p[Keys.USER_AGENT] ?: QdmSettings.DEFAULT_USER_AGENT,
            streamPort = (p[Keys.STREAM_PORT] ?: 8080).coerceIn(1024, 65535),
            preBufferPercent = (p[Keys.PRE_BUFFER_PCT] ?: 10).coerceIn(1, 25),
            streamKeepAlive = p[Keys.STREAM_KEEP_ALIVE] ?: true,
            keepScreenAwakeCasting = p[Keys.KEEP_AWAKE_CAST] ?: true,
            hotspotSsid = p[Keys.HOTSPOT_SSID] ?: "",
            hotspotPassword = p[Keys.HOTSPOT_PASSWORD] ?: "",
            defaultPlaybackSpeed = (p[Keys.DEFAULT_SPEED] ?: 1.0f).coerceIn(0.5f, 2.0f),
            defaultVolumeBoost = (p[Keys.DEFAULT_BOOST] ?: 100).coerceIn(100, 200),
            defaultAspectRatio = (p[Keys.DEFAULT_ASPECT] ?: 0).coerceIn(0, 3),
            autoResumePlayback = p[Keys.AUTO_RESUME_PLAY] ?: true,
            subtitleFontSizeSp = (p[Keys.SUB_FONT_SIZE] ?: 18).coerceIn(12, 32),
            subtitleEncoding = SubtitleEncoding.entries.firstOrNull { it.charsetName == encName } ?: SubtitleEncoding.UTF8,
            subtitleTextColorHex = p[Keys.SUB_COLOR] ?: "#FFFFFF",
            subtitleBgOpacity = (p[Keys.SUB_BG_OPACITY] ?: 0.62f).coerceIn(0f, 1f),
            burnedInAutoScale = p[Keys.BURNED_IN_SCALE] ?: true,
            language = AppLanguage.entries.firstOrNull { it.tag == langTag } ?: AppLanguage.SYSTEM,
            themeAccent = AppAccent.entries.firstOrNull { it.key == accentKey } ?: AppAccent.INDIGO_VIOLET,
            liquidGlassEnabled = p[Keys.LIQUID_GLASS] ?: true,
            defaultSearchEngine = SearchEngine.entries.firstOrNull { it.key == seKey } ?: SearchEngine.DUCKDUCKGO,
            safeSearchEnabled = p[Keys.SAFE_SEARCH] ?: true,
            adBlockEnabled = p[Keys.AD_BLOCK] ?: true,
            bookmarksJson = p[Keys.BOOKMARKS] ?: QdmSettings.DEFAULT_BOOKMARKS_JSON
        )
    }

    suspend fun update(transform: (QdmSettings) -> QdmSettings) {
        context.dataStore.edit { p ->
            val u = transform(readSettings(p))
            p[Keys.SIMULTANEOUS] = u.simultaneousDownloads.coerceIn(1, 8)
            p[Keys.THREADS] = u.threadsPerDownload.coerceIn(1, 16)
            p[Keys.MAX_RETRIES] = u.maxRetries.coerceIn(0, 10)
            p[Keys.SPEED_LIMIT] = u.speedLimitKbPerSec.coerceAtLeast(0)
            p[Keys.MIN_CHUNK] = u.minChunkSizeKb.coerceIn(64, 4096)
            p[Keys.WIFI_ONLY] = u.wifiOnly
            p[Keys.FORCE_SINGLE] = u.forceSingleStream
            p[Keys.PAUSE_ON_ERROR] = u.pauseOnError
            p[Keys.AUTO_RESUME] = u.autoResume
            p[Keys.USER_AGENT] = u.userAgent.ifBlank { QdmSettings.DEFAULT_USER_AGENT }
            p[Keys.STREAM_PORT] = u.streamPort.coerceIn(1024, 65535)
            p[Keys.PRE_BUFFER_PCT] = u.preBufferPercent.coerceIn(1, 25)
            p[Keys.STREAM_KEEP_ALIVE] = u.streamKeepAlive
            p[Keys.KEEP_AWAKE_CAST] = u.keepScreenAwakeCasting
            p[Keys.HOTSPOT_SSID] = u.hotspotSsid
            p[Keys.HOTSPOT_PASSWORD] = u.hotspotPassword
            p[Keys.DEFAULT_SPEED] = u.defaultPlaybackSpeed.coerceIn(0.5f, 2.0f)
            p[Keys.DEFAULT_BOOST] = u.defaultVolumeBoost.coerceIn(100, 200)
            p[Keys.DEFAULT_ASPECT] = u.defaultAspectRatio.coerceIn(0, 3)
            p[Keys.AUTO_RESUME_PLAY] = u.autoResumePlayback
            p[Keys.SUB_FONT_SIZE] = u.subtitleFontSizeSp.coerceIn(12, 32)
            p[Keys.SUB_ENCODING] = u.subtitleEncoding.charsetName
            p[Keys.SUB_COLOR] = u.subtitleTextColorHex
            p[Keys.SUB_BG_OPACITY] = u.subtitleBgOpacity.coerceIn(0f, 1f)
            p[Keys.BURNED_IN_SCALE] = u.burnedInAutoScale
            p[Keys.LANGUAGE] = u.language.tag
            p[Keys.ACCENT] = u.themeAccent.key
            p[Keys.LIQUID_GLASS] = u.liquidGlassEnabled
            p[Keys.SEARCH_ENGINE] = u.defaultSearchEngine.key
            p[Keys.SAFE_SEARCH] = u.safeSearchEnabled
            p[Keys.AD_BLOCK] = u.adBlockEnabled
            p[Keys.BOOKMARKS] = u.bookmarksJson
        }
    }

    suspend fun resetAll() {
        context.dataStore.edit { it.clear() }
    }
}
