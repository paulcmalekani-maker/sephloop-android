package com.sephloop.app.data

import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class Hashtag(
    val id: String,
    val tag: String,
    @SerialName("is_official") val isOfficial: Boolean = false,
    val category: String? = null,
    val description: String? = null,
    @SerialName("video_count") val videoCount: Long = 0,
    @SerialName("view_count") val viewCount: Long = 0
)

class HashtagRepository {
    suspend fun search(query: String = "", limit: Int = 40): List<Hashtag> {
        val args = buildJsonObject {
            put("p_query", query.trim().removePrefix("#"))
            put("p_limit", limit.coerceIn(1, 100))
        }
        return SupabaseClientProvider.client.postgrest.rpc("search_hashtags", args).decodeList<Hashtag>()
    }

    suspend fun videos(tag: String, limit: Int = 20, offset: Int = 0): List<Video> {
        val args = buildJsonObject {
            put("p_tag", tag.trim().removePrefix("#"))
            put("p_limit", limit.coerceIn(1, 50))
            put("p_offset", offset.coerceAtLeast(0))
        }
        return SupabaseClientProvider.client.postgrest.rpc("get_hashtag_videos", args).decodeList<Video>()
    }
}
