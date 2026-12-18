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

    @Test
    fun telemetry_neverFakesSpeedOrEtaAtZeroBytes() {
        assertEquals(0L, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.computeRealSpeed(0L, 5000L))
        assertEquals(0L, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.computeRealSpeed(1024L, 0L))
        assertEquals(-1L, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.computeRealEta(0L, 10000L, 500L))
        assertEquals(-1L, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.computeRealEta(500L, 10000L, 0L))
        assertEquals(18L, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.computeRealEta(1000L, 10000L, 500L))
    }

    @Test
    fun telemetry_stallTimeoutTripsOnlyAtZeroBytesAfter15s() {
        assertEquals(false, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.shouldTripStallTimeout(0L, 14_999L))
        assertEquals(true, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.shouldTripStallTimeout(0L, 15_000L))
        assertEquals(false, com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.shouldTripStallTimeout(1L, 30_000L))
    }

    @Test
    fun telemetry_parseByteRange64_handlesOver10GbWithoutOverflow() {
        val tenGb = 10L * 1024L * 1024L * 1024L
        val fiveGb = 5L * 1024L * 1024L * 1024L
        val r1 = com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.parseByteRange64("bytes=$fiveGb-", tenGb)
        assertEquals(fiveGb..(tenGb - 1L), r1)

        val r2 = com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.parseByteRange64("bytes=0-1048575", tenGb)
        assertEquals(0L..1048575L, r2)

        val invalid = com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.parseByteRange64("bytes=$tenGb-", tenGb)
        assertEquals(null, invalid)
    }

    @Test
    fun telemetry_explainsHttpErrorCodesClearly() {
        assertTrue(com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.explainHttpCode(403).contains("403"))
        assertTrue(com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.explainHttpCode(404).contains("404"))
        assertTrue(com.qdm.downloadmanager.android.core.engine.DownloadTelemetry.explainHttpCode(502).contains("502"))
    }
}
