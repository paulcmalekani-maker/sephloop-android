package com.sephloop.app.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class SystemNotification(
    val id: String,
    val title: String,
    val body: String,
    val category: String,
    val actionUri: String?,
    val createdAt: String,
    val isRead: Boolean
)

class SystemNotificationRepository(
    private val gateway: EdgeFunctionGateway = EdgeFunctionGateway()
) {
    suspend fun getNotifications(): List<SystemNotification> {
        val response = gateway.invoke("system-notifications", buildJsonObject {
            put("action", "list")
        })
        return response["notifications"]?.jsonArray?.mapNotNull { element ->
            val row = element.jsonObject
            val id = row["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            SystemNotification(
                id = id,
                title = row["title"]?.jsonPrimitive?.contentOrNull ?: "SephLoop notice",
                body = row["body"]?.jsonPrimitive?.contentOrNull ?: "",
                category = row["category"]?.jsonPrimitive?.contentOrNull ?: "system",
                actionUri = row["action_uri"]?.jsonPrimitive?.contentOrNull,
                createdAt = row["created_at"]?.jsonPrimitive?.contentOrNull ?: "",
                isRead = row["is_read"]?.jsonPrimitive?.contentOrNull == "true"
            )
        }.orEmpty()
    }

    suspend fun markRead(notificationId: String) {
        gateway.invoke("system-notifications", buildJsonObject {
            put("action", "mark_read")
            put("notification_id", notificationId)
        })
    }

    suspend fun publish(title: String, body: String, category: String = "system") {
        gateway.invoke("system-notifications", buildJsonObject {
            put("action", "publish")
            put("title", title)
            put("body", body)
            put("category", category)
        })
    }
}
