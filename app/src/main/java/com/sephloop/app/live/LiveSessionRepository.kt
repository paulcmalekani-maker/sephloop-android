package com.sephloop.app.live

import com.sephloop.app.data.EdgeFunctionGateway
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class LiveSessionCredentials(
    val sessionId: String,
    val roomName: String,
    val title: String,
    val serverUrl: String,
    val participantToken: String,
    val role: String
) {
    val isHost: Boolean get() = role == "host"
}

class LiveSessionRepository(
    private val gateway: EdgeFunctionGateway = EdgeFunctionGateway()
) {
    suspend fun startLive(
        title: String,
        visibility: String = "public",
        category: String? = null,
        maxViewers: Int = 100
    ): LiveSessionCredentials {
        require(title.isNotBlank() && title.length <= 100) { "Enter a Live title between 1 and 100 characters." }
        require(visibility in setOf("public", "followers", "private")) { "Choose a valid Live audience." }

        val payload = buildJsonObject {
            put("action", "start")
            put("title", title.trim())
            put("visibility", visibility)
            if (!category.isNullOrBlank()) put("category", category.trim().take(50))
            put("max_viewers", maxViewers.coerceIn(1, 1000))
        }
        return parseCredentials(gateway.invoke("live-token", payload))
    }

    suspend fun joinLive(sessionId: String): LiveSessionCredentials {
        require(sessionId.isNotBlank()) { "A Live session is required." }
        val payload = buildJsonObject {
            put("action", "join")
            put("live_session_id", sessionId)
        }
        return parseCredentials(gateway.invoke("live-token", payload))
    }

    suspend fun endLive(sessionId: String) {
        val response = gateway.invoke(
            "live-token",
            buildJsonObject {
                put("action", "end")
                put("live_session_id", sessionId)
            }
        )
        val status = response["status"]?.jsonPrimitive?.contentOrNull
        check(status == "ended") { "The server did not confirm that the Live session ended." }
    }

    private fun parseCredentials(response: kotlinx.serialization.json.JsonObject): LiveSessionCredentials {
        fun required(name: String): String =
            response[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("The Live service did not return $name.")

        return LiveSessionCredentials(
            sessionId = required("live_session_id"),
            roomName = required("room_name"),
            title = required("title"),
            serverUrl = required("server_url"),
            participantToken = required("participant_token"),
            role = required("role")
        )
    }
}
