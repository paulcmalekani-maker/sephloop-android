package com.sephloop.app.data
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.postgrest.from
import io.ktor.http.contentType

import kotlinx.serialization.json.*
import com.sephloop.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class DmConversation(
    val id: String,
    val status: String,
    val requestedBy: String,
    val otherProfile: Profile,
    val latestBody: String?,
    val latestSenderId: String?,
    val latestAt: String?,
    val unreadCount: Int,
    val pinned: Boolean,
    val muted: Boolean,
    val isGroup: Boolean = false
)

data class DmMessage(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val body: String,
    val createdAt: String,
    val readAt: String?,
    val messageType: String = "text",
    val mediaUrl: String? = null,
    val mediaMime: String? = null,
    val mediaName: String? = null
)

data class InboxStory(
    val id: String,
    val userId: String,
    val mediaUrl: String,
    val caption: String?,
    val mediaType: String,
    val creator: Profile,
    val isSeen: Boolean = false
)

data class DmGroupMember(val userId: String, val role: String, val profile: Profile)
data class DmGif(val id: String, val title: String, val previewUrl: String, val originalUrl: String)

data class DmReport(val id: String, val conversationId: String, val reporterId: String, val reportedUserId: String, val reason: String, val status: String, val createdAt: String)

class DirectMessageRepository {
    private val gateway = EdgeFunctionGateway()
    private fun payload(action: String, extra: JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject { put("action", action); extra() }
    private fun JsonObject.string(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.bool(key: String) = this[key]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.int(key: String) = this[key]?.jsonPrimitive?.intOrNull ?: 0
    private fun profile(json: JsonObject?): Profile? {
        if (json == null) return null
        val id = json.string("id") ?: return null
        val username = json.string("username") ?: return null
        return Profile(id, username, json.string("display_name"), avatarUrl = json.string("avatar_url"))
    }

    suspend fun conversations(): List<DmConversation> {
        val result = gateway.invoke("direct-messages", payload("list_conversations"))
        return result["conversations"]?.jsonArray?.mapNotNull { value ->
            val item = value.jsonObject
            val other = profile(item["other_profile"]?.jsonObject) ?: return@mapNotNull null
            val latest = item["latest_message"]?.takeIf { it !is JsonNull }?.jsonObject
            val settings = item["settings"]?.takeIf { it !is JsonNull }?.jsonObject
            DmConversation(
                id = item.string("id") ?: return@mapNotNull null,
                status = item.string("status") ?: "accepted",
                requestedBy = item.string("requested_by") ?: "",
                otherProfile = other,
                latestBody = latest?.string("body") ?: when (latest?.string("message_type")) { "image" -> "Photo"; "video" -> "Video"; "audio" -> "Voice message"; "gif" -> "GIF"; "sticker" -> "Sticker"; else -> null },
                latestSenderId = latest?.string("sender_id"),
                latestAt = latest?.string("created_at"),
                unreadCount = item.int("unread_count"),
                pinned = settings?.bool("is_pinned") ?: false,
                muted = settings?.bool("is_muted") ?: false,
                isGroup = item.string("conversation_type") == "group"
            )
        } ?: emptyList()
    }

    suspend fun messages(conversationId: String): List<DmMessage> {
        val result = gateway.invoke("direct-messages", payload("messages") { put("conversation_id", conversationId) })
        return result["messages"]?.jsonArray?.mapNotNull { value ->
            val item = value.jsonObject
            DmMessage(
                item.string("id") ?: return@mapNotNull null,
                item.string("conversation_id") ?: conversationId,
                item.string("sender_id") ?: "",
                item.string("body") ?: "",
                item.string("created_at") ?: "",
                item.string("read_at"),
                item.string("message_type") ?: "text",
                item.string("media_url"),
                item.string("media_mime"),
                item.string("media_name")
            )
        } ?: emptyList()
    }

    suspend fun stories(): List<InboxStory> {
        val result = gateway.invoke("direct-messages", payload("stories"))
        return result["stories"]?.jsonArray?.mapNotNull { value ->
            val item = value.jsonObject
            val creator = profile(item["creator"]?.jsonObject) ?: return@mapNotNull null
            InboxStory(
                item.string("id") ?: return@mapNotNull null,
                item.string("user_id") ?: creator.id,
                item.string("media_url") ?: return@mapNotNull null,
                item.string("caption"),
                item.string("media_type") ?: "image",
                creator,
                item["is_seen"]?.jsonPrimitive?.booleanOrNull ?: false
            )
        } ?: emptyList()
    }

    suspend fun markStoryViewed(storyId: String) {
        val viewerId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            ?: error("Sign in to view stories.")
        runCatching {
            SupabaseClientProvider.client.from("creator_story_views").insert(buildJsonObject {
                put("story_id", storyId)
                put("viewer_id", viewerId)
            })
        }
    }

    suspend fun searchCreators(query: String): List<Profile> {
        val result = gateway.invoke("direct-messages", payload("search_creators") { put("query", query) })
        return result["creators"]?.jsonArray?.mapNotNull { profile(it.jsonObject) } ?: emptyList()
    }

    suspend fun createGroup(name: String, memberIds: List<String>): String {
        val result = gateway.invoke("direct-messages", payload("create_group") {
            put("name", name)
            put("member_ids", JsonArray(memberIds.map { JsonPrimitive(it) }))
        })
        return result["conversation_id"]?.jsonPrimitive?.content ?: error("Could not create group.")
    }

    suspend fun groupDetails(conversationId: String): Triple<String, String?, List<DmGroupMember>> {
        val result = gateway.invoke("direct-messages", payload("group_details") { put("conversation_id", conversationId) })
        val groupName = result["group"]?.jsonObject?.string("group_name") ?: "Group"
        val members = result["members"]?.jsonArray?.mapNotNull { value ->
            val item = value.jsonObject
            val profile = profile(item["profile"]?.jsonObject) ?: return@mapNotNull null
            DmGroupMember(item.string("user_id") ?: profile.id, item.string("role") ?: "member", profile)
        } ?: emptyList()
        return Triple(groupName, result["group"]?.jsonObject?.string("group_avatar_url"), members)
    }

    suspend fun uploadGroupAvatar(conversationId: String, bytes: ByteArray, mimeType: String = "image/jpeg"): String {
        require(bytes.isNotEmpty() && bytes.size <= 5 * 1024 * 1024) { "Group avatar must be under 5 MB." }
        require(mimeType in setOf("image/jpeg", "image/png", "image/webp")) { "Choose a JPEG, PNG or WebP image." }
        val extension = when (mimeType) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
        val path = conversationId + "/" + java.util.UUID.randomUUID() + "." + extension
        SupabaseClientProvider.client.storage.from("dm-group-media").upload(path, bytes) {
            contentType = io.ktor.http.ContentType.parse(mimeType)
        }
        val result = gateway.invoke("direct-messages", payload("set_group_avatar") {
            put("conversation_id", conversationId); put("media_path", path)
        })
        return result["avatar_url"]?.jsonPrimitive?.content ?: error("Group avatar URL was not returned.")
    }

    suspend fun renameGroup(conversationId: String, name: String) {
        gateway.invoke("direct-messages", payload("rename_group") {
            put("conversation_id", conversationId); put("name", name)
        })
    }

    suspend fun addGroupMember(conversationId: String, memberId: String) {
        gateway.invoke("direct-messages", payload("add_group_member") {
            put("conversation_id", conversationId); put("member_id", memberId)
        })
    }

    suspend fun removeGroupMember(conversationId: String, memberId: String) {
        gateway.invoke("direct-messages", payload("remove_group_member") {
            put("conversation_id", conversationId); put("member_id", memberId)
        })
    }

    suspend fun start(recipientId: String): String {
        val result = gateway.invoke("direct-messages", payload("start") { put("recipient_id", recipientId) })
        return result["conversation_id"]?.jsonPrimitive?.content ?: error("Could not start conversation.")
    }

    suspend fun send(conversationId: String, body: String): DmMessage {
        val result = gateway.invoke("direct-messages", payload("send") {
            put("conversation_id", conversationId); put("body", body)
        })
        val item = result["message"]?.jsonObject ?: error("Message was not returned.")
        return DmMessage(
            item.string("id") ?: error("Message ID missing."),
            item.string("conversation_id") ?: conversationId,
            item.string("sender_id") ?: "",
            item.string("body") ?: body,
            item.string("created_at") ?: "",
            item.string("read_at")
        )
    }

    suspend fun searchGifs(query: String, offset: Int = 0): List<DmGif> = withContext(Dispatchers.IO) {
        val key = BuildConfig.GIPHY_API_KEY
        require(key.isNotBlank()) { "GIPHY_API_KEY is not configured in local.properties." }
        val endpoint = if (query.isBlank()) "trending" else "search"
        val encoded = URLEncoder.encode(query.take(50), "UTF-8")
        val url = URL("https://api.giphy.com/v1/gifs/$endpoint?api_key=$key&limit=24&rating=pg-13&offset=${offset.coerceIn(0, 4999)}" + if (query.isBlank()) "" else "&q=$encoded")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 10000; readTimeout = 15000
        }
        try {
            if (connection.responseCode !in 200..299) error("GIPHY search failed (HTTP ${connection.responseCode}).")
            val json = Json.parseToJsonElement(connection.inputStream.bufferedReader().use { it.readText() }).jsonObject
            json["data"]?.jsonArray?.mapNotNull { item ->
                val obj = item.jsonObject
                val images = obj["images"]?.jsonObject ?: return@mapNotNull null
                val preview = images["fixed_width"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: images["downsized"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                val original = images["original"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull ?: preview
                DmGif(obj["id"]?.jsonPrimitive?.contentOrNull ?: preview, obj["title"]?.jsonPrimitive?.contentOrNull ?: "GIF", preview, original)
            } ?: emptyList()
        } finally { connection.disconnect() }
    }

    suspend fun sendGif(conversationId: String, gif: DmGif): DmMessage = withContext(Dispatchers.IO) {
        val connection = (URL(gif.originalUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 20000
        }
        val bytes = try {
            require(connection.responseCode in 200..299) { "Could not download this GIF." }
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 50 * 1024 * 1024) { "GIF is larger than 50 MB." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally { connection.disconnect() }
        sendAttachment(conversationId, bytes, "giphy-${gif.id}.gif", "image/gif", "gif")
    }

    suspend fun sendSticker(conversationId: String, sticker: String): DmMessage {
        val result = gateway.invoke("direct-messages", payload("send_sticker") {
            put("conversation_id", conversationId); put("sticker", sticker)
        })
        val item = result["message"]?.jsonObject ?: error("Sticker was not sent.")
        return DmMessage(item.string("id") ?: error("Message ID missing."),
            item.string("conversation_id") ?: conversationId, item.string("sender_id") ?: "",
            item.string("body") ?: sticker, item.string("created_at") ?: "", item.string("read_at"),
            "sticker")
    }
    suspend fun sendAttachment(conversationId: String, bytes: ByteArray, fileName: String, mimeType: String, messageType: String): DmMessage {
        require(bytes.isNotEmpty() && bytes.size <= 50 * 1024 * 1024) { "Attachment must be under 50 MB." }
        require(messageType in setOf("image", "video", "audio", "gif", "sticker"))
        val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id ?: error("Sign in to send attachments.")
        val safeName = fileName.substringAfterLast('/').take(100).ifBlank { "attachment" }
        val path = conversationId + "/" + userId + "/" + java.util.UUID.randomUUID() + "-" + safeName
        SupabaseClientProvider.client.storage.from("dm-media").upload(path, bytes) {
            contentType = io.ktor.http.ContentType.parse(mimeType)
        }
        val result = gateway.invoke("direct-messages", payload("send_media") {
            put("conversation_id", conversationId); put("media_path", path); put("media_mime", mimeType)
            put("media_name", safeName); put("message_type", messageType)
        })
        val item = result["message"]?.jsonObject ?: error("Attachment message was not returned.")
        return DmMessage(item.string("id") ?: error("Message ID missing."),
            item.string("conversation_id") ?: conversationId, item.string("sender_id") ?: userId,
            item.string("body") ?: "", item.string("created_at") ?: "", item.string("read_at"),
            item.string("message_type") ?: messageType, item.string("media_url"),
            item.string("media_mime") ?: mimeType, item.string("media_name") ?: safeName)
    }

    suspend fun decide(conversationId: String, accepted: Boolean) {
        gateway.invoke("direct-messages", payload("request_decision") {
            put("conversation_id", conversationId); put("decision", if (accepted) "accepted" else "rejected")
        })
    }

    suspend fun setSetting(conversationId: String, key: String, value: Boolean) {
        require(key in setOf("is_pinned", "is_muted", "is_hidden"))
        gateway.invoke("direct-messages", payload("settings") {
            put("conversation_id", conversationId); put(key, value)
        })
    }

    suspend fun canModerate(): Boolean = gateway.invoke("direct-messages", payload("moderation_access"))["allowed"]?.jsonPrimitive?.booleanOrNull == true

    suspend fun moderationReports(): List<DmReport> {
        val result = gateway.invoke("direct-messages", payload("moderation_list"))
        return result["reports"]?.jsonArray?.mapNotNull { value ->
            val item = value.jsonObject
            DmReport(item.string("id") ?: return@mapNotNull null, item.string("conversation_id") ?: "",
                item.string("reporter_id") ?: "", item.string("reported_user_id") ?: "",
                item.string("reason") ?: "", item.string("status") ?: "open", item.string("created_at") ?: "")
        } ?: emptyList()
    }

    suspend fun decideReport(reportId: String, status: String, note: String = "") {
        gateway.invoke("direct-messages", payload("moderation_decide") {
            put("report_id", reportId); put("status", status); put("note", note)
        })
    }
    suspend fun report(conversationId: String, reportedUserId: String, reason: String) {
        gateway.invoke("direct-messages", payload("report") {
            put("conversation_id", conversationId)
            put("reported_user_id", reportedUserId)
            put("reason", reason)
        })
    }

    suspend fun deleteMessage(messageId: String) {
        gateway.invoke("direct-messages", payload("delete_message") { put("message_id", messageId) })
    }
}
