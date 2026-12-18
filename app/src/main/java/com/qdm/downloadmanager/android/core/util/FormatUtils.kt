package com.qdm.downloadmanager.android.core.util

import java.util.Locale

object FormatUtils {

    /**
     * Exact 3-decimal byte formatter (e.g., "310.601 MB", "1.550 GB") using US digits for LTR tabular alignment.
     */
    fun formatBytes3Decimal(bytes: Long, prefixTilde: Boolean = false): String {
        if (bytes < 0L) return "—"
        val prefix = if (prefixTilde) "~" else ""
        val value = bytes.toDouble()
        return when {
            value >= 1_073_741_824.0 -> String.format(Locale.US, "%s%.3f GB", prefix, value / 1_073_741_824.0)
            value >= 1_048_576.0 -> String.format(Locale.US, "%s%.3f MB", prefix, value / 1_048_576.0)
            value >= 1_024.0 -> String.format(Locale.US, "%s%.3f KB", prefix, value / 1_024.0)
            else -> "${prefix}${bytes} B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0.00 MB/s"
        val v = bytesPerSec.toDouble()
        return when {
            v >= 1_073_741_824.0 -> String.format(Locale.US, "%.2f GB/s", v / 1_073_741_824.0)
            v >= 1_048_576.0 -> String.format(Locale.US, "%.2f MB/s", v / 1_048_576.0)
            v >= 1_024.0 -> String.format(Locale.US, "%.1f KB/s", v / 1_024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    fun formatEta(seconds: Long): String {
        if (seconds < 0L) return "—"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun formatDurationMs(durationMs: Long): String {
        if (durationMs <= 0L) return "00:00"
        return formatEta(durationMs / 1000L)
    }

    fun formatPercent(downloaded: Long, total: Long): Float {
        if (total <= 0L) return 0f
        return (downloaded.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun formatPercentLabel(downloaded: Long, total: Long): String {
        if (total <= 0L) return "—"
        val pct = (downloaded.toDouble() / total.toDouble() * 100.0).coerceIn(0.0, 100.0)
        return String.format(Locale.US, "%.1f%%", pct)
    }
}
