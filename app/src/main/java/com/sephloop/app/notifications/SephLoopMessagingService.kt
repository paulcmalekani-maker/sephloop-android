package com.sephloop.app.notifications
import io.github.jan.supabase.auth.auth

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.sephloop.app.MainActivity
import com.sephloop.app.data.EdgeFunctionGateway
import com.sephloop.app.data.SupabaseClientProvider
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SephLoopMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences("sephloop_push", Context.MODE_PRIVATE).edit().putString("fcm_token", token).apply()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { registerToken(token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        showNotification(
            message.data["title"] ?: message.notification?.title ?: "SephLoop",
            message.data["body"] ?: message.notification?.body ?: "You have a new notification.",
            message.data["stream_id"]
        )
    }

    private suspend fun registerToken(token: String) {
        runCatching {
            val session = SupabaseClientProvider.client.auth.currentSessionOrNull() ?: return
            EdgeFunctionGateway().invoke("direct-messages", buildJsonObject {
                put("action", "register_device_token")
                put("token", token)
                put("platform", "android")
            })
        }
    }

    private fun showNotification(title: String, body: String, streamId: String?) {
        val channelId = "sephloop_messages"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                channelId, "Messages and activity", NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Direct messages and social activity" })
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (!streamId.isNullOrBlank()) data = Uri.parse("sephloop://live/$streamId")
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            streamId?.hashCode() ?: title.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true).setContentIntent(pendingIntent).build()
        manager.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
    }
}
