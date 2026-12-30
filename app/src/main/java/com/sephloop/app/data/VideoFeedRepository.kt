package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order

class VideoFeedRepository {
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

