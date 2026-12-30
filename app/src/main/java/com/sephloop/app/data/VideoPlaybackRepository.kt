package com.sephloop.app.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class VideoPlaybackRepository {
    suspend fun refreshPlaybackUrl(videoId: String): String {
        val payload = buildJsonObject {
            put("action", "playback_url")
            put("video_id", videoId)
        }
        val response = EdgeFunctionGateway().invoke("video-upload", payload)
        return response["playback_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("The secure playback URL was not returned.")
    }
}
