package com.sephloop.app.data

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add

data class LiveActivityNotification(
    val id: String,
    val actorId: String,
    val streamId: String,
    val kind: String,
    val readAt: String?,
    val createdAt: String
)

class LiveNotificationRepository(
    private val gateway: EdgeFunctionGateway = EdgeFunctionGateway()
) {
    suspend fun getNotifications(): List<LiveActivityNotification> {
        val response = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_notifications")
        })
        return response["notifications"]?.jsonArray?.mapNotNull { element ->
            val value = element.jsonObject
            val id = value["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val actorId = value["actor_id"]?.jsonPrimitive?.contentOrNull ?: ""
            val streamId = value["stream_id"]?.jsonPrimitive?.contentOrNull ?: ""
            val kind = value["kind"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val createdAt = value["created_at"]?.jsonPrimitive?.contentOrNull ?: ""
            LiveActivityNotification(
                id = id,
                actorId = actorId,
                streamId = streamId,
                kind = kind,
                readAt = value["read_at"]?.jsonPrimitive?.contentOrNull,
                createdAt = createdAt
            )
        }.orEmpty()
    }

    suspend fun markRead(notificationId: String) {
        gateway.invoke("live-social", buildJsonObject {
            put("action", "mark_notifications_read")
            put("notification_ids", buildJsonArray { add(notificationId) })
        })
    }

    suspend fun markAllRead() {
        gateway.invoke("live-social", buildJsonObject {
            put("action", "mark_notifications_read")
        })
    }
}
