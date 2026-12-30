package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class VideoComment(
    val id: String,
    @SerialName("video_id") val videoId: String,
    @SerialName("user_id") val userId: String,
    val content: String,
    @SerialName("created_at") val createdAt: String
)

class VideoInteractionRepository {
    suspend fun isLiked(videoId: String, userId: String): Boolean =
        SupabaseClientProvider.client
            .from("video_likes")
            .select {
                filter {
                    eq("video_id", videoId)
                    eq("user_id", userId)
                }
                limit(1)
            }
            .decodeList<JsonObject>()
            .isNotEmpty()

    suspend fun toggleLike(videoId: String, userId: String): Boolean {
        return if (isLiked(videoId, userId)) {
            SupabaseClientProvider.client
                .from("video_likes")
                .delete {
                    filter {
                        eq("video_id", videoId)
                        eq("user_id", userId)
                    }
                }
            false
        } else {
            SupabaseClientProvider.client
                .from("video_likes")
                .insert(
                    buildJsonObject {
                        put("video_id", videoId)
                        put("user_id", userId)
                    }
                )
            true
        }
    }

    suspend fun isBookmarked(videoId: String, userId: String): Boolean =
        SupabaseClientProvider.client
            .from("video_bookmarks")
            .select {
                filter {
                    eq("video_id", videoId)
                    eq("user_id", userId)
                }
                limit(1)
            }
            .decodeList<JsonObject>()
            .isNotEmpty()

    suspend fun toggleBookmark(videoId: String, userId: String): Boolean {
        return if (isBookmarked(videoId, userId)) {
            SupabaseClientProvider.client
                .from("video_bookmarks")
                .delete {
                    filter {
                        eq("video_id", videoId)
                        eq("user_id", userId)
                    }
                }
            false
        } else {
            SupabaseClientProvider.client
                .from("video_bookmarks")
                .insert(
                    buildJsonObject {
                        put("video_id", videoId)
                        put("user_id", userId)
                    }
                )
            true
        }
    }

    suspend fun recordView(videoId: String, userId: String) {
        SupabaseClientProvider.client
            .from("video_views")
            .insert(
                buildJsonObject {
                    put("video_id", videoId)
                    put("user_id", userId)
                }
            )
    }

    suspend fun getComments(videoId: String, maxResults: Int = 50): List<VideoComment> =
        SupabaseClientProvider.client
            .from("comments")
            .select {
                filter {
                    eq("video_id", videoId)
                    eq("is_deleted", false)
                }
                order(column = "created_at", order = Order.ASCENDING)
                limit(maxResults.coerceIn(1, 100).toLong())
            }
            .decodeList<VideoComment>()

    suspend fun addComment(videoId: String, userId: String, content: String) {
        val clean = content.trim()
        require(clean.isNotBlank()) { "Write a comment first." }
        require(clean.length <= 2000) { "Comments must be 2,000 characters or fewer." }
        SupabaseClientProvider.client
            .from("comments")
            .insert(
                buildJsonObject {
                    put("video_id", videoId)
                    put("user_id", userId)
                    put("content", clean)
                }
            )
    }
}
