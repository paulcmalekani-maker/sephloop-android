package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SocialNotification(
    val id: String,
    @SerialName("recipient_id") val recipientId: String,
    @SerialName("actor_id") val actorId: String? = null,
    @SerialName("actor_username") val actorUsername: String? = null,
    @SerialName("actor_display_name") val actorDisplayName: String? = null,
    val kind: String,
    @SerialName("video_id") val videoId: String? = null,
    @SerialName("comment_id") val commentId: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("read_at") val readAt: String? = null
)

class NotificationRepository {
    suspend fun getNotifications(limit: Int = 50): List<SocialNotification> {
        return SupabaseClientProvider.client
            .from("notifications")
            .select {
                order(column = "created_at", order = Order.DESCENDING)
                limit(limit.coerceIn(1, 100).toLong())
            }
            .decodeList<SocialNotification>()
    }

    suspend fun markRead(notificationId: String) {
        SupabaseClientProvider.client
            .from("notifications")
            .update({
                set("read_at", java.time.Instant.now().toString())
            }) {
                filter {
                    eq("id", notificationId)
                }
            }
    }

    suspend fun markAllRead() {
        SupabaseClientProvider.client
            .from("notifications")
            .update({
                set("read_at", java.time.Instant.now().toString())
            }) {
                filter {
                    exact("read_at", null)
                }
            }
    }
}
