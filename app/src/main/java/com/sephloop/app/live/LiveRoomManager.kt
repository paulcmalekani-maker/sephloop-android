package com.sephloop.app.live

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.room.Room

/**
 * Owns one LiveKit room connection. Call from a coroutine after CAMERA and
 * RECORD_AUDIO permissions have been granted for a host broadcast.
 *
 * Participant tokens are always obtained from the authenticated Supabase
 * live-token Edge Function; never construct them in the Android application.
 */
class LiveRoomManager {
    private var room: Room? = null

    suspend fun connect(
        context: Context,
        credentials: LiveSessionCredentials
    ): Room {
        disconnect()
        val activeRoom = LiveKit.create(context.applicationContext)
        try {
            activeRoom.connect(credentials.serverUrl, credentials.participantToken)
            if (credentials.isHost) {
                val microphoneEnabled = activeRoom.localParticipant.setMicrophoneEnabled(true)
                check(microphoneEnabled) { "Unable to enable the Live microphone." }
                val cameraEnabled = activeRoom.localParticipant.setCameraEnabled(true)
                check(cameraEnabled) { "Unable to enable the Live camera." }
            }
            room = activeRoom
            return activeRoom
        } catch (error: Exception) {
            runCatching { activeRoom.disconnect() }
            throw error
        }
    }

    suspend fun disconnect() {
        val activeRoom = room
        room = null
        activeRoom?.disconnect()
    }

    fun currentRoom(): Room? = room
}
