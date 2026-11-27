package com.example.samassist

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Live state shared between the voice service and the app's screens. */
object AssistantState {

    enum class Status { OFF, STARTING, LISTENING, THINKING, SPEAKING }

    data class LogEntry(
        val id: Long,
        val heard: String,
        val reply: String? = null,
        val steps: List<String> = emptyList(),
        val viaAi: Boolean = false,
        val pending: Boolean = false
    )

    private val _status = MutableStateFlow(Status.OFF)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _engine = MutableStateFlow("")
    val engine: StateFlow<String> = _engine.asStateFlow()

    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()

    private var nextId = 1L

    fun setStatus(s: Status) {
        _status.value = s
    }

    fun setEngine(text: String) {
        _engine.value = text
    }

    /** Adds a new request to the log and returns its id, for filling in the reply later. */
    @Synchronized
    fun addHeard(text: String, viaAi: Boolean = false, pending: Boolean = false): Long {
        val id = nextId++
        _log.update { (listOf(LogEntry(id, text, viaAi = viaAi, pending = pending)) + it).take(MAX_LOG) }
        return id
    }

    fun complete(id: Long, reply: String?, steps: List<String> = emptyList(), viaAi: Boolean? = null) {
        _log.update { list ->
            list.map {
                if (it.id == id) it.copy(reply = reply, steps = steps, viaAi = viaAi ?: it.viaAi, pending = false) else it
            }
        }
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    private const val MAX_LOG = 50
}
