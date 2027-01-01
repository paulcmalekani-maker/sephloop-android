package com.sephloop.app.data

import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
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
    @SerialName("parent_id") val parentId: String? = null,
    val body: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("like_count") val likeCount: Long = 0,
    @SerialName("is_pinned") val isPinned: Boolean = false,
    @SerialName("is_deleted") val isDeleted: Boolean = false,
    @SerialName("pending_sync") val pendingSync: Boolean = false
)

@Serializable
private data class CommentLike(
    @SerialName("comment_id") val commentId: String
)

class VideoInteractionRepository {
    suspend fun isLiked(videoId: String, userId: String): Boolean {
        val value = runCatching {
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
        }.getOrElse { return OfflineCache.readInteraction("like", userId, videoId) ?: false }
        OfflineCache.saveInteraction("like", userId, videoId, value)
        return value
    }

    suspend fun toggleLike(videoId: String, userId: String): Boolean {
        val current = runCatching { isLiked(videoId, userId) }
            .getOrElse { OfflineCache.readInteraction("like", userId, videoId) ?: false }
        val desired = !current
        OfflineCache.saveInteraction("like", userId, videoId, desired)
        try {
            if (desired) {
                SupabaseClientProvider.client.from("video_likes").insert(
                    buildJsonObject {
                        put("video_id", videoId)
                        put("user_id", userId)
                    }
                )
            } else {
                SupabaseClientProvider.client.from("video_likes").delete {
                    filter {
                        eq("video_id", videoId)
                        eq("user_id", userId)
                    }
                }
            }
        } catch (_: Exception) {
            OfflineActionQueue.enqueue(
                PendingOfflineAction(type = "like", userId = userId, targetId = videoId, desired = desired)
            )
        }
        return desired
    }

    suspend fun isBookmarked(videoId: String, userId: String): Boolean {
        val value = runCatching {
            SupabaseClientProvider.client
                .from("bookmarks")
                .select {
                    filter {
                        eq("video_id", videoId)
                        eq("user_id", userId)
                    }
                    limit(1)
                }
                .decodeList<JsonObject>()
                .isNotEmpty()
        }.getOrElse { return OfflineCache.readInteraction("bookmark", userId, videoId) ?: false }
        OfflineCache.saveInteraction("bookmark", userId, videoId, value)
        return value
    }

    suspend fun toggleBookmark(videoId: String, userId: String): Boolean {
        val current = runCatching { isBookmarked(videoId, userId) }
            .getOrElse { OfflineCache.readInteraction("bookmark", userId, videoId) ?: false }
        val desired = !current
        OfflineCache.saveInteraction("bookmark", userId, videoId, desired)
        try {
            if (desired) {
                SupabaseClientProvider.client.from("bookmarks").insert(
                    buildJsonObject {
                        put("video_id", videoId)
                        put("user_id", userId)
                    }
                )
            } else {
                SupabaseClientProvider.client.from("bookmarks").delete {
                    filter {
                        eq("video_id", videoId)
                        eq("user_id", userId)
                    }
                }
            }
        } catch (_: Exception) {
            OfflineActionQueue.enqueue(
                PendingOfflineAction(type = "bookmark", userId = userId, targetId = videoId, desired = desired)
            )
        }
        return desired
    }

    suspend fun recordView(videoId: String, visitId: String) {
        SupabaseClientProvider.client.postgrest.rpc(
            "record_video_view",
            buildJsonObject {
                put("p_video_id", videoId)
                put("p_visit_id", visitId)
            }
        )
    }

    suspend fun recordWatch(videoId: String, watchedSeconds: Double, completed: Boolean = false) {
        if (watchedSeconds <= 0.0 && !completed) return
        SupabaseClientProvider.client.postgrest.rpc(
            "record_video_watch",
            buildJsonObject {
                put("p_video_id", videoId)
                put("p_watched_seconds", watchedSeconds.coerceAtLeast(0.0))
                put("p_completed", completed)
            }
        )
    }

    suspend fun getComments(
        videoId: String,
        maxResults: Int = 100,
        sortBy: String = "newest"
    ): List<VideoComment> {
        val cached = OfflineCache.readComments(videoId)
        if (!NetworkStatus.online.value) return cached.take(maxResults.coerceIn(1, 200))
        return try {
            val remote = SupabaseClientProvider.client
                .from("comments")
                .select {
                    filter { eq("video_id", videoId) }
                    order(column = "is_pinned", order = Order.DESCENDING)
                    if (sortBy == "top") order(column = "like_count", order = Order.DESCENDING)
                    order(column = "created_at", order = Order.DESCENDING)
                    limit(maxResults.coerceIn(1, 200).toLong())
                }
                .decodeList<VideoComment>()
            val pending = cached.filter { it.pendingSync }
            val merged = (pending + remote.filterNot { remoteComment ->
                pending.any { it.id == remoteComment.id }
            }).take(maxResults.coerceIn(1, 200))
            OfflineCache.saveComments(videoId, merged)
            merged
        } catch (_: Exception) {
            cached.take(maxResults.coerceIn(1, 200))
        }
    }

    suspend fun getLikedCommentIds(commentIds: List<String>, userId: String): Set<String> {
        if (commentIds.isEmpty()) return emptySet()
        val remote = runCatching {
            SupabaseClientProvider.client
                .from("comment_likes")
                .select {
                    filter {
                        eq("user_id", userId)
                        isIn("comment_id", commentIds)
                    }
                    limit(commentIds.size.toLong())
                }
                .decodeList<CommentLike>()
                .map { it.commentId }
                .toSet()
        }.getOrElse {
            return commentIds.filter {
                OfflineCache.readInteraction("comment_like", userId, it) == true
            }.toSet()
        }
        commentIds.forEach { OfflineCache.saveInteraction("comment_like", userId, it, it in remote) }
        return remote
    }

    suspend fun toggleCommentLike(commentId: String, userId: String): Boolean {
        val current = runCatching {
            SupabaseClientProvider.client
                .from("comment_likes")
                .select {
                    filter {
                        eq("comment_id", commentId)
                        eq("user_id", userId)
                    }
                    limit(1)
                }
                .decodeList<JsonObject>()
                .isNotEmpty()
        }.getOrElse {
            OfflineCache.readInteraction("comment_like", userId, commentId) ?: false
        }
        val desired = !current
        OfflineCache.saveInteraction("comment_like", userId, commentId, desired)
        try {
            if (desired) {
                SupabaseClientProvider.client.from("comment_likes").insert(
                    buildJsonObject {
                        put("comment_id", commentId)
                        put("user_id", userId)
                    }
                )
            } else {
                SupabaseClientProvider.client.from("comment_likes").delete {
                    filter {
                        eq("comment_id", commentId)
                        eq("user_id", userId)
                    }
                }
            }
        } catch (_: Exception) {
            OfflineActionQueue.enqueue(
                PendingOfflineAction(
                    type = "comment_like", userId = userId,
                    targetId = commentId, desired = desired
                )
            )
        }
        return desired
    }

    suspend fun addComment(videoId: String, userId: String, content: String, parentId: String? = null) {
        val clean = content.trim()
        require(clean.isNotBlank()) { "Write a comment first." }
        require(clean.length <= 2000) { "Comments must be 2,000 characters or fewer." }
        val id = java.util.UUID.randomUUID().toString()
        val createdAt = java.time.Instant.now().toString()
        val local = VideoComment(
            id = id, videoId = videoId, userId = userId, parentId = parentId,
            body = clean, createdAt = createdAt, pendingSync = true
        )
        OfflineCache.saveComments(videoId, listOf(local) + OfflineCache.readComments(videoId).filterNot { it.id == id })
        try {
            SupabaseClientProvider.client.from("comments").insert(
                buildJsonObject {
                    put("id", id)
                    put("video_id", videoId)
                    put("user_id", userId)
                    if (parentId != null) put("parent_id", parentId)
                    put("body", clean)
                    put("created_at", createdAt)
                }
            )
            OfflineCache.saveComments(
                videoId,
                OfflineCache.readComments(videoId).map { if (it.id == id) it.copy(pendingSync = false) else it }
            )
        } catch (_: Exception) {
            OfflineActionQueue.enqueue(
                PendingOfflineAction(
                    id = id, type = "comment", userId = userId, targetId = videoId,
                    body = clean, parentId = parentId, createdAt = createdAt
                )
            )
        }
    }

    suspend fun editComment(commentId: String, userId: String, content: String) {
        val clean = content.trim()
        require(clean.isNotBlank()) { "A comment cannot be empty." }
        require(clean.length <= 2000) { "Comments must be 2,000 characters or fewer." }
        SupabaseClientProvider.client
            .from("comments")
            .update({ set("body", clean) }) {
                filter {
                    eq("id", commentId)
                    eq("user_id", userId)
                    eq("is_deleted", false)
                }
            }

        val saved = SupabaseClientProvider.client
            .from("comments")
            .select {
                filter { eq("id", commentId) }
                limit(1)
            }
            .decodeList<VideoComment>()
            .firstOrNull()
        check(saved?.body == clean) { "Your comment could not be updated. It may have been removed." }
    }

    suspend fun deleteComment(commentId: String, videoId: String) {
        SupabaseClientProvider.client
            .from("comments")
            .update({ set("is_deleted", true) }) {
                filter {
                    eq("id", commentId)
                    eq("video_id", videoId)
                    eq("is_deleted", false)
                }
            }

        val removed = SupabaseClientProvider.client
            .from("comments")
            .select {
                filter {
                    eq("id", commentId)
                    eq("video_id", videoId)
                }
                limit(1)
            }
            .decodeList<VideoComment>()
            .firstOrNull()
        check(removed?.isDeleted == true) { "You do not have permission to remove this comment." }
    }

    suspend fun setCommentPinned(commentId: String, pinned: Boolean) {
        SupabaseClientProvider.client.postgrest.rpc(
            "set_comment_pinned",
            buildJsonObject {
                put("p_comment_id", commentId)
                put("p_is_pinned", pinned)
            }
        )
    }

    suspend fun reportComment(commentId: String, userId: String, reason: String, details: String? = null) {
        SupabaseClientProvider.client
            .from("comment_reports")
            .insert(
                buildJsonObject {
                    put("comment_id", commentId)
                    put("reporter_id", userId)
                    put("reason", reason)
                    if (!details.isNullOrBlank()) put("details", details.trim().take(1000))
                }
            )
    }
}
