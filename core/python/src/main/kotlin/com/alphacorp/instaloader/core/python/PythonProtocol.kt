package com.alphacorp.instaloader.core.python

import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.EngineEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json

/** JSON shared with `engine_bridge.py`. Python expects every key to be present. */
internal val PythonJson = Json {
    encodeDefaults = true
    explicitNulls = true
    classDiscriminator = "type"
    ignoreUnknownKeys = true
}

/** Passes events on until the first terminal one and drops everything after it. */
internal class TerminalGuard(private val emit: (EngineEvent) -> Unit) {
    private var ended = false

    /** Counters of the latest progress event, for a failure that Python did not report itself. */
    var lastCounts: Counts = Counts()
        private set

    @Synchronized
    fun send(event: EngineEvent) {
        if (ended) return
        if (event is EngineEvent.Progress) lastCounts = event.counts
        if (event.isTerminal) ended = true
        emit(event)
    }
}

@Serializable
private data class SessionCheckDto(
    val status: String = "unknown",
    val username: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

/** Reads the answer of `engine_bridge.who_am_i`. */
internal fun parseSessionCheck(json: String): SessionCheck {
    val dto = PythonJson.decodeFromString(SessionCheckDto.serializer(), json)
    return when (dto.status) {
        "valid" -> dto.username?.let { SessionCheck.Valid(it, dto.avatarUrl) } ?: SessionCheck.Unknown
        "invalid" -> SessionCheck.Invalid
        else -> SessionCheck.Unknown
    }
}
