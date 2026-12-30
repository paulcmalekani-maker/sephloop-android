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
                order("created_at", Order.DESCENDING)
                limit(limit.coerceIn(1, 50))
            }
            .decodeList<Video>()
    }
}
