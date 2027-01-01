package com.sephloop.app.data

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class VideoDownloadRepository {
    suspend fun getDownloadUrl(videoId: String): String? {
        val payload = buildJsonObject {
            put("action", "download_url")
            put("video_id", videoId)
        }
        // Upload, playback and download now share the same deployed v2 contract.
        val response = EdgeFunctionGateway().invoke("video-upload-v2", payload)
        if (response["status"]?.jsonPrimitive?.contentOrNull == "failed") {
            val message = response["message"]?.jsonPrimitive?.contentOrNull
            throw IllegalStateException(
                message ?: "The watermarked download could not be prepared. Please try again later."
            )
        }
        if (response["ready"]?.jsonPrimitive?.contentOrNull == "false") return null
        return response["download_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("The prepared video download link is unavailable.")
    }
}
