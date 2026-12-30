package com.sephloop.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Sound(
    val id: String,
    @SerialName("source_video_id") val sourceVideoId: String,
    @SerialName("creator_id") val creatorId: String,
    val title: String,
    @SerialName("duration_seconds") val durationSeconds: Double,
    @SerialName("use_count") val useCount: Long,
    @SerialName("audio_url") val audioUrl: String
)
