package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.decodeFromJsonElement

enum class FeedMode(val key: String, val label: String) {
    FOR_YOU("for_you", "For You"),
    FOLLOWING("following", "Following"),
    FRIENDS("friends", "Friends"),
    TRENDING("trending", "Trending"),
    PROFILE("profile", "Posts"),
    SAVED("saved", "Saved")
}

class VideoFeedRepository {
    private val decoder = Json { ignoreUnknownKeys = true }

    suspend fun getFeed(
        mode: FeedMode,
        cursor: String? = null,
        profileId: String? = null,
        pageSize: Int = 10
    ): VideoFeedPage {
        val payload = buildJsonObject {
            put("mode", mode.key)
            put("limit", pageSize.coerceIn(1, 20))
            if (cursor != null) put("cursor", cursor)
            if (profileId != null) put("profile_id", profileId)
            // Signed-in For You uses server ranking; guests use the public chronological feed.
            if (mode == FeedMode.FOR_YOU) put("personalized", true)
        }
        try {
            val response = EdgeFunctionGateway().invoke("video-feed", payload)
            val videosJson = response["videos"] as? JsonArray ?: JsonArray(emptyList())
            val videos = decoder.decodeFromJsonElement<List<Video>>(videosJson)
            if (cursor == null && videos.isNotEmpty()) OfflineCache.saveFeed(mode, videos)
            return VideoFeedPage(
                mode = response["mode"]?.jsonPrimitive?.contentOrNull ?: mode.key,
                videos = videos,
                nextCursor = response["next_cursor"]?.jsonPrimitive?.contentOrNull,
                hasMore = response["has_more"]?.jsonPrimitive?.booleanOrNull ?: false
            )
        } catch (error: Exception) {
            if (cursor != null) throw error
            val cached = OfflineCache.readFeed(mode)
            if (cached.isNotEmpty()) {
                return VideoFeedPage(mode = mode.key, videos = cached, nextCursor = null, hasMore = false)
            }
            throw error
        }
    }


    suspend fun getVideoById(videoId: String): Video? {
        return SupabaseClientProvider.client
            .from("videos")
            .select {
                filter { eq("id", videoId) }
                limit(count = 1)
            }
            .decodeList<Video>()
            .firstOrNull()
    }

    suspend fun getPublicFeed(pageSize: Int = 30, offset: Int = 0): List<Video> {
        return SupabaseClientProvider.client
            .from("videos")
            .select {
                filter {
                    eq("status", "published")
                    eq("visibility", "public")
                }
                order(column = "created_at", order = Order.DESCENDING)
                val safePageSize = pageSize.coerceIn(1, 50)
                val start = offset.coerceAtLeast(0)
                range(start.toLong()..(start + safePageSize - 1).toLong())
            }
            .decodeList<Video>()
    }

    suspend fun getPublicFeedByCreator(userId: String, maxResults: Int = 30): List<Video> {
        return SupabaseClientProvider.client
            .from("videos")
            .select {
                filter {
                    eq("user_id", userId)
                    eq("status", "published")
                    eq("visibility", "public")
                }
                order(column = "created_at", order = Order.DESCENDING)
                limit(count = maxResults.coerceIn(1, 50).toLong())
            }
            .decodeList<Video>()
    }
}
