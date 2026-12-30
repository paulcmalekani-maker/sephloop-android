package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class FollowRepository {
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
            .decodeList<kotlinx.serialization.json.JsonObject>()
            .isNotEmpty()
    }

    suspend fun follow(followerId: String, followingId: String) {
        require(followerId != followingId) { "You cannot follow your own account." }
        SupabaseClientProvider.client
            .from("follows")
            .insert(
                buildJsonObject {
                    put("follower_id", followerId)
                    put("following_id", followingId)
                }
            )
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

    suspend fun toggleFollow(followerId: String, followingId: String): Boolean {
        return if (isFollowing(followerId, followingId)) {
            unfollow(followerId, followingId)
            false
        } else {
            follow(followerId, followingId)
            true
        }
    }
}
