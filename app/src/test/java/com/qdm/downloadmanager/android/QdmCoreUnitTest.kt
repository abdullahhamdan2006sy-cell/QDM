package com.qdm.downloadmanager.android

import com.qdm.downloadmanager.android.core.util.FormatUtils
import com.qdm.downloadmanager.android.core.util.StorageRouter
import com.qdm.downloadmanager.android.player.SubtitleParser
import com.qdm.downloadmanager.android.stream.QrGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class QdmCoreUnitTest {

    @Test
    fun formatBytes_threeDecimals_andTilde() {
        assertEquals("310.601 MB", FormatUtils.formatBytes3Decimal((310.601 * 1_048_576).toLong()))
        assertEquals("~1.550 GB", FormatUtils.formatBytes3Decimal((1.550 * 1_073_741_824).toLong(), prefixTilde = true))
        assertEquals("—", FormatUtils.formatBytes3Decimal(-1L))
    }

    @Test
    fun resolveFilename_preservesArabicTitle_overGenericPlaylist() {
        val result = StorageRouter.resolveFileNameAndExtension(
            explicitTitle = "مسلسل_البحر_الحلقة_05",
            contentDisposition = null,
            url = "https://cdn.example.com/160_hd1080b_playlist.m3u8?token=abc",
            mimeType = "application/x-mpegurl",
            isHls = true,
            preferredHlsExt = "mp4"
        )
        assertEquals("مسلسل_البحر_الحلقة_05.mp4", result)
    }

    @Test
    fun resolveFilename_apkNeverSavedAsTxt() {
        val result = StorageRouter.resolveFileNameAndExtension(
            explicitTitle = "QDM_Update.txt",
            contentDisposition = "attachment; filename*=UTF-8''QDM_v1.apk",
            url = "https://example.com/download?id=42",
            mimeType = "application/vnd.android.package-archive",
            isHls = false
        )
        assertEquals("QDM_v1.apk", result)
    }

    @Test
    fun routeFolder_platformsAndCategories() {
        assertEquals("Downloads/QDM/FaselHD", StorageRouter.routeFolder("https://faselhd.club/stream.m3u8", "ep1.mp4"))
        assertEquals("Downloads/QDM/YouTube", StorageRouter.routeFolder("https://youtu.be/xyz", "clip.mp4"))
        assertEquals("Downloads/QDM/Programs", StorageRouter.routeFolder("https://example.com/app", "tool.apk"))
        assertEquals("Downloads/QDM/Compressed", StorageRouter.routeFolder("https://example.com/a", "bundle.zip"))
    }

    @Test
    fun subtitleParser_parsesSrtAndWindows1256Arabic() {
        val arabic = "1\r\n00:00:01,000 --> 00:00:04,500\r\nمرحباً بك في QDM\r\n"
        val winBytes = arabic.toByteArray(Charset.forName("windows-1256"))
        val decoded = SubtitleParser.decodeBytes(winBytes)
        val cues = SubtitleParser.parse(decoded)
        assertEquals(1, cues.size)
        assertTrue(cues.first().text.contains("مرحباً"))
        assertEquals(cues.first(), SubtitleParser.findActiveCue(cues, 2000L, 0L))
    }

    @Test
    fun wifiQrPayload_escapesSpecialChars() {
        val payload = QrGenerator.buildWifiPayload("My;Hotspot", "p@ss:word")
        assertEquals("WIFI:T:WPA;S:My\\;Hotspot;P:p@ss\\:word;;", payload)
    }
}
