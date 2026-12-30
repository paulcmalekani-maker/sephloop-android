package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order

class VideoFeedRepository {
    suspend fun getPublicFeed(limit: Int = 30): List<Video> {
        return SupabaseClientProvider.client
            .from("videos")
            .select {
                filter {
                    eq("status", "published")
                    eq("visibility", "public")
                }
                order(column = "created_at", order = Order.DESCENDING)
                limit(count = limit.coerceIn(1, 50).toLong())
            }
            .decodeList<Video>()
    }

    suspend fun getPublicFeedByCreator(userId: String, limit: Int = 30): List<Video> {
        return SupabaseClientProvider.client
            .from("videos")
            .select {
                filter {
                    eq("user_id", userId)
                    eq("status", "published")
                    eq("visibility", "public")
                }
                order(column = "created_at", order = Order.DESCENDING)
                limit(count = limit.coerceIn(1, 50).toLong())
            }
            .decodeList<Video>()
    }
}

