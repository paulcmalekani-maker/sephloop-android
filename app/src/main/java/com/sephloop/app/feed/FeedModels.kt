package com.sephloop.app.feed

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class FeedTab(val label: String, val backendKey: String) {
    FOR_YOU("For You", "for_you"),
    FOLLOWING("Following", "following"),
    FRIENDS("Friends", "friends"),
    TRENDING("Trending", "trending")
}

@Serializable
data class VideoCreator(
    val id: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null
)

@Serializable
data class FeedVideo(
    val id: String,
    val caption: String? = null,
    @SerialName("playback_url") val playbackUrl: String,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerialName("view_count") val viewCount: Long = 0,
    @SerialName("like_count") val likeCount: Long = 0,
    @SerialName("comment_count") val commentCount: Long = 0,
    val creator: VideoCreator? = null
)

@Serializable
data class VideoFeedPage(
    val videos: List<FeedVideo> = emptyList(),
    val cursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false
)
