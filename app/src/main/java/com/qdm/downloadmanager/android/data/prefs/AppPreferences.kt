package com.qdm.downloadmanager.android.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.qdm.downloadmanager.android.data.model.AppLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "qdm_settings")

data class QdmSettings(
    val language: AppLanguage = AppLanguage.SYSTEM,
    val simultaneousDownloads: Int = 3,
    val threadsPerDownload: Int = 8,
    val speedLimitKbPerSec: Int = 0,
    val minChunkSizeKb: Int = 256,
    val maxRetries: Int = 5,
    val pauseOnError: Boolean = false,
    val autoResume: Boolean = true,
    val userAgent: String = DEFAULT_USER_AGENT,
    val hotspotSsid: String = "",
    val hotspotPassword: String = "",
    val safeSearchEnabled: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val burnedInAutoScale: Boolean = true
) {
    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; SM-A556B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}

class AppPreferences(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val SIMULTANEOUS = intPreferencesKey("simultaneous_downloads")
        val THREADS = intPreferencesKey("threads_per_download")
        val SPEED_LIMIT = intPreferencesKey("speed_limit_kb")
        val MIN_CHUNK = intPreferencesKey("min_chunk_kb")
        val MAX_RETRIES = intPreferencesKey("max_retries")
        val PAUSE_ON_ERROR = booleanPreferencesKey("pause_on_error")
        val AUTO_RESUME = booleanPreferencesKey("auto_resume")
        val USER_AGENT = stringPreferencesKey("user_agent")
        val HOTSPOT_SSID = stringPreferencesKey("hotspot_ssid")
        val HOTSPOT_PASSWORD = stringPreferencesKey("hotspot_password")
        val SAFE_SEARCH = booleanPreferencesKey("safe_search")
        val AD_BLOCK = booleanPreferencesKey("ad_block")
        val BURNED_IN_SCALE = booleanPreferencesKey("burned_in_auto_scale")
    }

    val settingsFlow: Flow<QdmSettings> = context.dataStore.data.map { prefs ->
        val langTag = prefs[Keys.LANGUAGE] ?: ""
        val lang = AppLanguage.entries.firstOrNull { it.tag == langTag } ?: AppLanguage.SYSTEM
        QdmSettings(
            language = lang,
            simultaneousDownloads = (prefs[Keys.SIMULTANEOUS] ?: 3).coerceIn(1, 8),
            threadsPerDownload = (prefs[Keys.THREADS] ?: 8).coerceIn(1, 16),
            speedLimitKbPerSec = (prefs[Keys.SPEED_LIMIT] ?: 0).coerceAtLeast(0),
            minChunkSizeKb = (prefs[Keys.MIN_CHUNK] ?: 256).coerceIn(64, 4096),
            maxRetries = (prefs[Keys.MAX_RETRIES] ?: 5).coerceIn(1, 20),
            pauseOnError = prefs[Keys.PAUSE_ON_ERROR] ?: false,
            autoResume = prefs[Keys.AUTO_RESUME] ?: true,
            userAgent = prefs[Keys.USER_AGENT] ?: QdmSettings.DEFAULT_USER_AGENT,
            hotspotSsid = prefs[Keys.HOTSPOT_SSID] ?: "",
            hotspotPassword = prefs[Keys.HOTSPOT_PASSWORD] ?: "",
            safeSearchEnabled = prefs[Keys.SAFE_SEARCH] ?: true,
            adBlockEnabled = prefs[Keys.AD_BLOCK] ?: true,
            burnedInAutoScale = prefs[Keys.BURNED_IN_SCALE] ?: true
        )
    }

    suspend fun update(transform: (QdmSettings) -> QdmSettings) {
        context.dataStore.edit { prefs ->
            val current = QdmSettings(
                language = AppLanguage.entries.firstOrNull { it.tag == (prefs[Keys.LANGUAGE] ?: "") }
                    ?: AppLanguage.SYSTEM,
                simultaneousDownloads = prefs[Keys.SIMULTANEOUS] ?: 3,
                threadsPerDownload = prefs[Keys.THREADS] ?: 8,
                speedLimitKbPerSec = prefs[Keys.SPEED_LIMIT] ?: 0,
                minChunkSizeKb = prefs[Keys.MIN_CHUNK] ?: 256,
                maxRetries = prefs[Keys.MAX_RETRIES] ?: 5,
                pauseOnError = prefs[Keys.PAUSE_ON_ERROR] ?: false,
                autoResume = prefs[Keys.AUTO_RESUME] ?: true,
                userAgent = prefs[Keys.USER_AGENT] ?: QdmSettings.DEFAULT_USER_AGENT,
                hotspotSsid = prefs[Keys.HOTSPOT_SSID] ?: "",
                hotspotPassword = prefs[Keys.HOTSPOT_PASSWORD] ?: "",
                safeSearchEnabled = prefs[Keys.SAFE_SEARCH] ?: true,
                adBlockEnabled = prefs[Keys.AD_BLOCK] ?: true,
                burnedInAutoScale = prefs[Keys.BURNED_IN_SCALE] ?: true
            )
            val updated = transform(current)
            prefs[Keys.LANGUAGE] = updated.language.tag
            prefs[Keys.SIMULTANEOUS] = updated.simultaneousDownloads.coerceIn(1, 8)
            prefs[Keys.THREADS] = updated.threadsPerDownload.coerceIn(1, 16)
            prefs[Keys.SPEED_LIMIT] = updated.speedLimitKbPerSec.coerceAtLeast(0)
            prefs[Keys.MIN_CHUNK] = updated.minChunkSizeKb.coerceIn(64, 4096)
            prefs[Keys.MAX_RETRIES] = updated.maxRetries.coerceIn(1, 20)
            prefs[Keys.PAUSE_ON_ERROR] = updated.pauseOnError
            prefs[Keys.AUTO_RESUME] = updated.autoResume
            prefs[Keys.USER_AGENT] = updated.userAgent.ifBlank { QdmSettings.DEFAULT_USER_AGENT }
            prefs[Keys.HOTSPOT_SSID] = updated.hotspotSsid
            prefs[Keys.HOTSPOT_PASSWORD] = updated.hotspotPassword
            prefs[Keys.SAFE_SEARCH] = updated.safeSearchEnabled
            prefs[Keys.AD_BLOCK] = updated.adBlockEnabled
            prefs[Keys.BURNED_IN_SCALE] = updated.burnedInAutoScale
        }
    }
}
