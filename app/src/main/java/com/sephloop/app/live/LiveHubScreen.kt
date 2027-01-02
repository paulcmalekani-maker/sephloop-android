package com.sephloop.app.live

import com.sephloop.app.ui.SephLoopColors
import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.sephloop.app.data.EdgeFunctionGateway
import io.livekit.android.LiveKit
import io.livekit.android.ConnectOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private data class LiveStreamItem(
    val id: String,
    val hostId: String,
    val title: String,
    val description: String,
    val viewers: Int,
    val createdAt: String
)

private data class LiveConnection(
    val stream: LiveStreamItem,
    val serverUrl: String,
    val token: String,
    val role: String
)

private fun JsonObject.string(key: String): String = this[key]?.jsonPrimitive?.content.orEmpty()
private fun JsonObject.int(key: String): Int = this[key]?.jsonPrimitive?.content?.toIntOrNull() ?: 0

@Composable
fun LiveHubScreen(onBack: () -> Unit, initialStreamId: String? = null) {
    val context = LocalContext.current
    val gateway = remember { EdgeFunctionGateway() }
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf("public") }
    var streams by remember { mutableStateOf<List<LiveStreamItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingHost by remember { mutableStateOf(false) }
    var connection by remember { mutableStateOf<LiveConnection?>(null) }
    var endedReplayUrl by remember { mutableStateOf<String?>(null) }
    var guestRequestSent by remember(initialStreamId) { mutableStateOf(false) }

    fun parseStream(value: JsonObject) = LiveStreamItem(
        id = value.string("id"),
        hostId = value.string("host_id"),
        title = value.string("title"),
        description = value.string("description"),
        viewers = value.int("participant_count"),
        createdAt = value.string("created_at")
    )

    suspend fun refreshStreams() {
        loading = true
        try {
            val result = gateway.invoke("live-streams", buildJsonObject { put("action", "list_live") })
            streams = result["streams"]?.jsonArray?.mapNotNull { runCatching { parseStream(it.jsonObject) }.getOrNull() }.orEmpty()
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Unable to load LIVE streams."
        } finally {
            loading = false
        }
    }

    suspend fun startHost() {
        if (title.isBlank()) {
            error = "Give your LIVE stream a title first."
            return
        }
        busy = true
        try {
            val result = gateway.invoke("live-streams", buildJsonObject {
                put("action", "create_live")
                put("title", title.trim())
                put("description", description.trim())
                put("visibility", visibility)
            })
            val stream = parseStream(result["stream"]!!.jsonObject)
            connection = LiveConnection(stream, result.string("server_url"), result.string("participant_token"), result.string("role"))
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Could not start LIVE. Check your LiveKit configuration."
        } finally {
            busy = false
        }
    }

    suspend fun joinViewer(stream: LiveStreamItem) {
        busy = true
        try {
            val result = gateway.invoke("live-streams", buildJsonObject {
                put("action", "join_live")
                put("stream_id", stream.id)
            })
            val updated = parseStream(result["stream"]!!.jsonObject)
            connection = LiveConnection(updated, result.string("server_url"), result.string("participant_token"), result.string("role"))
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Could not join this LIVE stream."
        } finally {
            busy = false
        }
    }

    suspend fun joinStreamById(streamId: String) {
        busy = true
        endedReplayUrl = null
        try {
            val result = gateway.invoke("live-streams", buildJsonObject {
                put("action", "join_live")
                put("stream_id", streamId)
            })
            val updated = parseStream(result["stream"]!!.jsonObject)
            connection = LiveConnection(updated, result.string("server_url"), result.string("participant_token"), result.string("role"))
            guestRequestSent = false
            error = null
        } catch (e: Exception) {
            val replayOpened = runCatching {
                val replayResult = gateway.invoke("live-replays", buildJsonObject {
                    put("action", "list_replays")
                    put("stream_id", streamId)
                })
                val replayId = replayResult["replay"]?.jsonObject?.string("id").orEmpty()
                if (replayId.isNotBlank()) {
                    val playback = gateway.invoke("live-replays", buildJsonObject {
                        put("action", "playback_url")
                        put("replay_id", replayId)
                    })
                    endedReplayUrl = playback.string("playback_url")
                }
            }.isSuccess
            val joinError = if (replayOpened && !endedReplayUrl.isNullOrBlank()) null
                else (e.message ?: "Could not open this LIVE stream.")
            refreshStreams()
            error = joinError
        } finally {
            busy = false
        }
    }

    suspend fun requestGuestAccess() {
        val streamId = initialStreamId ?: return
        busy = true
        try {
            gateway.invoke("live-social", buildJsonObject {
                put("action", "request_guest")
                put("stream_id", streamId)
            })
            guestRequestSent = true
            error = "Access request sent. Wait for the host to approve you, then try joining again."
        } catch (e: Exception) {
            error = e.message ?: "Could not request access to this private LIVE."
        } finally {
            busy = false
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.CAMERA] == true && grants[Manifest.permission.RECORD_AUDIO] == true) {
            if (pendingHost) scope.launch { startHost() }
        } else {
            error = "Camera and microphone permissions are required to host a LIVE stream."
        }
        pendingHost = false
    }

    LaunchedEffect(initialStreamId) {
        if (!initialStreamId.isNullOrBlank()) joinStreamById(initialStreamId) else refreshStreams()
    }

    connection?.let { active ->
        LiveRoomScreen(
            connection = active,
            errorMessage = error,
            onShare = {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Join my LIVE on SephLoop: sephloop://live/${active.stream.id}")
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share LIVE invite"))
            },
            onLeave = {
                scope.launch {
                    val leaveResult = runCatching {
                        if (active.role == "host") {
                            runCatching {
                                val stopped = gateway.invoke("live-replays", buildJsonObject {
                                    put("action", "stop_stream_recording")
                                    put("stream_id", active.stream.id)
                                })
                                val replayId = stopped.string("replay_id")
                                if (replayId.isNotBlank()) {
                                    gateway.invoke("live-replays", buildJsonObject {
                                        put("action", "sync_replay")
                                        put("replay_id", replayId)
                                    })
                                }
                            }
                        }
                        gateway.invoke("live-streams", buildJsonObject {
                            put("action", if (active.role == "host") "end_live" else "leave_live")
                            put("stream_id", active.stream.id)
                        })
                    }
                    if (leaveResult.isSuccess) {
                        connection = null
                        refreshStreams()
                    } else {
                        error = leaveResult.exceptionOrNull()?.message ?: "Could not leave this LIVE stream."
                    }
                }
            }
        )
        return
    }

    Column(
        Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("SephLoop LIVE", style = MaterialTheme.typography.headlineMedium, color = SephLoopColors.SephWhite)
                Text("Go live or join creators in real time", color = SephLoopColors.SephGrey)
            }
            OutlinedButton(onClick = onBack) { Text("Close") }
        }
        Card(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Start a LIVE stream", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(value = title, onValueChange = { title = it.take(100) }, modifier = Modifier.fillMaxWidth(), label = { Text("Stream title") }, singleLine = true)
                OutlinedTextField(value = description, onValueChange = { description = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("Description (optional)") }, minLines = 2)
                Text("Who can watch?", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("public" to "Public", "followers" to "Followers", "private" to "Private").forEach { (value, label) ->
                        if (visibility == value) {
                            Button(onClick = { visibility = value }, modifier = Modifier.weight(1f)) { Text(label) }
                        } else {
                            OutlinedButton(onClick = { visibility = value }, modifier = Modifier.weight(1f)) { Text(label) }
                        }
                    }
                }
                Button(
                    onClick = {
                        val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                        val audioGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (cameraGranted && audioGranted) scope.launch { startHost() }
                        else {
                            pendingHost = true
                            cameraPermission.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                        }
                    },
                    enabled = !busy && title.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "Preparing…" else "●  Go LIVE") }
            }
        }
        LiveNotificationPreferencesCard()
        LiveReplayLibraryCard()
        endedReplayUrl?.let { LiveReplayPlayer(it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("LIVE now", style = MaterialTheme.typography.titleLarge, color = SephLoopColors.SephWhite)
            androidx.compose.material3.TextButton(onClick = { scope.launch { refreshStreams() } }, enabled = !loading) { Text("Refresh") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (initialStreamId != null && (guestRequestSent ||
            error?.contains("live_stream_private") == true ||
            error?.contains("live_stream_followers_only") == true)) {
            Card(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("LIVE access", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (guestRequestSent) "Your request is waiting for the host. Once approved, try joining again."
                        else "You need the host's approval to join as a guest. You can request access using this invite link.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                if (guestRequestSent) joinStreamById(initialStreamId)
                                else requestGuestAccess()
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (guestRequestSent) "Try joining again" else "Request access")
                    }
                }
            }
        }
        when {
            loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            streams.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("No creators are live right now. Start the first stream!", color = SephLoopColors.SephGrey)
            }
            else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(streams, key = { it.id }) { stream ->
                    Card(shape = RoundedCornerShape(18.dp)) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(color = SephLoopColors.SephPink, shape = CircleShape) {
                                        Text("LIVE", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), color = SephLoopColors.SephWhite, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Text("${stream.viewers} watching", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                                }
                                Text(stream.title, style = MaterialTheme.typography.titleMedium)
                                if (stream.description.isNotBlank()) Text(stream.description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                            Button(onClick = { scope.launch { joinViewer(stream) } }, enabled = !busy) { Text("Watch") }
                        }
                    }
                }
            }
        }
        Text("LIVE access is controlled by SephLoop. Hosts publish audio/video; viewers join with receive-only permissions.", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LiveRoomScreen(
    connection: LiveConnection,
    errorMessage: String?,
    onShare: () -> Unit,
    onLeave: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val room = remember(connection.token) { LiveKit.create(context.applicationContext) }
    var connected by remember(connection.token) { mutableStateOf(false) }
    var status by remember(connection.token) { mutableStateOf("Connecting to LIVE…") }
    var videoTrack by remember(connection.token) { mutableStateOf<VideoTrack?>(null) }
    var renderer by remember(connection.token) { mutableStateOf<SurfaceViewRenderer?>(null) }
    var micEnabled by remember(connection.token) { mutableStateOf(true) }
    var cameraEnabled by remember(connection.token) { mutableStateOf(true) }
    val gateway = remember { EdgeFunctionGateway() }
    val isHost = connection.role == "host"
    val isModerator = connection.role == "moderator"
    val canPublish = connection.role == "host" || connection.role == "guest"
    var mediaPermissionsGranted by remember(connection.token) {
        mutableStateOf(
            isHost || (
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                )
        )
    }
    val guestPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.CAMERA] == true && grants[Manifest.permission.RECORD_AUDIO] == true) {
            mediaPermissionsGranted = true
            scope.launch {
                room.localParticipant.setMicrophoneEnabled(true)
                room.localParticipant.setCameraEnabled(true)
                videoTrack = room.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? VideoTrack
            }
        } else {
            status = "Camera and microphone permissions are needed to join as a guest."
        }
    }

    DisposableEffect(canPublish, connected, mediaPermissionsGranted) {
        val serviceIntent = Intent(context, LiveStreamingForegroundService::class.java)
        if (canPublish && connected && mediaPermissionsGranted) {
            ContextCompat.startForegroundService(context, serviceIntent)
        }
        onDispose {
            if (canPublish) context.stopService(serviceIntent)
        }
    }

    LaunchedEffect(connection.stream.id, connected) {
        if (!connected) return@LaunchedEffect
        while (true) {
            delay(20_000)
            runCatching {
                gateway.invoke("live-streams", buildJsonObject {
                    put("action", "heartbeat_live")
                    put("stream_id", connection.stream.id)
                })
            }
        }
    }

    LaunchedEffect(connection.token) {
        try {
            room.connect(connection.serverUrl, connection.token, ConnectOptions(audio = false, video = false))
            connected = true
            status = "Connected"
            if (canPublish && isHost) {
                room.localParticipant.setMicrophoneEnabled(true)
                room.localParticipant.setCameraEnabled(true)
                videoTrack = room.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? VideoTrack
            } else if (canPublish) {
                val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                val audioGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (cameraGranted && audioGranted) {
                    mediaPermissionsGranted = true
                    room.localParticipant.setMicrophoneEnabled(true)
                    room.localParticipant.setCameraEnabled(true)
                    videoTrack = room.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? VideoTrack
                } else {
                    guestPermissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                }
            } else {
                videoTrack = room.remoteParticipants.values.firstNotNullOfOrNull { participant ->
                    participant.getTrackPublication(Track.Source.CAMERA)?.track as? VideoTrack
                }
            }
            room.events.collect { event ->
                when (event) {
                    is RoomEvent.TrackSubscribed -> if (event.track is VideoTrack) videoTrack = event.track as VideoTrack
                    is RoomEvent.TrackUnsubscribed -> if (event.track == videoTrack) videoTrack = null
                    else -> Unit
                }
            }
        } catch (e: Exception) {
            status = "Could not connect to LIVE."
        }
    }

    DisposableEffect(videoTrack, renderer) {
        val activeTrack = videoTrack
        val activeRenderer = renderer
        if (activeTrack != null && activeRenderer != null) activeTrack.addRenderer(activeRenderer)
        onDispose {
            if (activeTrack != null && activeRenderer != null) runCatching { activeTrack.removeRenderer(activeRenderer) }
        }
    }

    DisposableEffect(room) {
        onDispose {
            runCatching { renderer?.release() }
            runCatching { room.release() }
        }
    }

    var showEndConfirm by remember(connection.token) { mutableStateOf(false) }
    var showTools by remember(connection.token) { mutableStateOf(false) }
    val mediaShadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 2f), 4f)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext ->
                SurfaceViewRenderer(viewContext).also { view ->
                    room.initVideoRenderer(view)
                    renderer = view
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        if (!connected && status.startsWith("Connecting")) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = SephLoopColors.SephPink, modifier = Modifier.size(36.dp))
                Text("Connecting to LIVE...", color = Color.White)
            }
        } else if (status == "Could not connect to LIVE.") {
            Column(Modifier.align(Alignment.Center).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Could not connect to LIVE.", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text("Check your internet and try again.", color = Color.LightGray)
                Button(onClick = { status = "Connecting to LIVE..."; scope.launch { runCatching { room.connect(connection.serverUrl, connection.token, ConnectOptions(audio = false, video = false)); connected = true; status = "Connected" }.onFailure { status = "Could not connect to LIVE." } } }, shape = RoundedCornerShape(22.dp)) { Text("Try again") }
            }
        } else if (videoTrack == null && connected) {
            Text("Waiting for video...", color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(shape = CircleShape, color = Color.DarkGray, modifier = Modifier.size(32.dp)) {
                Box(contentAlignment = Alignment.Center) { Text(connection.stream.title.take(1).uppercase(), color = Color.White) }
            }
            Text(connection.stream.title, color = Color.White, style = MaterialTheme.typography.labelLarge.copy(shadow = mediaShadow), maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            Surface(color = Color(0xFFFF2E88), shape = RoundedCornerShape(4.dp)) {
                Box(Modifier.size(width = 42.dp, height = 20.dp), contentAlignment = Alignment.Center) { Text("LIVE", color = Color.White, style = MaterialTheme.typography.labelSmall) }
            }
            Text("◉ ${connection.stream.viewers}", color = Color.White, style = MaterialTheme.typography.labelMedium.copy(shadow = mediaShadow))
            if (isHost) Text("↗", color = Color.White, modifier = Modifier.padding(horizontal = 4.dp).then(Modifier), style = MaterialTheme.typography.titleLarge.copy(shadow = mediaShadow))
            TextButton(onClick = { if (isHost) showEndConfirm = true else onLeave() }, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) {
                Text("×", color = Color.White, style = MaterialTheme.typography.headlineSmall.copy(shadow = mediaShadow))
            }
        }
        if (connected) {
            LiveSocialPanel(
                streamId = connection.stream.id,
                isHost = isHost,
                isModerator = isModerator,
                canRequestGuest = connection.role == "viewer"
            )
            Row(
                Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 68.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (canPublish) TextButton(onClick = { micEnabled = !micEnabled; scope.launch { room.localParticipant.setMicrophoneEnabled(micEnabled) } }) { Text(if (micEnabled) "Mic" else "Muted", color = Color.White) }
                if (canPublish) TextButton(onClick = { cameraEnabled = !cameraEnabled; scope.launch { room.localParticipant.setCameraEnabled(cameraEnabled); videoTrack = room.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? VideoTrack } }) { Text(if (cameraEnabled) "Camera" else "Camera off", color = Color.White) }
                TextButton(onClick = { showTools = true }) { Text("⋯", color = Color.White, style = MaterialTheme.typography.headlineMedium) }
            }
        }
    }
    if (showTools) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showTools = false }) {
            Surface(shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (isHost) "Manage LIVE" else "LIVE options", style = MaterialTheme.typography.titleLarge)
                    if (isHost) {
                        TextButton(onClick = onShare) { Text("Share invite") }
                        LiveReplayControls(streamId = connection.stream.id, isHost = true)
                        TextButton(onClick = { showTools = false; showEndConfirm = true }) { Text("End LIVE", color = SephLoopColors.SephPink) }
                    } else {
                        TextButton(onClick = { showTools = false }) { Text("Close") }
                    }
                    TextButton(onClick = { showTools = false }) { Text("Done") }
                }
            }
        }
    }
    if (showEndConfirm) {
        AlertDialog(
            onDismissRequest = { showEndConfirm = false },
            title = { Text("End LIVE?") },
            text = { Text("Your LIVE stream will end for everyone.") },
            confirmButton = { TextButton(onClick = { showEndConfirm = false; onLeave() }) { Text("End LIVE", color = SephLoopColors.SephPink) } },
            dismissButton = { TextButton(onClick = { showEndConfirm = false }) { Text("Keep going") } }
        )
    }
}

@Composable
private fun LiveReplayControls(streamId: String, isHost: Boolean) {
    val gateway = remember { EdgeFunctionGateway() }
    val scope = rememberCoroutineScope()
    var replayId by remember(streamId) { mutableStateOf<String?>(null) }
    var status by remember(streamId) { mutableStateOf("none") }
    var message by remember(streamId) { mutableStateOf<String?>(null) }
    var playbackUrl by remember(streamId) { mutableStateOf<String?>(null) }
    var busy by remember(streamId) { mutableStateOf(false) }

    suspend fun refresh() {
        busy = true
        try {
            val result = gateway.invoke("live-replays", buildJsonObject {
                put("action", "list_replays")
                put("stream_id", streamId)
            })
            val replay = result["replay"]?.jsonObject
            if (replay != null) {
                replayId = replay.string("id")
                status = replay.string("status")
            }
        } catch (e: Exception) {
            message = e.message ?: "Unable to load replay."
        } finally { busy = false }
    }

    LaunchedEffect(streamId) { refresh() }

    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("LIVE replay", style = MaterialTheme.typography.titleMedium)
            Text("Status: $status", style = MaterialTheme.typography.bodySmall)
            if (isHost && (status == "none" || status == "failed")) {
                Button(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val result = gateway.invoke("live-replays", buildJsonObject {
                                put("action", "start_recording")
                                put("stream_id", streamId)
                            })
                            replayId = result.string("replay_id")
                            status = result.string("status")
                            message = "Recording started."
                        } catch (e: Exception) { message = e.message ?: "Could not start recording." }
                        finally { busy = false }
                    }
                }, enabled = !busy) { Text("Start recording") }
            }
            if (isHost && status == "recording" && replayId != null) {
                OutlinedButton(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            gateway.invoke("live-replays", buildJsonObject {
                                put("action", "stop_recording")
                                put("replay_id", replayId!!)
                            })
                            status = "processing"
                            message = "Recording stopped. Replay is processing."
                        } catch (e: Exception) { message = e.message ?: "Could not stop recording." }
                        finally { busy = false }
                    }
                }, enabled = !busy) { Text("Stop recording") }
            }
            if (isHost && status == "processing" && replayId != null) {
                OutlinedButton(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val result = gateway.invoke("live-replays", buildJsonObject {
                                put("action", "sync_replay")
                                put("replay_id", replayId!!)
                            })
                            status = result.string("status")
                            message = "Replay status: $status"
                        } catch (e: Exception) { message = e.message ?: "Could not refresh replay." }
                        finally { busy = false }
                    }
                }, enabled = !busy) { Text("Check replay") }
            }
            if (status == "ready" && replayId != null) {
                OutlinedButton(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val result = gateway.invoke("live-replays", buildJsonObject {
                                put("action", "playback_url")
                                put("replay_id", replayId!!)
                            })
                            playbackUrl = result["playback_url"]?.jsonPrimitive?.content
                            message = null
                        } catch (e: Exception) { message = e.message ?: "Unable to open replay." }
                        finally { busy = false }
                    }
                }, enabled = !busy) { Text("Play replay") }
            }
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            playbackUrl?.let { LiveReplayPlayer(it) }
        }
    }
}
