package com.sephloop.app.live

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.room.Room
import io.livekit.android.room.track.LocalVideoTrack

/**
 * Owns a single LiveKit room connection. The API secret and room grants never
 * enter this class; it receives a short-lived participant token from Supabase.
 */
class LiveRoomManager {
    private var room: Room? = null

    suspend fun connect(context: Context, credentials: LiveSessionCredentials): Room {
        disconnect()
        val activeRoom = LiveKit.create(context.applicationContext)
        activeRoom.adaptiveStream = true
        activeRoom.dynacast = true
        try {
            activeRoom.connect(credentials.serverUrl, credentials.participantToken)
            if (credentials.canPublish) {
                check(activeRoom.localParticipant.setMicrophoneEnabled(true)) {
                    "Unable to enable the Live microphone."
                }
                check(activeRoom.localParticipant.setCameraEnabled(true)) {
                    "Unable to enable the Live camera."
                }
            }
            room = activeRoom
            return activeRoom
        } catch (error: Exception) {
            runCatching {
                activeRoom.disconnect()
                activeRoom.release()
            }
            throw error
        }
    }

    suspend fun setMicrophone(enabled: Boolean): Boolean =
        room?.localParticipant?.setMicrophoneEnabled(enabled) ?: false

    suspend fun setCamera(enabled: Boolean): Boolean =
        room?.localParticipant?.setCameraEnabled(enabled) ?: false

    fun switchCamera() {
        val localTrack = room?.localParticipant?.videoTrackPublications
            ?.firstNotNullOfOrNull { it.second as? LocalVideoTrack }
        localTrack?.switchCamera()
    }

    suspend fun disconnect() {
        val active = room
        room = null
        active?.disconnect()
        active?.release()
    }

    fun currentRoom(): Room? = room
}
