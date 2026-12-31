package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class FollowRepository {
    suspend fun toggleFollow(followerId: String, followingId: String): Boolean {
        if (isFollowing(followerId, followingId)) {
            unfollow(followerId, followingId)
            return false
        }
        followOrRequest(followerId, followingId)
        return isFollowing(followerId, followingId)
    }

    suspend fun isFollowing(followerId: String, followingId: String): Boolean {
        return SupabaseClientProvider.client
            .from("follows")
            .select {
                filter {
                    eq("follower_id", followerId)
                    eq("following_id", followingId)
                }
                limit(1)
            }
            .decodeList<JsonObject>()
            .isNotEmpty()
    }

    suspend fun getStatus(followerId: String, followingId: String): FollowStatus {
        if (followerId == followingId) return FollowStatus.NONE
        if (isFollowing(followerId, followingId)) return FollowStatus.FOLLOWING
        val pending = SupabaseClientProvider.client
            .from("follow_requests")
            .select {
                filter {
                    eq("follower_id", followerId)
                    eq("following_id", followingId)
                    eq("status", "pending")
                }
                limit(1)
            }
            .decodeList<FollowRequest>()
            .isNotEmpty()
        return if (pending) FollowStatus.REQUESTED else FollowStatus.NONE
    }

    suspend fun followOrRequest(followerId: String, followingId: String): FollowStatus {
        require(followerId != followingId) { "You cannot follow your own account." }
        val target = ProfileRepository().getProfile(followingId)
            ?: throw IllegalStateException("This creator could not be found.")

        if (!target.isPrivate) {
            SupabaseClientProvider.client
                .from("follow_requests")
                .delete {
                    filter {
                        eq("follower_id", followerId)
                        eq("following_id", followingId)
                        eq("status", "rejected")
                    }
                }
            SupabaseClientProvider.client
                .from("follow_requests")
                .delete {
                    filter {
                        eq("follower_id", followerId)
                        eq("following_id", followingId)
                        eq("status", "pending")
                    }
                }
            if (!isFollowing(followerId, followingId)) {
                SupabaseClientProvider.client
                    .from("follows")
                    .insert(
                        buildJsonObject {
                            put("follower_id", followerId)
                            put("following_id", followingId)
                        }
                    )
            }
            return FollowStatus.FOLLOWING
        }

        val currentStatus = getStatus(followerId, followingId)
        if (currentStatus == FollowStatus.FOLLOWING ||
            currentStatus == FollowStatus.REQUESTED
        ) return currentStatus

        SupabaseClientProvider.client
            .from("follow_requests")
            .delete {
                filter {
                    eq("follower_id", followerId)
                    eq("following_id", followingId)
                    eq("status", "rejected")
                }
            }
        SupabaseClientProvider.client
            .from("follow_requests")
            .insert(
                buildJsonObject {
                    put("follower_id", followerId)
                    put("following_id", followingId)
                    put("status", "pending")
                }
            )
        return FollowStatus.REQUESTED
    }

    suspend fun unfollow(followerId: String, followingId: String) {
        SupabaseClientProvider.client
            .from("follows")
            .delete {
                filter {
                    eq("follower_id", followerId)
                    eq("following_id", followingId)
                }
            }
    }

    suspend fun cancelRequest(followerId: String, followingId: String) {
        SupabaseClientProvider.client
            .from("follow_requests")
            .delete {
                filter {
                    eq("follower_id", followerId)
                    eq("following_id", followingId)
                    eq("status", "pending")
                }
            }
    }

    suspend fun getIncomingRequests(userId: String): List<FollowRequest> {
        return SupabaseClientProvider.client
            .from("follow_requests")
            .select {
                filter {
                    eq("following_id", userId)
                    eq("status", "pending")
                }
            }
            .decodeList<FollowRequest>()
    }

    suspend fun acceptRequest(ownerId: String, followerId: String) {
        SupabaseClientProvider.client
            .from("follow_requests")
            .update({
                set("status", "accepted")
            }) {
                filter {
                    eq("following_id", ownerId)
                    eq("follower_id", followerId)
                    eq("status", "pending")
                }
            }
    }

    suspend fun rejectRequest(ownerId: String, followerId: String) {
        SupabaseClientProvider.client
            .from("follow_requests")
            .update({
                set("status", "rejected")
            }) {
                filter {
                    eq("following_id", ownerId)
                    eq("follower_id", followerId)
                    eq("status", "pending")
                }
            }
    }
}
