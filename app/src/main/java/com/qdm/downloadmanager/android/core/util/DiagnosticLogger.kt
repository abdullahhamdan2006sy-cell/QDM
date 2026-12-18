package com.qdm.downloadmanager.android.core.util

import com.qdm.downloadmanager.android.data.db.DiagnosticLogEntity
import com.qdm.downloadmanager.android.data.db.QdmDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticLogger(private val dao: QdmDao) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun info(tag: String, message: String, detail: String? = null) = log("INFO", tag, message, detail)
    fun warn(tag: String, message: String, detail: String? = null) = log("WARN", tag, message, detail)
    fun error(tag: String, message: String, detail: String? = null) = log("ERROR", tag, message, detail)

    private fun log(level: String, tag: String, message: String, detail: String?) {
        scope.launch {
            runCatching {
                dao.insertLog(
                    DiagnosticLogEntity(
                        level = level,
                        tag = tag,
                        message = message,
                        detail = detail
                    )
                )
            }
        }
    }

    fun formatLogsAsText(logs: List<DiagnosticLogEntity>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return buildString {
            appendLine("QDM v1.0.0 Diagnostics Log")
            appendLine("Generated: ${fmt.format(Date())}")
            appendLine("Entries: ${logs.size}")
            appendLine("----------------------------------------")
            logs.forEach { entry ->
                appendLine("[${fmt.format(Date(entry.timestamp))}] ${entry.level}/${entry.tag}: ${entry.message}")
                if (!entry.detail.isNullOrBlank()) {
                    appendLine(entry.detail)
                }
            }
        }
    }

    fun exportToFile(targetDir: File, logs: List<DiagnosticLogEntity>): File {
        if (!targetDir.exists()) targetDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(targetDir, "QDM_Diagnostics_$stamp.txt")
        out.writeText(formatLogsAsText(logs), Charsets.UTF_8)
        return out
    }
}

object HeaderCodec {
    fun toJson(headers: Map<String, String>): String {
        val obj = JSONObject()
        headers.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) obj.put(k, v) }
        return obj.toString()
    }

    fun fromJson(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(json)
            buildMap {
                obj.keys().forEach { key ->
                    val value = obj.optString(key)
                    if (key.isNotBlank() && value.isNotBlank()) put(key, value)
                }
            }
        }.getOrDefault(emptyMap())
    }
}
