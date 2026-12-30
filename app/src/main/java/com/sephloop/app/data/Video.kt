package com.sephloop.app.data

import kotlinx.serialization.Serializable

@Serializable
data class Video(
    val id: String,
    val userId: String,
    val caption: String? = null,
    val storageKey: String,
    val playbackUrl: String? = null,
    val thumbnailKey: String? = null,
    val durationSeconds: Double,
    val visibility: String = "public",
    val status: String = "processing",
    val countryCode: String = "ZM",
    val languageCode: String? = null,
    val likeCount: Long = 0,
    val commentCount: Long = 0,
    val viewCount: Long = 0,
    val shareCount: Long = 0,
    val createdAt: String
)
