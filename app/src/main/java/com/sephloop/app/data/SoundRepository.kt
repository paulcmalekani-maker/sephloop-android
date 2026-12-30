package com.sephloop.app.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class SoundRepository {
    private val gateway = EdgeFunctionGateway()

    suspend fun list(query: String = ""): List<Sound> {
        val response = gateway.invoke("sound-library", buildJsonObject {
            put("action", "list")
            put("limit", 40)
            if (query.isNotBlank()) put("query", query.trim())
        })
        return response["sounds"]?.jsonArray?.map { element ->
            val item = element.jsonObject
            Sound(
                id = item["id"]?.jsonPrimitive?.contentOrNull ?: error("Sound ID missing."),
                sourceVideoId = item["source_video_id"]?.jsonPrimitive?.contentOrNull ?: "",
                creatorId = item["creator_id"]?.jsonPrimitive?.contentOrNull ?: "",
                title = item["title"]?.jsonPrimitive?.contentOrNull ?: "Original sound",
                durationSeconds = item["duration_seconds"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0,
                useCount = item["use_count"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                audioUrl = item["audio_url"]?.jsonPrimitive?.contentOrNull ?: error("Sound audio URL missing.")
            )
        } ?: emptyList()
    }
}
