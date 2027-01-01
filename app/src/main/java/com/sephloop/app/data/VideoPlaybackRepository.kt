package com.sephloop.app.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class VideoPlaybackRepository {
    suspend fun refreshThumbnailUrl(videoId: String): String {
        val payload = buildJsonObject {
            put("action", "playback_url")
            put("video_id", videoId)
        }
        val response = EdgeFunctionGateway().invoke("video-upload-v2", payload)
        return response["thumbnail_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("The secure image URL was not returned.")
    }
    suspend fun refreshPlaybackUrl(videoId: String): String {
        val payload = buildJsonObject {
            put("action", "playback_url")
            put("video_id", videoId)
        }
        // Use the same current backend as uploads instead of the legacy v1 function.
        val response = EdgeFunctionGateway().invoke("video-upload-v2", payload)
        return response["playback_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("The secure playback URL was not returned.")
    }
}
