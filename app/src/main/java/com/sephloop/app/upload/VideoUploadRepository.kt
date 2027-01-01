package com.sephloop.app.upload

import com.sephloop.app.data.EdgeFunctionGateway
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class VideoUploadTicket(
    val videoId: String,
    val uploadUrl: String,
    val contentType: String,
    val watermarkedUploadUrl: String,
    val thumbnailUploadUrl: String,
    val coverUploadUrl: String? = null
)

class VideoUploadRepository {
    private val gateway = EdgeFunctionGateway()

    suspend fun createUpload(
        video: SelectedVideo,
        caption: String,
        visibility: String,
        soundId: String? = null,
        watermarkedSizeBytes: Long,
        thumbnailSizeBytes: Long
    ): VideoUploadTicket {
        val payload = buildJsonObject {
            put("action", "create_upload")
            put("file_size_bytes", video.sizeBytes)
            put("mime_type", video.mimeType)
            put("duration_seconds", video.durationMs / 1000.0)
            put("watermarked_size_bytes", watermarkedSizeBytes)
            put("thumbnail_size_bytes", thumbnailSizeBytes)
            put("visibility", visibility)
            put("caption", caption)
            if (!soundId.isNullOrBlank()) put("sound_id", soundId)
            if (video.coverUri != null) put("has_custom_cover", true)
        }
        val response = gateway.invoke("video-upload-v2", payload)
        val videoId = response["video_id"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service did not return a video ID.")
        val uploadUrl = response["upload_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service did not return an upload URL.")
        val watermarkedUploadUrl = response["watermarked_upload_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service did not return a watermarked download URL.")
        val thumbnailUploadUrl = response["thumbnail_upload_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service did not return a thumbnail URL.")
        val coverUploadUrl = response["cover_upload_url"]?.jsonPrimitive?.contentOrNull
        return VideoUploadTicket(videoId, uploadUrl, video.mimeType, watermarkedUploadUrl, thumbnailUploadUrl, coverUploadUrl)
    }

    suspend fun refreshUpload(videoId: String, contentType: String): VideoUploadTicket? {
        val response = gateway.invoke(
            "video-upload-v2",
            buildJsonObject {
                put("action", "refresh_upload")
                put("video_id", videoId)
            }
        )
        val status = response["status"]?.jsonPrimitive?.contentOrNull
        if (status == "published") return null
        val uploadUrl = response["upload_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service could not restore the source upload.")
        val watermarkedUrl = response["watermarked_upload_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service could not restore the download upload.")
        val thumbnailUrl = response["thumbnail_upload_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The upload service could not restore the thumbnail upload.")
        return VideoUploadTicket(videoId, uploadUrl, contentType, watermarkedUrl, thumbnailUrl)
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
        if (status != "published") {
            throw IllegalStateException("The server did not confirm that all video files were verified and published.")
        }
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
