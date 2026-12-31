package com.sephloop.app.profile
import io.github.jan.supabase.storage.storage

import com.sephloop.app.data.Profile
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.from
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds

data class CreatorPlaylist(val id: String, val title: String, val description: String?, val isPublic: Boolean, val videoCount: Int)
data class CreatorStory(val id: String, val mediaUrl: String, val caption: String?, val createdAt: String, val mediaType: String = "image")
data class CreatorDailyAnalytics(val day: String, val videoViews: Long, val videoLikes: Long, val profileViews: Long, val newFollowers: Long)
data class CreatorHighlight(val id: String, val title: String, val coverUrl: String?, val stories: List<CreatorStory>)
data class CreatorAnalytics(
    val videoViews: Long = 0,
    val likes: Long = 0,
    val profileViews: Long = 0,
    val followers: Long = 0,
    val following: Long = 0
)
data class CreatorPerson(val profile: Profile, val followedByMe: Boolean = false)

class CreatorProfileRepository {
    private val client get() = SupabaseClientProvider.client

    suspend fun loadVideos(userId: String): List<Video> {
        val feed = com.sephloop.app.data.VideoFeedRepository()
        var page = feed.getFeed(com.sephloop.app.data.FeedMode.PROFILE, profileId = userId, pageSize = 30)
        val all = page.videos.toMutableList()
        var cursor = page.nextCursor
        var pageCount = 1
        while (page.hasMore && cursor != null && pageCount < 20) {
            page = feed.getFeed(com.sephloop.app.data.FeedMode.PROFILE, cursor = cursor,
                profileId = userId, pageSize = 30)
            all += page.videos
            cursor = page.nextCursor
            pageCount += 1
        }
        return all.distinctBy { it.id }
    }

    suspend fun loadSavedVideos(): List<Video> {
        val feed = com.sephloop.app.data.VideoFeedRepository()
        var page = feed.getFeed(com.sephloop.app.data.FeedMode.SAVED, pageSize = 30)
        val all = page.videos.toMutableList()
        var cursor = page.nextCursor
        var pageCount = 1
        while (page.hasMore && cursor != null && pageCount < 20) {
            page = feed.getFeed(com.sephloop.app.data.FeedMode.SAVED, cursor = cursor, pageSize = 30)
            all += page.videos
            cursor = page.nextCursor
            pageCount += 1
        }
        return all.distinctBy { it.id }
    }

    suspend fun loadLiked(userId: String): List<Video> {
        val ids = client.from("video_likes").select {
            filter { eq("user_id", userId) }
            limit(60)
        }.decodeList<JsonObject>().mapNotNull { it["video_id"]?.toString()?.trim('"') }
        return loadVideosByIds(ids)
    }

    suspend fun loadReposted(userId: String): List<Video> {
        val ids = client.from("video_reposts").select {
            filter { eq("user_id", userId) }
            limit(60)
        }.decodeList<JsonObject>().mapNotNull { it["video_id"]?.toString()?.trim('"') }
        return loadVideosByIds(ids)
    }

    private suspend fun loadVideosByIds(ids: List<String>): List<Video> {
        if (ids.isEmpty()) return emptyList()
        return client.from("videos").select {
            filter { isIn("id", ids); eq("status", "published") }
            limit(60)
        }.decodeList<Video>()
    }

    suspend fun loadPlaylists(userId: String, includePrivate: Boolean = true): List<CreatorPlaylist> {
        val rows = client.from("creator_playlists").select {
            filter {
                eq("user_id", userId)
                if (!includePrivate) eq("is_public", true)
            }
        }.decodeList<JsonObject>()
        return rows.map { row ->
            val id = row.string("id")
            val count = runCatching {
                client.from("creator_playlist_videos").select {
                    filter { eq("playlist_id", id) }
                }.decodeList<JsonObject>().size
            }.getOrDefault(0)
            CreatorPlaylist(id, row.string("title"), row.nullString("description"),
                row["is_public"]?.toString() != "false", count)
        }
    }

    suspend fun createPlaylist(userId: String, title: String, description: String?) {
        client.from("creator_playlists").insert(buildJsonObject {
            put("user_id", userId); put("title", title.trim())
            if (!description.isNullOrBlank()) put("description", description.trim())
        })
    }

    suspend fun loadPlaylistVideos(playlistId: String): List<Video> {
        val ids = client.from("creator_playlist_videos").select {
            filter { eq("playlist_id", playlistId) }
        }.decodeList<JsonObject>().mapNotNull { it["video_id"]?.toString()?.removeSurrounding("\"") }
        return loadVideosByIds(ids)
    }

    suspend fun addVideoToPlaylist(playlistId: String, videoId: String) {
        client.from("creator_playlist_videos").insert(buildJsonObject {
            put("playlist_id", playlistId); put("video_id", videoId)
        })
    }

    suspend fun loadHighlights(userId: String): List<CreatorHighlight> {
        val rows = client.from("creator_story_highlights").select {
            filter { eq("user_id", userId) }
        }.decodeList<JsonObject>()
        return rows.map { row ->
            val id = row.string("id")
            val links = client.from("creator_story_highlight_items").select {
                filter { eq("highlight_id", id) }
            }.decodeList<JsonObject>()
            val stories = links.mapNotNull { link ->
                val storyId = link.string("story_id")
                client.from("creator_stories").select {
                    filter { eq("id", storyId) }
                    limit(1)
                }.decodeList<JsonObject>().firstOrNull()?.let { story ->
                    val key = story.nullString("storage_key")
                    val media = if (key != null) client.storage.from("story-media")
                        .createSignedUrl(path = key, expiresIn = 86400.seconds)
                    else story.string("media_url")
                    CreatorStory(story.string("id"), media,
                        story.nullString("caption"), story.string("created_at"), story.nullString("media_type") ?: "image")
                }
            }
            CreatorHighlight(id, row.string("title"), row.nullString("cover_url"), stories)
        }
    }

    suspend fun createHighlight(userId: String, title: String, storyIds: List<String>) {
        val created = client.from("creator_story_highlights").insert(buildJsonObject {
            put("user_id", userId); put("title", title.trim())
        }) { select() }.decodeList<JsonObject>().first()
        val id = created.string("id")
        storyIds.forEachIndexed { index, storyId ->
            client.from("creator_story_highlight_items").insert(buildJsonObject {
                put("highlight_id", id); put("story_id", storyId); put("position", index)
            })
        }
    }

    suspend fun loadActiveStories(userId: String): List<CreatorStory> =
        client.from("creator_stories").select {
            filter { eq("user_id", userId); gt("expires_at", java.time.Instant.now().toString()) }
        }.decodeList<JsonObject>().map {
            val key = it.nullString("storage_key")
            val media = if (key != null) client.storage.from("story-media")
                .createSignedUrl(path = key, expiresIn = 86400.seconds)
            else it.string("media_url")
            CreatorStory(it.string("id"), media, it.nullString("caption"), it.string("created_at"), it.nullString("media_type") ?: "image")
        }

    suspend fun addStory(userId: String, storageKey: String, caption: String?, mediaType: String = "image") {
        client.from("creator_stories").insert(buildJsonObject {
            put("user_id", userId); put("media_url", "private://story-media/$storageKey")
            put("storage_key", storageKey); put("media_type", mediaType)
            if (!caption.isNullOrBlank()) put("caption", caption)
        })
    }

    suspend fun loadAnalytics(userId: String): CreatorAnalytics {
        val videos = loadVideos(userId)
        val views = videos.sumOf { it.viewCount }
        val likes = videos.sumOf { it.likeCount }
        val profileViews = client.from("profile_views").select {
            filter { eq("profile_id", userId) }
        }.decodeList<JsonObject>().size.toLong()
        val followers = client.from("follows").select {
            filter { eq("following_id", userId) }
        }.decodeList<JsonObject>().size.toLong()
        val following = client.from("follows").select {
            filter { eq("follower_id", userId) }
        }.decodeList<JsonObject>().size.toLong()
        return CreatorAnalytics(views, likes, profileViews, followers, following)
    }

    suspend fun loadPeople(userId: String, followers: Boolean): List<CreatorPerson> {
        val rows = client.from("follows").select {
            filter { eq(if (followers) "following_id" else "follower_id", userId) }
        }.decodeList<JsonObject>()
        val ids = rows.map { it.string(if (followers) "follower_id" else "following_id") }
        return ids.mapNotNull { id ->
            runCatching { com.sephloop.app.data.ProfileRepository().getProfile(id) }.getOrNull()
                ?.let { CreatorPerson(it) }
        }
    }

    suspend fun isReposted(userId: String, videoId: String): Boolean = client.from("video_reposts").select {
        filter { eq("user_id", userId); eq("video_id", videoId) }
        limit(1)
    }.decodeList<JsonObject>().isNotEmpty()

    suspend fun toggleRepost(userId: String, videoId: String, reposted: Boolean) {
        if (reposted) client.from("video_reposts").delete {
            filter { eq("user_id", userId); eq("video_id", videoId) }
        } else client.from("video_reposts").insert(buildJsonObject {
            put("user_id", userId); put("video_id", videoId)
        })
    }

    suspend fun updatePlaylist(playlistId: String, title: String, description: String?, isPublic: Boolean) {
        require(title.trim().length in 1..60) { "Playlist name must be 1–60 characters." }
        client.from("creator_playlists").update({
            set("title", title.trim()); set("description", description?.trim()?.ifBlank { null })
            set("is_public", isPublic); set("updated_at", java.time.Instant.now().toString())
        }) { filter { eq("id", playlistId) } }
    }

    suspend fun deletePlaylist(playlistId: String) {
        client.from("creator_playlists").delete { filter { eq("id", playlistId) } }
    }

    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String) {
        client.from("creator_playlist_videos").delete {
            filter { eq("playlist_id", playlistId); eq("video_id", videoId) }
        }
    }

    suspend fun reorderPlaylist(playlistId: String, videoIds: List<String>) {
        videoIds.distinct().forEachIndexed { index, videoId ->
            client.from("creator_playlist_videos").update({ set("position", index) }) {
                filter { eq("playlist_id", playlistId); eq("video_id", videoId) }
            }
        }
    }

    suspend fun renameHighlight(highlightId: String, title: String) {
        require(title.trim().length in 1..40) { "Highlight name must be 1–40 characters." }
        client.from("creator_story_highlights").update({ set("title", title.trim()) }) {
            filter { eq("id", highlightId) }
        }
    }

    suspend fun deleteHighlight(highlightId: String) {
        client.from("creator_story_highlights").delete { filter { eq("id", highlightId) } }
    }

    suspend fun removeStoryFromHighlight(highlightId: String, storyId: String) {
        client.from("creator_story_highlight_items").delete {
            filter { eq("highlight_id", highlightId); eq("story_id", storyId) }
        }
    }

    suspend fun deleteStory(storyId: String) {
        client.from("creator_stories").delete { filter { eq("id", storyId) } }
    }

    suspend fun loadDailyAnalytics(userId: String, startDate: String, endDate: String): List<CreatorDailyAnalytics> {
        return client.from("creator_analytics_daily").select {
            filter { eq("user_id", userId); gte("day", startDate); lte("day", endDate) }
        }.decodeList<JsonObject>().map { row ->
            CreatorDailyAnalytics(
                row.string("day"),
                row["video_views"]?.toString()?.toLongOrNull() ?: 0L,
                row["video_likes"]?.toString()?.toLongOrNull() ?: 0L,
                row["profile_views"]?.toString()?.toLongOrNull() ?: 0L,
                row["new_followers"]?.toString()?.toLongOrNull() ?: 0L
            )
        }.sortedBy { it.day }
    }

}

private fun JsonObject.string(key: String): String =
    this[key]?.toString()?.trim('"').orEmpty()
private fun JsonObject.nullString(key: String): String? =
    this[key]?.toString()?.trim('"')?.takeUnless { it == "null" || it.isBlank() }
