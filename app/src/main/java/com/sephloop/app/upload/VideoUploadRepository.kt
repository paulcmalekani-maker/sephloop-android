package com.sephloop.app.upload

import com.sephloop.app.data.EdgeFunctionGateway
import com.sephloop.app.upload.SelectedPostMedia
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class VideoUploadTicket(
    val videoId: String,
    val uploadUrl: String,
    val contentType: String,
    val coverUploadUrl: String? = null
)

data class VideoUploadStatus(
    val status: String,
    val uploadComplete: Boolean,
    val processingError: String? = null
)

class VideoUploadRepository {
    private val gateway = EdgeFunctionGateway()

    suspend fun createUpload(
        video: SelectedVideo,
        caption: String,
        visibility: String,
        soundId: String? = null,
        coverSizeBytes: Long? = null
    ): VideoUploadTicket {
        val payload = buildJsonObject {
            put("action", "create_upload")
            put("file_size_bytes", video.sizeBytes)
            put("mime_type", video.mimeType)
            put("duration_seconds", video.durationMs / 1000.0)
            put("visibility", visibility)
            put("caption", caption)
            if (!soundId.isNullOrBlank()) put("sound_id", soundId)
            if (video.coverUri != null) {
                put("has_custom_cover", true)
                put("cover_size_bytes", coverSizeBytes ?: 0L)
            }
        }
        val response = gateway.invoke("video-upload-v2", payload)
        val videoId = response["video_id"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service did not return a video ID.")
        val uploadUrl = response["upload_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("The upload service did not return a secure upload link.")
        val coverUploadUrl = response["cover_upload_url"]?.jsonPrimitive?.contentOrNull
        return VideoUploadTicket(videoId, uploadUrl, video.mimeType, coverUploadUrl)
    }

    suspend fun createPost(
        media: SelectedPostMedia,
        caption: String,
        visibility: String
    ): VideoUploadTicket {
        val payload = buildJsonObject {
            put("action", "create_upload")
            put("media_type", media.mediaType)
            put("file_size_bytes", media.sizeBytes)
            put("mime_type", media.mimeType)
            put("duration_seconds", media.durationMs / 1000.0)
            put("visibility", visibility)
            put("caption", caption)
        }
        val response = gateway.invoke("video-upload-v2", payload)
        val mediaId = response["video_id"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The post service did not return a post ID.")
        val uploadUrl = response["upload_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("The storage service did not return a secure upload link.")
        return VideoUploadTicket(mediaId, uploadUrl, media.mimeType)
    }

    suspend fun refreshUpload(videoId: String, contentType: String): VideoUploadTicket? {
        val response = gateway.invoke(
            "video-upload-v2",
            buildJsonObject {
                put("action", "refresh_upload")
                put("video_id", videoId)
            }
        )
        val uploadComplete = response["upload_complete"]?.jsonPrimitive?.contentOrNull == "true"
        val status = response["status"]?.jsonPrimitive?.contentOrNull
        if (uploadComplete || status == "published") return null

        val uploadUrl = response["upload_url"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("The upload service could not restore the video upload.")
        val coverUploadUrl = response["cover_upload_url"]?.jsonPrimitive?.contentOrNull
        return VideoUploadTicket(videoId, uploadUrl, contentType, coverUploadUrl)
    }

    suspend fun completeUpload(videoId: String) {
        val response = gateway.invoke(
            "video-upload-v2",
            buildJsonObject {
                put("action", "complete_upload")
                put("video_id", videoId)
            }
        )
        val status = response["status"]?.jsonPrimitive?.contentOrNull
        val uploadComplete = response["upload_complete"]?.jsonPrimitive?.contentOrNull == "true"
        if (status !in setOf("processing", "published") || !uploadComplete) {
            throw IllegalStateException("The server did not confirm that the video was safely uploaded.")
        }
    }

    suspend fun getUploadStatus(videoId: String): VideoUploadStatus {
        val response = gateway.invoke(
            "video-upload-v2",
            buildJsonObject {
                put("action", "upload_status")
                put("video_id", videoId)
            }
        )
        return VideoUploadStatus(
            status = response["status"]?.jsonPrimitive?.contentOrNull
                ?: throw IllegalStateException("The server did not return the video status."),
            uploadComplete = response["upload_complete"]?.jsonPrimitive?.contentOrNull == "true",
            processingError = response["processing_error"]?.jsonPrimitive?.contentOrNull
        )
    }

    suspend fun deleteVideo(videoId: String) {
        val response = gateway.invoke(
            "video-upload-v2",
            buildJsonObject {
                put("action", "delete_video")
                put("video_id", videoId)
            }
        )
        val deleted = response["deleted"]?.jsonPrimitive?.contentOrNull
        if (deleted != "true") {
            throw IllegalStateException("The server did not confirm video deletion.")
        }
    }
}
