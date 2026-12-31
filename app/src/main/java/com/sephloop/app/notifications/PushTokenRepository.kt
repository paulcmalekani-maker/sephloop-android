package com.sephloop.app.notifications

import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.sephloop.app.data.EdgeFunctionGateway
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object PushTokenRepository {
    suspend fun syncIfConfigured() {
        if (FirebaseApp.getApps(com.sephloop.app.SephLoopApplication.context).isEmpty()) return
        val token = suspendCancellableCoroutine<String> { continuation ->
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                .addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
        }
        EdgeFunctionGateway().invoke("direct-messages", buildJsonObject {
            put("action", "register_device_token")
            put("token", token)
            put("platform", "android")
        })
    }

    suspend fun unregisterIfConfigured() {
        if (FirebaseApp.getApps(com.sephloop.app.SephLoopApplication.context).isEmpty()) return
        val token = suspendCancellableCoroutine<String> { continuation ->
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                .addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
        }
        EdgeFunctionGateway().invoke("direct-messages", buildJsonObject {
            put("action", "unregister_device_token")
            put("token", token)
        })
    }
}
