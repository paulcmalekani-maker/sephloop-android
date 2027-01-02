package com.sephloop.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class VideoCreator(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("is_verified") val isVerified: Boolean = false
)

@Serializable
data class Video(
    val id: String,
    @SerialName("user_id") val userId: String,
    val caption: String? = null,
    @SerialName("storage_key") val storageKey: String,
    @SerialName("playback_url") val playbackUrl: String? = null,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerialName("thumbnail_key") val thumbnailKey: String? = null,
    @SerialName("sound_id") val soundId: String? = null,
    @SerialName("media_type") val mediaType: String = "video",
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    val visibility: String = "public",
    val status: String = "processing",
    @SerialName("country_code") val countryCode: String = "ZM",
    @SerialName("language_code") val languageCode: String? = null,
    @SerialName("like_count") val likeCount: Long = 0,
    @SerialName("comment_count") val commentCount: Long = 0,
    @SerialName("view_count") val viewCount: Long = 0,
    @SerialName("share_count") val shareCount: Long = 0,
    @SerialName("bookmark_count") val bookmarkCount: Long = 0,
    @SerialName("created_at") val createdAt: String,
    val creator: VideoCreator? = null
)

@Serializable
data class VideoFeedPage(
    val mode: String,
    val videos: List<Video>,
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false
)
