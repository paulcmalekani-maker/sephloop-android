package com.sephloop.app.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class VideoDownloadRepository {
    suspend fun getDownloadUrl(videoId: String): String {
        val payload = buildJsonObject {
            put("action", "download_url")
            put("video_id", videoId)
        }
        val response = EdgeFunctionGateway().invoke("video-upload", payload)
        return response["download_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException(
                "The watermarked download is not ready yet. Please try again shortly."
            )
    }
}
