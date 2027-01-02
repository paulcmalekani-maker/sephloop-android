package com.sephloop.app.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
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

    suspend fun refreshPlaybackUrl(videoId: String, dataSaverEnabled: Boolean = false): String {
        val payload = buildJsonObject {
            put("action", "playback_url")
            put("video_id", videoId)
        }
        // The server returns signed URLs for every available processed rendition.
        // Data Saver chooses the smallest available rendition; normal playback
        // keeps the server's preferred (highest available) playback URL.
        val response = EdgeFunctionGateway().invoke("video-upload-v2", payload)
        val preferredUrl = response["playback_url"]?.jsonPrimitive?.contentOrNull
        if (!dataSaverEnabled) {
            return preferredUrl?.takeIf { it.startsWith("https://") }
                ?: throw IllegalStateException("The secure playback URL was not returned.")
        }

        val renditions = response["playback_renditions"]?.jsonObject
        val dataSaverUrl = listOf("360", "540", "720")
            .firstNotNullOfOrNull { height ->
                renditions?.get(height)?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.startsWith("https://") }
            }
        return dataSaverUrl ?: preferredUrl?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("No secure playback rendition was returned.")
    }
}
