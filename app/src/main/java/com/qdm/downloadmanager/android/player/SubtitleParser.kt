package com.qdm.downloadmanager.android.player

import java.nio.charset.Charset

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

object SubtitleParser {

    /**
     * Decodes SRT/VTT bytes automatically handling UTF-8 (with BOM) and Windows-1256 Arabic RTL encoding.
     */
    fun decodeBytes(raw: ByteArray): String {
        if (raw.size >= 3 && raw[0] == 0xEF.toByte() && raw[1] == 0xBB.toByte() && raw[2] == 0xBF.toByte()) {
            return String(raw, 3, raw.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(raw, Charsets.UTF_8)
        val hasReplacement = utf8.count { it == '\uFFFD' }
        return if (hasReplacement > 2) {
            runCatching { String(raw, Charset.forName("windows-1256")) }.getOrDefault(utf8)
        } else {
            utf8
        }
    }

    fun parse(content: String): List<SubtitleCue> {
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        val blocks = normalized.split(Regex("\n{2,}"))
        val cues = mutableListOf<SubtitleCue>()
        val timeRegex = Regex("""(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})""")

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty() || lines.first().startsWith("WEBVTT")) continue
            val timeIdx = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeIdx < 0) continue
            val m = timeRegex.find(lines[timeIdx]) ?: continue
            val startMs = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val endMs = toMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            val text = lines.drop(timeIdx + 1).joinToString("\n")
                .replace(Regex("<[^>]+>"), "")
                .trim()
            if (text.isNotBlank() && endMs > startMs) {
                cues += SubtitleCue(startMs, endMs, text)
            }
        }
        return cues.sortedBy { it.startMs }
    }

    fun findActiveCue(cues: List<SubtitleCue>, positionMs: Long, syncOffsetMs: Long): SubtitleCue? {
        if (cues.isEmpty()) return null
        val adjusted = positionMs - syncOffsetMs
        return cues.firstOrNull { adjusted in it.startMs..it.endMs }
    }

    private fun toMs(hOpt: String, m: String, s: String, ms: String): Long {
        val hours = hOpt.trimEnd(':').toLongOrNull() ?: 0L
        val mins = m.toLongOrNull() ?: 0L
        val secs = s.toLongOrNull() ?: 0L
        val millis = ms.toLongOrNull() ?: 0L
        return hours * 3_600_000L + mins * 60_000L + secs * 1000L + millis
    }
}
