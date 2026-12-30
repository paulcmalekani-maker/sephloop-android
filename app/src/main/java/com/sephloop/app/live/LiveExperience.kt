package com.sephloop.app.live

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val LiveBg = Color(0xFF080A09)
private val LiveCard = Color(0xFF171A18)
private val LiveAccent = Color(0xFFB65CFF)
private val LiveMuted = Color(0xFF9A9F9B)
private val LiveRed = Color(0xFFFF365E)

@Composable
fun LiveHubScreen(initialSessionId: String? = null, onBack: () -> Unit) {
    val repository = remember { LiveSessionRepository() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<LiveSessionSummary>>(emptyList()) }
    var notifications by remember { mutableStateOf<List<LiveNotification>>(emptyList()) }
    var replays by remember { mutableStateOf<List<LiveReplay>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var activeCredentials by remember { mutableStateOf<LiveSessionCredentials?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var createTitle by remember { mutableStateOf("") }
    var createCategory by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf("public") }
    var guestSlots by remember { mutableStateOf(3) }
    var maxViewers by remember { mutableStateOf(100) }
    var recordOnStart by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf(false) }

    suspend fun reload() {
        refreshing = true
        try {
            sessions = repository.discoverLive()
            notifications = repository.loadNotifications()
            replays = repository.loadReplays()
            error = null
        } catch (exception: Exception) {
            error = exception.message ?: "Unable to load Live right now."
        } finally {
            loading = false
            refreshing = false
        }
    }

    fun beginBroadcast() {
        if (starting) return
        starting = true
        error = null
        scope.launch {
            try {
                val credentials = repository.startLive(
                    title = createTitle,
                    visibility = visibility,
                    category = createCategory,
                    maxViewers = maxViewers,
                    maxGuestSlots = guestSlots
                )
                activeCredentials = credentials
                showCreate = false
            } catch (exception: Exception) {
                error = exception.message ?: "Could not start your Live."
            } finally {
                starting = false
                pendingStart = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allowed = grants[Manifest.permission.CAMERA] == true &&
            grants[Manifest.permission.RECORD_AUDIO] == true
        if (allowed && pendingStart) beginBroadcast()
        else if (pendingStart) {
            error = "Camera and microphone permissions are required to broadcast."
            pendingStart = false
        }
    }

    LaunchedEffect(initialSessionId) {
        val id = initialSessionId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        try {
            activeCredentials = repository.joinLive(id)
        } catch (exception: Exception) {
            error = exception.message ?: "This Live link is unavailable."
        }
    }

    LaunchedEffect(activeCredentials) {
        if (activeCredentials != null) return@LaunchedEffect
        reload()
        while (isActive) {
            delay(30_000)
            if (activeCredentials == null) reload()
        }
    }

    if (activeCredentials == null) BackHandler { onBack() }

    if (activeCredentials != null) {
        LiveRoomScreen(
            initialCredentials = activeCredentials!!,
            repository = repository,
            recordOnStart = recordOnStart,
            onExit = {
                activeCredentials = null
                scope.launch { reload() }
            }
        )
        return
    }

    Scaffold(containerColor = LiveBg) { padding ->
        Column(
            Modifier.fillMaxSize().background(LiveBg).padding(padding)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text("LIVE", color = LiveRed, fontWeight = FontWeight.Black,
                        style = MaterialTheme.typography.labelLarge)
                    Text("Watch and go live", style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { scope.launch { reload() } }, enabled = !refreshing) {
                    Text(if (refreshing) "Refreshing" else "Refresh")
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF24182D)),
                shape = RoundedCornerShape(22.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(shape = CircleShape, color = LiveRed, modifier = Modifier.size(54.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("●", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Start your Live", fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleLarge)
                        Text("Broadcast, invite guests and talk with your audience.",
                            color = Color(0xFFD2C8D8), style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { showCreate = true }) { Text("Go LIVE") }
                }
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LIVE NOW", color = Color.White, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Text("${sessions.size} broadcasts", color = LiveMuted,
                    style = MaterialTheme.typography.labelSmall)
            }
            when {
                loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = LiveAccent)
                }
                sessions.isEmpty() -> EmptyLiveState()
                else -> LazyColumn(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(sessions, key = { it.id }) { session ->
                        LiveSessionCard(session = session, onJoin = {
                            scope.launch {
                                try {
                                    activeCredentials = repository.joinLive(session.id)
                                } catch (exception: Exception) {
                                    error = exception.message ?: "Unable to join this Live."
                                }
                            }
                        })
                    }
                }
            }

            if (notifications.isNotEmpty()) {
                Text("LIVE ACTIVITY", color = LiveMuted, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelSmall)
                notifications.take(3).forEach { notification ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when (notification.kind) {
                                "creator_live" -> "@${notification.username} is LIVE"
                                "guest_approved" -> "@${notification.username} approved your guest request"
                                "moderator_added" -> "@${notification.username} made you a Live moderator"
                                else -> "@${notification.username} requested to join your stage"
                            },
                            color = Color.White, modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = {
                            scope.launch {
                                runCatching { activeCredentials = repository.joinLive(notification.sessionId) }
                                    .onFailure { error = it.message ?: "This Live is no longer available." }
                                runCatching { repository.markNotificationRead(notification.id) }
                                notifications = notifications.map {
                                    if (it.id == notification.id) it.copy(read = true) else it
                                }
                            }
                        }) { Text("Open") }
                    }
                }
            }

            if (replays.isNotEmpty()) {
                Text("YOUR LIVE REPLAYS", color = LiveMuted, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelSmall)
                replays.take(3).forEach { replay ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Replay · ${replay.status}", color = Color.White,
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        if (!replay.playbackUrl.isNullOrBlank()) {
                            TextButton(onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                        data = android.net.Uri.parse(replay.playbackUrl)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    })
                                }
                            }) { Text("Play") }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { if (!starting) showCreate = false },
            title = { Text("Set up your Live") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = createTitle, onValueChange = { createTitle = it.take(100) },
                        label = { Text("Live title") }, singleLine = true
                    )
                    OutlinedTextField(
                        value = createCategory, onValueChange = { createCategory = it.take(50) },
                        label = { Text("Category (optional)") }, singleLine = true
                    )
                    Text("Who can watch?", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("public", "followers", "private").forEach { item ->
                            FilterChoice(item.replaceFirstChar { it.uppercase() }, visibility == item) {
                                visibility = item
                            }
                        }
                    }
                    Text("Guest seats: ${guestSlots}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { guestSlots = (guestSlots - 1).coerceAtLeast(1) }) { Text("−") }
                        OutlinedButton(onClick = { guestSlots = (guestSlots + 1).coerceAtMost(4) }) { Text("+") }
                    }
                    Text("Audience limit: ${maxViewers}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(50, 100, 250, 500).forEach { value ->
                            FilterChoice(value.toString(), maxViewers == value) { maxViewers = value }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = recordOnStart, onCheckedChange = { recordOnStart = it }
                        )
                        Column {
                            Text("Record this Live")
                            Text("Saves a replay to your creator account when recording storage is configured.",
                                color = LiveMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = createTitle.isNotBlank() && !starting,
                    onClick = {
                        pendingStart = true
                        val camera = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                        val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (camera && mic) beginBroadcast()
                        else permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                    }
                ) {
                    if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("Start Live")
                }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun FilterChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) LiveAccent.copy(alpha = 0.24f) else LiveCard,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) LiveAccent else Color(0xFF343A35)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(label, color = Color.White, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun LiveSessionCard(session: LiveSessionSummary, onJoin: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onJoin),
        colors = CardDefaults.cardColors(containerColor = LiveCard),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(color = Color(0xFF30213D), shape = RoundedCornerShape(14.dp), modifier = Modifier.size(58.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text(session.creatorName.take(1).uppercase(), color = Color.White,
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = LiveRed, shape = RoundedCornerShape(5.dp)) {
                        Text("LIVE", color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Text("  @${session.creatorUsername}", color = LiveMuted,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                Text(session.title, color = Color.White, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${session.viewerCount} watching · ${session.visibility}",
                    color = LiveMuted, style = MaterialTheme.typography.labelSmall)
            }
            FilledTonalButton(onClick = onJoin) { Text("Watch") }
        }
    }
}

@Composable
private fun EmptyLiveState() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("◉", color = LiveAccent, style = MaterialTheme.typography.displaySmall)
        Text("No one is live right now", color = Color.White, fontWeight = FontWeight.SemiBold)
        Text("Start a broadcast or check back soon.", color = LiveMuted,
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LiveRoomScreen(
    initialCredentials: LiveSessionCredentials,
    repository: LiveSessionRepository,
    recordOnStart: Boolean,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { LiveRoomManager() }
    var credentials by remember(initialCredentials.sessionId) { mutableStateOf(initialCredentials) }
    var room by remember { mutableStateOf<Room?>(null) }
    var connecting by remember { mutableStateOf(true) }
    var connectionError by remember { mutableStateOf<String?>(null) }
    var cameraOn by remember { mutableStateOf(credentials.canPublish) }
    var micOn by remember { mutableStateOf(credentials.canPublish) }
    var recording by remember { mutableStateOf(false) }
    var comments by remember { mutableStateOf<List<LiveComment>>(emptyList()) }
    var gifts by remember { mutableStateOf<List<LiveGift>>(emptyList()) }
    var showGiftPicker by remember { mutableStateOf(false) }
    var guestRequests by remember { mutableStateOf<List<LiveGuestRequest>>(emptyList()) }
    var viewerCount by remember { mutableStateOf(0) }
    var reactionCount by remember { mutableStateOf(0) }
    var commentText by remember { mutableStateOf("") }
    var commentSending by remember { mutableStateOf(false) }
    var guestStatus by remember { mutableStateOf("none") }
    var showGuests by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("") }
    var actionError by remember { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var pendingGuestRequest by remember { mutableStateOf(false) }
    var pendingGuestRefresh by remember { mutableStateOf(false) }

    fun leaveRoom(endBroadcast: Boolean) {
        if (leaving) return
        leaving = true
        scope.launch {
            try {
                runCatching { manager.disconnect() }
                if (credentials.isHost && endBroadcast) {
                    if (recording) runCatching { repository.stopRecording(credentials.sessionId) }
                    repository.endLive(credentials.sessionId)
                } else if (credentials.canPublish && !credentials.isHost) {
                    runCatching { repository.leaveGuest(credentials.sessionId) }
                }
                onExit()
            } catch (exception: Exception) {
                actionError = exception.message ?: "Could not finish the Live session."
                leaving = false
            }
        }
    }

    BackHandler(enabled = true) { leaveRoom(credentials.isHost) }

    val guestPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allowed = grants[Manifest.permission.CAMERA] == true &&
            grants[Manifest.permission.RECORD_AUDIO] == true
        if (allowed && pendingGuestRequest) {
            scope.launch {
                try {
                    guestStatus = repository.requestGuest(credentials.sessionId)
                } catch (exception: Exception) {
                    actionError = exception.message ?: "Could not request a guest seat."
                } finally {
                    pendingGuestRequest = false
                }
            }
        } else {
            pendingGuestRequest = false
            actionError = "Camera and microphone permissions are needed to join the stage."
        }
    }

    LaunchedEffect(credentials.participantToken) {
        connecting = true
        connectionError = null
        try {
            val connectedRoom = manager.connect(context, credentials)
            room = connectedRoom
            connecting = false
            if (credentials.isHost && recordOnStart && !recording) {
                runCatching { repository.startRecording(credentials.sessionId) }
                    .onSuccess { recording = true }
                    .onFailure { actionError = it.message ?: "Recording could not start." }
            }
        } catch (exception: Exception) {
            connectionError = exception.message ?: "Could not connect to the Live server."
            connecting = false
        }
    }

    DisposableEffect(manager) {
        onDispose { scope.launch { manager.disconnect() } }
    }

    LaunchedEffect(room, credentials.sessionId, credentials.role) {
        if (room == null) return@LaunchedEffect
        suspend fun refreshChat() {
            runCatching { repository.loadChat(credentials.sessionId) }
                .onSuccess { snapshot -> comments = snapshot.comments }
        }
        suspend fun refreshStats() {
            runCatching { repository.loadStats(credentials.sessionId) }
                .onSuccess { stats ->
                    viewerCount = stats.viewerCount
                    reactionCount = stats.reactionCount
                }
        }
        suspend fun refreshGuests() {
            runCatching { repository.listGuestRequests(credentials.sessionId) }
                .onSuccess { guestRequests = it }
        }
        suspend fun refreshGifts() {
            runCatching { repository.loadGifts(credentials.sessionId) }
                .onSuccess { gifts = it }
        }
        val commentsJob = launch {
            repository.observeLiveComments(credentials.sessionId).collect { comment ->
                if (comment == null) refreshChat()
                else comments = (comments.filterNot { it.id == comment.id } + comment).takeLast(60)
            }
        }
        val guestsJob = if (credentials.canModerate) launch {
            repository.observeGuestRequests(credentials.sessionId).collect { refreshGuests() }
        } else null
        val giftsJob = launch {
            repository.observeLiveGifts(credentials.sessionId).collect { gift ->
                gifts = (gifts.filterNot { it.id == gift.id } + gift).takeLast(20)
            }
        }
        refreshChat()
        refreshStats()
        refreshGifts()
        if (credentials.canModerate) refreshGuests()
        var fallbackTick = 0
        while (isActive) {
            delay(15_000)
            refreshStats()
            if (fallbackTick++ % 2 == 0) {
                refreshChat()
                refreshGifts()
            }
            if (credentials.canModerate) refreshGuests()
            if (credentials.role == "viewer" && guestStatus == "pending") {
                runCatching { repository.guestStatus(credentials.sessionId) }
                    .onSuccess { status ->
                        guestStatus = status
                        if (status == "approved") pendingGuestRefresh = true
                    }
            }
        }
        commentsJob.cancel()
        guestsJob?.cancel()
        giftsJob.cancel()
    }

    LaunchedEffect(pendingGuestRefresh) {
        if (pendingGuestRefresh && credentials.role == "viewer") {
            pendingGuestRefresh = false
            try {
                val guestCredentials = repository.joinLive(credentials.sessionId)
                if (guestCredentials.canPublish) {
                    credentials = guestCredentials
                    room = manager.connect(context, guestCredentials)
                    cameraOn = true
                    micOn = true
                    guestStatus = "approved"
                }
            } catch (exception: Exception) {
                actionError = exception.message ?: "Your guest seat was approved, but joining failed."
            }
        }
    }

    val videoTracks = remember(room, credentials.participantToken) { mutableStateListOf<Pair<String, VideoTrack>>() }
    LaunchedEffect(room, credentials.participantToken) {
        val activeRoom = room ?: return@LaunchedEffect
        while (isActive) {
            val found = mutableListOf<Pair<String, VideoTrack>>()
            activeRoom.localParticipant.videoTrackPublications.forEach { (publication, track) ->
                (track as? VideoTrack)?.let { found.add("local-${publication.sid}" to it) }
            }
            activeRoom.remoteParticipants.values.forEach { participant ->
                participant.videoTrackPublications.forEach { (publication, track) ->
                    (track as? VideoTrack)?.let { found.add("${publication.sid}" to it) }
                }
            }
            videoTracks.clear()
            videoTracks.addAll(found.distinctBy { it.first }.take(5))
            delay(900)
        }
    }

    Scaffold(containerColor = LiveBg) { padding ->
        Column(
            Modifier.fillMaxSize().background(LiveBg).padding(padding)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { leaveRoom(credentials.isHost) }, enabled = !leaving) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Leave Live", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(credentials.title, color = Color.White, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (credentials.isHost) "You are hosting"
                        else if (credentials.canPublish) "You are on stage"
                        else if (credentials.isModerator) "Live moderator"
                        else "Watching Live",
                        color = LiveMuted, style = MaterialTheme.typography.labelSmall
                    )
                }
                Surface(color = LiveRed, shape = RoundedCornerShape(6.dp)) {
                    Text("LIVE", color = Color.White, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
                Text("  ${viewerCount}", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }

            if (connecting) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = LiveAccent)
                }
            } else if (connectionError != null) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("Unable to connect", color = Color.White, fontWeight = FontWeight.Bold)
                    Text(connectionError ?: "", color = LiveMuted)
                    Button(onClick = { leaveRoom(credentials.isHost) }) { Text("Close") }
                }
            } else {
                if (videoTracks.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().weight(1f).padding(12.dp)
                            .background(LiveCard, RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = LiveAccent, modifier = Modifier.size(28.dp))
                            Text("Waiting for video…", color = LiveMuted,
                                modifier = Modifier.padding(top = 10.dp))
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        videoTracks.chunked(if (videoTracks.size == 1) 1 else 2).forEach { rowTracks ->
                            Row(
                                Modifier.fillMaxWidth().weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowTracks.forEach { (_, track) ->
                                    LiveVideoTile(room = room!!, track = track, modifier = Modifier.weight(1f).fillMaxSize())
                                }
                                if (rowTracks.size == 1 && videoTracks.size > 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (credentials.canPublish) {
                        FilledTonalButton(onClick = {
                            scope.launch {
                                runCatching { manager.setMicrophone(!micOn) }
                                    .onSuccess { micOn = !micOn }
                                    .onFailure { actionError = it.message }
                            }
                        }) {
                            Icon(if (micOn) Icons.Default.Mic else Icons.Default.MicOff, contentDescription = null)
                            Text(if (micOn) "Mute" else "Unmute")
                        }
                        FilledTonalButton(onClick = {
                            scope.launch {
                                runCatching { manager.setCamera(!cameraOn) }
                                    .onSuccess { cameraOn = !cameraOn }
                                    .onFailure { actionError = it.message }
                            }
                        }) {
                            Icon(if (cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff, contentDescription = null)
                            Text(if (cameraOn) "Camera" else "Camera off")
                        }
                        IconButton(onClick = { manager.switchCamera() }) {
                            Icon(Icons.Default.Cameraswitch, contentDescription = "Switch camera", tint = Color.White)
                        }
                    } else {
                        FilledTonalButton(onClick = {
                            pendingGuestRequest = true
                            val camera = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (camera && mic) {
                                scope.launch {
                                    runCatching { repository.requestGuest(credentials.sessionId) }
                                        .onSuccess { guestStatus = it }
                                        .onFailure { actionError = it.message }
                                    pendingGuestRequest = false
                                }
                            } else {
                                guestPermissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                            }
                        }, enabled = guestStatus != "pending" && guestStatus != "approved") {
                            Text(if (guestStatus == "pending") "Request sent" else "Request to join")
                        }
                        if (guestStatus == "pending") Text("Waiting for host", color = LiveMuted,
                            style = MaterialTheme.typography.labelSmall)
                    }

                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = {
                        scope.launch {
                            runCatching { repository.react(credentials.sessionId) }
                                .onSuccess { reactionCount += 1 }
                                .onFailure { actionError = it.message }
                        }
                    }) {
                        Icon(Icons.Default.Favorite, contentDescription = "Send heart", tint = LiveRed)
                    }
                    Text(reactionCount.toString(), color = LiveMuted, style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = { showGiftPicker = true }) { Text("Gift") }
                    if (credentials.canModerate) {
                        TextButton(onClick = { showGuests = true }) {
                            Text("Guests ${guestRequests.count { it.status == "pending" }}")
                        }
                    }
                    if (credentials.isHost) {
                        TextButton(onClick = {
                            scope.launch {
                                if (recording) {
                                    runCatching { repository.stopRecording(credentials.sessionId) }
                                        .onSuccess { recording = false }
                                        .onFailure { actionError = it.message }
                                } else {
                                    runCatching { repository.startRecording(credentials.sessionId) }
                                        .onSuccess { recording = true }
                                        .onFailure { actionError = it.message }
                                }
                            }
                        }) { Text(if (recording) "Stop REC" else "Record") }
                        Button(onClick = { leaveRoom(true) }, enabled = !leaving) { Text("End") }
                    } else if (credentials.canPublish) {
                        TextButton(onClick = { leaveRoom(false) }) { Text("Leave stage") }
                    } else {
                        TextButton(onClick = { showReport = true }) { Text("Report") }
                        TextButton(onClick = { leaveRoom(false) }) { Text("Leave") }
                    }
                }

                actionError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 14.dp),
                        style = MaterialTheme.typography.labelSmall)
                }

                if (gifts.isNotEmpty()) {
                    Text(
                        gifts.takeLast(3).joinToString("   ") { gift ->
                            val emoji = when (gift.giftCode) {
                                "heart" -> "❤️"
                                "flower" -> "🌹"
                                "star" -> "⭐"
                                "fire" -> "🔥"
                                else -> "👑"
                            }
                            "${gift.displayName} sent $emoji"
                        },
                        color = LiveAccent, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Divider(color = Color(0xFF292E2A))
                Text("LIVE CHAT", color = LiveMuted, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                LazyColumn(
                    Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    items(comments, key = { it.id }) { comment ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("@${comment.username.ifBlank { "viewer" }} ",
                                color = LiveAccent, fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelSmall)
                            Text(comment.body, color = Color.White, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f))
                            if (credentials.canModerate) {
                                IconButton(onClick = {
                                    scope.launch {
                                        runCatching { repository.hideComment(credentials.sessionId, comment.id) }
                                            .onSuccess { comments = comments.filterNot { it.id == comment.id } }
                                            .onFailure { actionError = it.message }
                                    }
                                }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "Hide comment",
                                        tint = LiveMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = commentText, onValueChange = { commentText = it.take(500) },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Say something…") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                    )
                    Button(enabled = commentText.isNotBlank() && !commentSending, onClick = {
                        val text = commentText.trim()
                        commentSending = true
                        scope.launch {
                            runCatching { repository.sendComment(credentials.sessionId, text) }
                                .onSuccess { sent ->
                                comments = (comments.filterNot { it.id == sent.id } + sent).takeLast(60)
                                commentText = ""
                            }
                                .onFailure { actionError = it.message ?: "Comment could not be sent." }
                            commentSending = false
                        }
                    }) { Text("Send") }
                }
            }
        }
    }


    if (showGiftPicker) {
        AlertDialog(
            onDismissRequest = { showGiftPicker = false },
            title = { Text("Send a free gift") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("These are free reactions. No coins, purchases or payment provider are connected.",
                        color = LiveMuted, style = MaterialTheme.typography.bodySmall)
                    listOf("heart", "flower", "star", "fire", "crown").forEach { giftCode ->
                        val label = when (giftCode) {
                            "heart" -> "❤️  Heart"
                            "flower" -> "🌹  Rose"
                            "star" -> "⭐  Star"
                            "fire" -> "🔥  Fire"
                            else -> "👑  Crown"
                        }
                        TextButton(onClick = {
                            scope.launch {
                                runCatching { repository.sendGift(credentials.sessionId, giftCode) }
                                    .onSuccess { actionError = null }
                                    .onFailure { actionError = it.message }
                                showGiftPicker = false
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showGiftPicker = false }) { Text("Close") } }
        )
    }

    if (showGuests) {
        AlertDialog(
            onDismissRequest = { showGuests = false },
            title = { Text("Guest requests and stage") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (guestRequests.isEmpty()) Text("No guest requests yet.")
                    guestRequests.forEach { request ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(request.displayName, fontWeight = FontWeight.SemiBold)
                                Text("@${request.username} · ${request.status}",
                                    color = LiveMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            if (request.status == "pending") {
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching { repository.approveGuest(credentials.sessionId, request.guestId) }
                                            .onSuccess { guestRequests = repository.listGuestRequests(credentials.sessionId) }
                                            .onFailure { actionError = it.message }
                                    }
                                }) { Text("Approve") }
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching { repository.rejectGuest(credentials.sessionId, request.guestId) }
                                            .onSuccess { guestRequests = repository.listGuestRequests(credentials.sessionId) }
                                            .onFailure { actionError = it.message }
                                    }
                                }) { Text("Decline") }
                            } else if (request.status == "approved") {
                                if (credentials.isHost) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching {
                                                repository.setModerator(credentials.sessionId, request.guestId, !request.isModerator)
                                            }.onSuccess {
                                                guestRequests = repository.listGuestRequests(credentials.sessionId)
                                                actionError = if (request.isModerator) "Moderator role removed." else "Moderator assigned."
                                            }.onFailure { actionError = it.message }
                                        }
                                    }) { Text(if (request.isModerator) "Remove mod" else "Make mod") }
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            repository.muteGuest(credentials.sessionId, request.guestId, !request.isMuted)
                                        }.onSuccess {
                                            guestRequests = repository.listGuestRequests(credentials.sessionId)
                                        }.onFailure { actionError = it.message }
                                    }
                                }) { Text(if (request.isMuted) "Unmute" else "Mute") }
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching { repository.kickGuest(credentials.sessionId, request.guestId) }
                                            .onSuccess { guestRequests = repository.listGuestRequests(credentials.sessionId) }
                                            .onFailure { actionError = it.message }
                                    }
                                }) { Text("Remove") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showGuests = false }) { Text("Done") } }
        )
    }

    if (showReport) {
        AlertDialog(
            onDismissRequest = { showReport = false },
            title = { Text("Report this Live") },
            text = {
                OutlinedTextField(
                    value = reportReason, onValueChange = { reportReason = it.take(500) },
                    label = { Text("Tell us what is wrong") }
                )
            },
            confirmButton = {
                Button(enabled = reportReason.trim().length >= 3, onClick = {
                    scope.launch {
                        runCatching { repository.reportLive(credentials.sessionId, reportReason.trim()) }
                            .onSuccess { showReport = false; actionError = "Report submitted." }
                            .onFailure { actionError = it.message }
                    }
                }) { Text("Submit report") }
            },
            dismissButton = { TextButton(onClick = { showReport = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun LiveVideoTile(room: Room, track: VideoTrack, modifier: Modifier = Modifier) {
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    AndroidView(
        modifier = modifier.background(Color.Black, RoundedCornerShape(14.dp)),
        factory = { context ->
            SurfaceViewRenderer(context).also { view ->
                room.initVideoRenderer(view)
                renderer = view
            }
        },
        update = { }
    )
    DisposableEffect(renderer, track) {
        val view = renderer
        if (view != null) track.addRenderer(view)
        onDispose {
            if (view != null) track.removeRenderer(view)
        }
    }
    DisposableEffect(renderer) {
        onDispose { renderer?.release() }
    }
}
