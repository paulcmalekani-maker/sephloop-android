package com.sephloop.app.live

import com.sephloop.app.data.EdgeFunctionGateway
import com.sephloop.app.data.SupabaseClientProvider
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.decodeRecord
import kotlinx.serialization.Serializable
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class LiveSessionCredentials(
    val sessionId: String,
    val roomName: String,
    val title: String,
    val serverUrl: String,
    val participantToken: String,
    val role: String
) {
    val isHost: Boolean get() = role == "host"
    val isModerator: Boolean get() = role == "moderator" || role == "moderator_guest"
    val canModerate: Boolean get() = isHost || isModerator
    val canPublish: Boolean get() = role == "host" || role == "guest" || role == "moderator_guest"
}

data class LiveSessionSummary(
    val id: String,
    val creatorId: String,
    val title: String,
    val category: String?,
    val visibility: String,
    val viewerCount: Int,
    val startedAt: String,
    val creatorName: String,
    val creatorUsername: String,
    val avatarUrl: String?
)

data class LiveComment(
    val id: String,
    val userId: String,
    val body: String,
    val createdAt: String,
    val displayName: String,
    val username: String
)

data class LiveGuestRequest(
    val guestId: String,
    val status: String,
    val displayName: String,
    val username: String,
    val avatarUrl: String?,
    val isModerator: Boolean = false,
    val isMuted: Boolean = false
)

data class LiveGift(
    val id: String,
    val senderId: String,
    val giftCode: String,
    val displayName: String,
    val username: String
)

@Serializable
private data class LiveCommentRealtimeRow(
    val id: String,
    val live_session_id: String,
    val user_id: String,
    val body: String,
    val is_hidden: Boolean,
    val created_at: String,
    val sender_name: String,
    val sender_username: String
) {
    fun toLiveComment() = LiveComment(id, user_id, body, created_at, sender_name, sender_username)
}

@Serializable
private data class LiveGiftRealtimeRow(
    val id: String,
    val live_session_id: String,
    val sender_id: String,
    val gift_code: String,
    val created_at: String,
    val sender_name: String,
    val sender_username: String
) {
    fun toLiveGift() = LiveGift(id, sender_id, gift_code, sender_name, sender_username)
}

data class LiveNotification(
    val id: String,
    val sessionId: String,
    val kind: String,
    val read: Boolean,
    val displayName: String,
    val username: String
)

data class LiveReplay(
    val id: String,
    val sessionId: String,
    val status: String,
    val playbackUrl: String?
)

data class LiveChatSnapshot(val comments: List<LiveComment>)

data class LiveStats(val viewerCount: Int, val reactionCount: Int)

class LiveSessionRepository(
    private val gateway: EdgeFunctionGateway = EdgeFunctionGateway()
) {
    suspend fun startLive(
        title: String,
        visibility: String = "public",
        category: String? = null,
        maxViewers: Int = 100,
        maxGuestSlots: Int = 3
    ): LiveSessionCredentials {
        require(title.isNotBlank() && title.length <= 100) {
            "Enter a Live title between 1 and 100 characters."
        }
        require(visibility in setOf("public", "followers", "private")) {
            "Choose a valid Live audience."
        }
        val payload = buildJsonObject {
            put("action", "start")
            put("title", title.trim())
            put("visibility", visibility)
            if (!category.isNullOrBlank()) put("category", category.trim().take(50))
            put("max_viewers", maxViewers.coerceIn(10, 1000))
            put("max_guest_slots", maxGuestSlots.coerceIn(1, 4))
        }
        return parseCredentials(gateway.invoke("live-token", payload))
    }

    suspend fun joinLive(sessionId: String): LiveSessionCredentials =
        parseCredentials(gateway.invoke("live-token", buildJsonObject {
            put("action", "join")
            put("live_session_id", sessionId)
        }))

    suspend fun endLive(sessionId: String) {
        val response = gateway.invoke("live-token", buildJsonObject {
            put("action", "end")
            put("live_session_id", sessionId)
        })
        check(response.string("status") == "ended") {
            "The server did not confirm that the Live session ended."
        }
    }

    suspend fun discoverLive(): List<LiveSessionSummary> {
        val response = social("discover_live")
        return response.array("live_sessions").mapNotNull { element ->
            val row = element.objectOrNull() ?: return@mapNotNull null
            val creator = row["creator"]?.objectOrNull() ?: JsonObject(emptyMap())
            LiveSessionSummary(
                id = row.string("id"),
                creatorId = row.string("creator_id"),
                title = row.string("title"),
                category = row.nullableString("category"),
                visibility = row.string("visibility"),
                viewerCount = row.int("viewer_count"),
                startedAt = row.string("started_at"),
                creatorName = creator.nullableString("display_name")?.takeIf { it.isNotBlank() }
                    ?: creator.string("username", "SephLoop creator"),
                creatorUsername = creator.string("username"),
                avatarUrl = creator.nullableString("avatar_url")
            )
        }
    }

    suspend fun requestGuest(sessionId: String): String {
        val response = social("request_guest", sessionId)
        val request = response["request"]?.objectOrNull()
        return request?.string("status") ?: response.string("status", "pending")
    }

    suspend fun guestStatus(sessionId: String): String =
        social("guest_status", sessionId).string("status", "none")

    suspend fun listGuestRequests(sessionId: String): List<LiveGuestRequest> {
        val response = social("list_guest_requests", sessionId)
        return response.array("requests").mapNotNull { element ->
            val row = element.objectOrNull() ?: return@mapNotNull null
            val profile = row["profile"]?.objectOrNull() ?: JsonObject(emptyMap())
            LiveGuestRequest(
                guestId = row.string("guest_id"),
                status = row.string("status"),
                displayName = profile.nullableString("display_name")?.takeIf { it.isNotBlank() }
                    ?: row.string("sender_name", profile.string("username", "Viewer")),
                username = profile.nullableString("username")?.takeIf { it.isNotBlank() }
                    ?: row.string("sender_username"),
                avatarUrl = profile.nullableString("avatar_url"),
                isModerator = row["is_moderator"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                isMuted = row["is_muted"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
            )
        }
    }

    suspend fun approveGuest(sessionId: String, guestId: String) {
        social("approve_guest", sessionId) { put("guest_id", guestId) }
    }

    suspend fun rejectGuest(sessionId: String, guestId: String) {
        social("reject_guest", sessionId) { put("guest_id", guestId) }
    }

    suspend fun leaveGuest(sessionId: String) {
        social("leave_guest", sessionId)
    }

    suspend fun kickGuest(sessionId: String, guestId: String) {
        social("kick_guest", sessionId) { put("guest_id", guestId) }
    }

    suspend fun muteGuest(sessionId: String, guestId: String, muted: Boolean) {
        social("mute_guest", sessionId) {
            put("guest_id", guestId)
            put("muted", muted)
        }
    }

    suspend fun setModerator(sessionId: String, userId: String, enabled: Boolean) {
        social("set_moderator", sessionId) {
            put("user_id", userId)
            put("enabled", enabled)
        }
    }

    suspend fun sendComment(sessionId: String, body: String): LiveComment {
        val response = social("send_comment", sessionId) { put("body", body) }
        return parseComment(response["comment"]?.objectOrNull()
            ?: throw IllegalStateException("The Live service did not return the comment."))
    }

    suspend fun loadChat(sessionId: String): LiveChatSnapshot {
        val response = social("list_comments", sessionId)
        return LiveChatSnapshot(
            comments = response.array("comments").mapNotNull { it.objectOrNull()?.let(::parseComment) }
        )
    }

    suspend fun loadStats(sessionId: String): LiveStats {
        val response = social("live_stats", sessionId)
        return LiveStats(
            viewerCount = response.int("viewer_count"),
            reactionCount = response.int("reaction_count")
        )
    }

    fun observeLiveComments(sessionId: String): Flow<LiveComment?> {
        val channel = SupabaseClientProvider.client.channel("live-comments:$sessionId")
        val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = "live_comments"
            filter = "live_session_id=eq.$sessionId"
        }
        return changes.map { action ->
            if (action is PostgresAction.Insert) action.decodeRecord<LiveCommentRealtimeRow>().toLiveComment()
            else null
        }.onStart { channel.subscribe() }
            .onCompletion { channel.unsubscribe() }
    }

    fun observeLiveGifts(sessionId: String): Flow<LiveGift> {
        val channel = SupabaseClientProvider.client.channel("live-gifts:$sessionId")
        val changes = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "live_gifts"
            filter = "live_session_id=eq.$sessionId"
        }
        return changes.map { it.decodeRecord<LiveGiftRealtimeRow>().toLiveGift() }
            .onStart { channel.subscribe() }
            .onCompletion { channel.unsubscribe() }
    }

    fun observeGuestRequests(sessionId: String): Flow<Unit> =
        observeLiveTable("live-guest-requests:$sessionId", "live_guest_requests", sessionId)

    private fun observeLiveTable(channelName: String, tableName: String, sessionId: String): Flow<Unit> {
        val channel = SupabaseClientProvider.client.channel(channelName)
        val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = tableName
            filter = "live_session_id=eq.$sessionId"
        }
        return changes.map { Unit }
            .onStart { channel.subscribe() }
            .onCompletion { channel.unsubscribe() }
    }

    suspend fun react(sessionId: String, emoji: String = "❤️") {
        social("react", sessionId) { put("emoji", emoji) }
    }

    suspend fun sendGift(sessionId: String, giftCode: String) {
        social("send_gift", sessionId) { put("gift_code", giftCode) }
    }

    suspend fun loadGifts(sessionId: String): List<LiveGift> {
        val response = social("list_gifts", sessionId)
        return response.array("gifts").mapNotNull { element ->
            val row = element.objectOrNull() ?: return@mapNotNull null
            val profile = row["profile"]?.objectOrNull() ?: JsonObject(emptyMap())
            LiveGift(
                id = row.string("id"),
                senderId = row.string("sender_id"),
                giftCode = row.string("gift_code"),
                displayName = profile.nullableString("display_name")?.takeIf { it.isNotBlank() }
                    ?: row.string("sender_name", profile.string("username", "Viewer")),
                username = profile.nullableString("username")?.takeIf { it.isNotBlank() }
                    ?: row.string("sender_username")
            )
        }
    }

    suspend fun hideComment(sessionId: String, commentId: String) {
        social("hide_comment", sessionId) { put("comment_id", commentId) }
    }

    suspend fun reportLive(sessionId: String, reason: String) {
        social("report_live", sessionId) { put("reason", reason) }
    }

    suspend fun loadNotifications(): List<LiveNotification> {
        val response = social("list_notifications")
        return response.array("notifications").mapNotNull { element ->
            val row = element.objectOrNull() ?: return@mapNotNull null
            val actor = row["actor"]?.objectOrNull() ?: JsonObject(emptyMap())
            LiveNotification(
                id = row.string("id"),
                sessionId = row.string("live_session_id"),
                kind = row.string("kind"),
                read = row.nullableString("read_at") != null,
                displayName = actor.nullableString("display_name")?.takeIf { it.isNotBlank() }
                    ?: actor.string("username", "A creator"),
                username = actor.string("username")
            )
        }
    }

    suspend fun markNotificationRead(id: String) {
        social("mark_notification_read") { put("notification_id", id) }
    }

    suspend fun startRecording(sessionId: String) {
        social("start_recording", sessionId)
    }

    suspend fun stopRecording(sessionId: String) {
        social("stop_recording", sessionId)
    }

    suspend fun loadReplays(): List<LiveReplay> {
        val response = social("list_replays")
        return response.array("replays").mapNotNull { element ->
            val row = element.objectOrNull() ?: return@mapNotNull null
            LiveReplay(
                id = row.string("id"),
                sessionId = row.string("live_session_id"),
                status = row.string("status"),
                playbackUrl = row.nullableString("playback_url")
            )
        }
    }

    private suspend fun social(
        action: String,
        sessionId: String? = null,
        extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}
    ): JsonObject {
        val payload = buildJsonObject {
            put("action", action)
            if (sessionId != null) put("live_session_id", sessionId)
            extra()
        }
        return gateway.invoke("live-social", payload)
    }

    private fun parseCredentials(response: JsonObject): LiveSessionCredentials {
        fun required(name: String): String =
            response.string(name).takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("The Live service did not return $name.")
        return LiveSessionCredentials(
            sessionId = required("live_session_id"),
            roomName = required("room_name"),
            title = required("title"),
            serverUrl = required("server_url"),
            participantToken = required("participant_token"),
            role = required("role")
        )
    }

    private fun parseComment(row: JsonObject): LiveComment {
        val profile = row["profile"]?.objectOrNull() ?: JsonObject(emptyMap())
        return LiveComment(
            id = row.string("id"),
            userId = row.string("user_id"),
            body = row.string("body"),
            createdAt = row.string("created_at"),
            displayName = profile.nullableString("display_name")?.takeIf { it.isNotBlank() }
                ?: row.string("sender_name", profile.string("username", "Viewer")),
            username = profile.nullableString("username")?.takeIf { it.isNotBlank() }
                ?: row.string("sender_username")
        )
    }

    private fun JsonObject.array(key: String): List<JsonElement> =
        (this[key] as? JsonArray)?.toList() ?: emptyList()
    private fun JsonElement.objectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
    private fun JsonObject.string(key: String, fallback: String = ""): String =
        this[key]?.jsonPrimitive?.contentOrNull ?: fallback
    private fun JsonObject.nullableString(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.int(key: String): Int =
        this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
}
