package com.sephloop.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class FollowRequest(
    @SerialName("follower_id") val followerId: String,
    @SerialName("following_id") val followingId: String,
    val status: String = "pending",
    @SerialName("created_at") val createdAt: String? = null
)

enum class FollowStatus {
    NONE,
    REQUESTED,
    FOLLOWING
}
