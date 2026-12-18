package com.qdm.downloadmanager.android.core.engine

import com.qdm.downloadmanager.android.data.model.LiveProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-memory ~120ms progress bus separating high-frequency UI telemetry from Room DB writes (~1.5s).
 */
class LiveProgressBus {
    private val _progress = MutableStateFlow<Map<Long, LiveProgress>>(emptyMap())
    val progress: StateFlow<Map<Long, LiveProgress>> = _progress.asStateFlow()

    fun emit(item: LiveProgress) {
        _progress.update { current ->
            val next = current.toMutableMap()
            next[item.taskId] = item
            next
        }
    }

    fun remove(taskId: Long) {
        _progress.update { current ->
            if (!current.containsKey(taskId)) current
            else current.toMutableMap().apply { remove(taskId) }
        }
    }

    fun get(taskId: Long): LiveProgress? = _progress.value[taskId]
}
