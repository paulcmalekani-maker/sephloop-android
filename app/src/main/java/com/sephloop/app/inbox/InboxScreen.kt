package com.sephloop.app.inbox
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.storage.storage
import io.ktor.http.contentType
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import java.io.File
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.PersonAddAlt1
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.compose.AsyncImage
import com.sephloop.app.data.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import io.github.jan.supabase.realtime.PostgresAction
import java.time.Instant
import java.util.UUID

private val InboxBg get() = SephLoopColors.Black
private val InboxCard get() = SephLoopColors.DarkSurface
private val InboxAccent get() = SephLoopColors.Primary
private val InboxMuted get() = SephLoopColors.SephGrey

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    onCreatorSelected: (Profile) -> Unit = {},
    onOpenLive: (String) -> Unit = {},
    onUnreadCountChanged: (Int) -> Unit = {},
    initialMessageProfile: Profile? = null,
    onInitialMessageHandled: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repository = remember { DirectMessageRepository() }
    val notificationRepository = remember { NotificationRepository() }
    val liveNotificationRepository = remember { LiveNotificationRepository() }
    val systemNotificationRepository = remember { SystemNotificationRepository() }
    val scope = rememberCoroutineScope()
    val networkOnline by NetworkStatus.online.collectAsState()
    var currentUserId by remember { mutableStateOf<String?>(null) }
    var myProfile by remember { mutableStateOf<Profile?>(null) }
    var conversations by remember { mutableStateOf<List<DmConversation>>(emptyList()) }
    LaunchedEffect(conversations) { onUnreadCountChanged(conversations.sumOf { it.unreadCount }) }
    var stories by remember { mutableStateOf<List<InboxStory>>(emptyList()) }
    var notifications by remember { mutableStateOf<List<SocialNotification>>(emptyList()) }
    var liveNotifications by remember { mutableStateOf<List<LiveActivityNotification>>(emptyList()) }
    var onlineUserIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var systemNotifications by remember { mutableStateOf<List<SystemNotification>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var section by remember { mutableStateOf("Messages") }
    var activityFilter by remember { mutableStateOf("All") }
    var search by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<DmConversation?>(null) }
    var messages by remember { mutableStateOf<List<DmMessage>>(emptyList()) }
    var composer by remember { mutableStateOf("") }
    var creatorQuery by remember { mutableStateOf("") }
    var creatorResults by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var showNewMessage by remember { mutableStateOf(false) }
    var groupMode by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var selectedGroupMembers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var storySelected by remember { mutableStateOf<InboxStory?>(null) }
    var reportTarget by remember { mutableStateOf<DmConversation?>(null) }
    var reportReason by remember { mutableStateOf("") }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var moderatorAccess by remember { mutableStateOf(false) }
    var moderationReports by remember { mutableStateOf<List<DmReport>>(emptyList()) }
    var showSystemNoticeDialog by remember { mutableStateOf(false) }
    var systemNoticeTitle by remember { mutableStateOf("") }
    var systemNoticeBody by remember { mutableStateOf("") }
    val storyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val ownerId = currentUserId ?: return@launch
            busy = true
            error = null
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not read the selected story.")
                require(bytes.isNotEmpty() && bytes.size <= 50 * 1024 * 1024) {
                    "Choose story media smaller than 50 MB."
                }
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                require(mime in setOf("image/jpeg", "image/png", "image/webp", "video/mp4", "video/webm")) {
                    "Choose JPG, PNG, WebP, MP4 or WebM media."
                }
                val mediaType = if (mime.startsWith("video/")) "video" else "image"
                val extension = when (mime) {
                    "image/png" -> "png"; "image/webp" -> "webp"
                    "video/mp4" -> "mp4"; "video/webm" -> "webm"; else -> "jpg"
                }
                val storageKey = "$ownerId/story-${UUID.randomUUID()}.$extension"
                SupabaseClientProvider.client.storage.from("story-media").upload(storageKey, bytes) {
                    contentType = io.ktor.http.ContentType.parse(mime)
                }
                com.sephloop.app.profile.CreatorProfileRepository().addStory(ownerId, storageKey, null, mediaType)
                stories = repository.stories()
                infoMessage = "Your story is live for 24 hours."
            } catch (exception: Exception) {
                error = exception.message ?: "Unable to publish your story."
            } finally {
                busy = false
            }
        }
    }

    suspend fun reload() {
        loading = true
        error = null
        currentUserId?.let { cachedUserId ->
            notifications = OfflineCache.readNotifications(cachedUserId)
        }
        if (!networkOnline) {
            loading = false
            return
        }
        try {
            conversations = repository.conversations()
        } catch (_: Exception) {
            // Keep the last inbox state visible.
        }
        try {
            stories = repository.stories()
        } catch (_: Exception) {
            // Stories are allowed to fail without hiding messages or activity.
        }
        try {
            notifications = notificationRepository.getNotifications(80)
            currentUserId?.let { OfflineCache.saveNotifications(it, notifications) }
        } catch (_: Exception) {
            // Keep cached notifications and their last known unread state.
        }
        try {
            liveNotifications = liveNotificationRepository.getNotifications()
        } catch (_: Exception) {
            // LIVE activity is an independent section.
        }
        try {
            systemNotifications = systemNotificationRepository.getNotifications()
        } catch (_: Exception) {
            // System notices are independent from social activity.
        }
        runCatching {
            onlineUserIds = PresenceRepository().onlineUserIds(
                conversations.map { it.otherProfile.id } + stories.map { it.userId }
            )
        }
        loading = false
    }

    suspend fun openConversation(conversation: DmConversation) {
        selected = conversation
        messages = emptyList()
        try {
            messages = repository.messages(conversation.id)
            conversations = repository.conversations()
        } catch (exception: Exception) {
            error = exception.message ?: "Unable to open this conversation."
        }
    }

    LaunchedEffect(networkOnline) {
        currentUserId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
        myProfile = currentUserId?.let { id -> runCatching { ProfileRepository().getProfile(id) }.getOrNull() }
        moderatorAccess = runCatching { repository.canModerate() }.getOrDefault(false)
        reload()
    }
    LaunchedEffect(networkOnline, currentUserId) {
        while (networkOnline && currentUserId != null) {
            runCatching {
                onlineUserIds = PresenceRepository().onlineUserIds(
                    conversations.map { it.otherProfile.id } + stories.map { it.userId }
                )
            }
            kotlinx.coroutines.delay(30_000)
        }
    }
    LaunchedEffect(initialMessageProfile?.id, currentUserId, networkOnline) {
        val target = initialMessageProfile ?: return@LaunchedEffect
        val me = currentUserId ?: return@LaunchedEffect
        if (target.id == me || !networkOnline) return@LaunchedEffect
        busy = true
        runCatching {
            val conversationId = repository.start(target.id)
            val conversation = repository.conversations().firstOrNull { it.id == conversationId }
            if (conversation != null) openConversation(conversation)
            else error = "Conversation started. It will appear in your messages shortly."
        }.onSuccess {
            onInitialMessageHandled()
        }.onFailure {
            error = it.message ?: "Could not open this conversation."
            onInitialMessageHandled()
        }
        busy = false
    }
    LaunchedEffect(creatorQuery, showNewMessage) {
        val term = creatorQuery.trim()
        if (!showNewMessage || term.isBlank()) {
            creatorResults = emptyList()
        } else {
            kotlinx.coroutines.delay(300)
            runCatching { repository.searchCreators(term) }.onSuccess { creatorResults = it }
                .onFailure { error = it.message ?: "Creator search failed." }
        }
    }

    LaunchedEffect(selected?.id) {
        val conversationId = selected?.id ?: return@LaunchedEffect
        val channel = SupabaseClientProvider.client.realtime.channel("dm-messages-" + conversationId)
        val changes = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "dm_messages"
        }
        try {
            channel.subscribe(blockUntilSubscribed = true)
            changes.collect {
                runCatching { repository.messages(conversationId) }.onSuccess { messages = it }
            }
        } catch (exception: Exception) {
            error = exception.message ?: "Live message connection interrupted."
        } finally {
            SupabaseClientProvider.client.realtime.removeChannel(channel)
        }
    }
    if (selected != null) {
        val conversation = selected!!
        val me = currentUserId ?: ""
        val isRequest = conversation.status == "pending" && conversation.requestedBy != me
        val waitingForReply = conversation.status == "pending" && conversation.requestedBy == me
        DirectChatScreen(
            conversation = conversation,
            messages = messages,
            currentUserId = me,
            composer = composer,
            onComposerChange = { composer = it },
            onBack = {
                selected = null
                composer = ""
                scope.launch { reload() }
            },
            onSendVoiceNote = { file ->
                scope.launch {
                    busy = true
                    runCatching { repository.sendAttachment(conversation.id, file.readBytes(), file.name, "audio/mp4", "audio") }
                        .onSuccess { messages = messages + it; conversations = repository.conversations() }
                        .onFailure { error = it.message ?: "Voice note could not be sent." }
                    busy = false
                }
            },
            onSendGif = { gif ->
                if (!busy) {
                    busy = true
                    scope.launch {
                        runCatching { repository.sendGif(conversation.id, gif) }
                            .onSuccess { messages = messages + it; conversations = repository.conversations() }
                            .onFailure { error = it.message ?: "GIF could not be sent." }
                        busy = false
                    }
                }
            },
            onSendSticker = { sticker ->
                scope.launch {
                    runCatching { repository.sendSticker(conversation.id, sticker) }
                        .onSuccess { messages = messages + it; conversations = repository.conversations() }
                        .onFailure { error = it.message ?: "Sticker could not be sent." }
                }
            },
            onSendAttachment = { uri ->
                if (!busy && !waitingForReply) {
                    busy = true
                    scope.launch {
                        try {
                            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read selected file.")
                            val mime = context.contentResolver.getType(uri) ?: error("Unknown attachment type.")
                            val type = when { mime == "image/gif" -> "gif"; mime.startsWith("image/") -> "image"; mime.startsWith("video/") -> "video"; mime.startsWith("audio/") -> "audio"; else -> error("Choose an image, video or audio file.") }
                            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
                            val sent = repository.sendAttachment(conversation.id, bytes, name, mime, type)
                            messages = messages + sent
                            conversations = repository.conversations()
                        } catch (exception: Exception) { error = exception.message ?: "Attachment could not be sent." }
                        finally { busy = false }
                    }
                }
            },
            onSend = {
                val text = composer.trim()
                if (text.isNotEmpty() && !busy && !waitingForReply) {
                    busy = true
                    scope.launch {
                        try {
                            val sent = repository.send(conversation.id, text)
                            messages = messages + sent
                            composer = ""
                            conversations = repository.conversations()
                        } catch (exception: Exception) {
                            error = exception.message ?: "Message could not be sent."
                        } finally { busy = false }
                    }
                }
            },
            onAccept = {
                scope.launch {
                    busy = true
                    runCatching { repository.decide(conversation.id, true) }
                        .onSuccess {
                            selected = conversation.copy(status = "accepted")
                            infoMessage = "Request accepted."
                            messages = repository.messages(conversation.id)
                            conversations = repository.conversations()
                        }
                        .onFailure { error = it.message ?: "Could not accept request." }
                    busy = false
                }
            },
            onDeleteRequest = {
                scope.launch {
                    busy = true
                    runCatching { repository.decide(conversation.id, false) }
                        .onSuccess { selected = null; reload() }
                        .onFailure { error = it.message ?: "Could not delete request." }
                    busy = false
                }
            },
            onPin = {
                scope.launch {
                    runCatching { repository.setSetting(conversation.id, "is_pinned", !conversation.pinned) }
                        .onSuccess { selected = conversation.copy(pinned = !conversation.pinned); reload() }
                        .onFailure { error = it.message ?: "Could not update pin." }
                }
            },
            onMute = {
                scope.launch {
                    runCatching { repository.setSetting(conversation.id, "is_muted", !conversation.muted) }
                        .onSuccess { selected = conversation.copy(muted = !conversation.muted); reload() }
                        .onFailure { error = it.message ?: "Could not update mute setting." }
                }
            },
            onDeleteConversation = {
                scope.launch {
                    runCatching { repository.setSetting(conversation.id, "is_hidden", true) }
                        .onSuccess { selected = null; reload() }
                        .onFailure { error = it.message ?: "Could not delete conversation." }
                }
            },
            onReport = { reportTarget = conversation },
            onDeleteMessage = { message ->
                scope.launch {
                    runCatching { repository.deleteMessage(message.id) }
                        .onSuccess { messages = messages.filterNot { it.id == message.id } }
                        .onFailure { error = it.message ?: "Could not delete message." }
                }
            }
        )
        if (reportTarget != null) {
            AlertDialog(
                onDismissRequest = { reportTarget = null; reportReason = "" },
                title = { Text("Report conversation") },
                text = {
                    OutlinedTextField(
                        value = reportReason, onValueChange = { reportReason = it },
                        label = { Text("Why are you reporting this account?") },
                        minLines = 2
                    )
                },
                confirmButton = {
                    TextButton(enabled = reportReason.trim().length >= 3, onClick = {
                        val target = reportTarget!!
                        scope.launch {
                            runCatching { repository.report(target.id, target.otherProfile.id, reportReason) }
                                .onSuccess { infoMessage = "Report submitted."; reportTarget = null; reportReason = "" }
                                .onFailure { error = it.message ?: "Report failed." }
                        }
                    }) { Text("Submit report") }
                },
                dismissButton = { TextButton(onClick = { reportTarget = null }) { Text("Cancel") } }
            )
        }
        infoMessage?.let { message ->
            AlertDialog(onDismissRequest = { infoMessage = null }, confirmButton = {
                TextButton(onClick = { infoMessage = null }) { Text("OK") }
            }, text = { Text(message) })
        }
        return
    }

    if (showNewMessage) {
        Column(
            Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showNewMessage = false; creatorQuery = ""; groupMode = false; selectedGroupMembers = emptySet() }) { Text("Cancel") }
                Text("New message", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(onClick = { groupMode = !groupMode; selectedGroupMembers = emptySet() }) { Text(if (groupMode) "Direct" else "Group") }
            }
            if (groupMode) {
                OutlinedTextField(value = groupName, onValueChange = { groupName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Group name") })
                Text(selectedGroupMembers.size.toString() + " other members selected (up to 49)", color = InboxMuted)
                Button(enabled = groupName.isNotBlank() && selectedGroupMembers.isNotEmpty() && selectedGroupMembers.size <= 49 && !busy, onClick = {
                    scope.launch {
                        busy = true
                        runCatching { repository.createGroup(groupName, selectedGroupMembers.toList()) }
                            .onSuccess { id ->
                                reload()
                                val group = conversations.firstOrNull { it.id == id }
                                if (group != null) openConversation(group)
                                showNewMessage = false; groupMode = false; groupName = ""; selectedGroupMembers = emptySet()
                            }
                            .onFailure { error = it.message ?: "Could not create group." }
                        busy = false
                    }
                }) { Text("Create group") }
            }
            OutlinedTextField(
                value = creatorQuery, onValueChange = { creatorQuery = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Search creators") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(creatorResults, key = { it.id }) { profile ->
                    CreatorRow(profile = profile, subtitle = if (groupMode && profile.id in selectedGroupMembers) "Selected · @" + profile.username else "@" + profile.username, action = if (groupMode) if (profile.id in selectedGroupMembers) "Remove" else "Add" else "Message") {
                        if (groupMode) {
                            selectedGroupMembers = if (profile.id in selectedGroupMembers) selectedGroupMembers - profile.id else selectedGroupMembers + profile.id
                        } else scope.launch {
                            busy = true
                            runCatching { repository.start(profile.id) }
                                .onSuccess { id ->
                                    val conversation = repository.conversations().firstOrNull { it.id == id }
                                    if (conversation != null) openConversation(conversation)
                                    else {
                                        showNewMessage = false
                                        creatorQuery = ""
                                        reload()
                                    }
                                    showNewMessage = false
                                }
                                .onFailure { error = it.message ?: "Could not start conversation." }
                            busy = false
                        }
                    }
                }
            }
            if (busy) CircularProgressIndicator()
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        return
    }

    MaterialTheme(colorScheme = SephLoopColors.colorScheme()) {
        var inboxFilter by remember { mutableStateOf("Main") }
        var menuExpanded by remember { mutableStateOf(false) }
        val requests = conversations.filter { it.status == "pending" && it.requestedBy != currentUserId }
        val chats = conversations.filter { it.status == "accepted" || (it.status == "pending" && it.requestedBy == currentUserId) }
            .filter { search.isBlank() || it.otherProfile.username.contains(search, true) || (it.otherProfile.displayName ?: "").contains(search, true) }
            .sortedWith(compareByDescending<DmConversation> { it.pinned }.thenByDescending { it.latestAt ?: "" })
        val follows = notifications.filter { it.kind == "follow" }
        val activity = notifications.filter { it.kind != "follow" }
        val unreadFollows = follows.count { it.readAt == null }
        val unreadActivity = activity.count { it.readAt == null } + liveNotifications.count { it.readAt == null }
        val recentPeople = conversations.map { it.otherProfile }.distinctBy { it.id }
        val storyPeople = stories.distinctBy { it.userId }.map { it.creator }
        val people = storyPeople.ifEmpty { recentPeople }.filterNot { it.id == currentUserId }
        val shownChats = when (inboxFilter) {
            "Requests" -> requests
            "Unread" -> chats.filter { it.unreadCount > 0 }
            else -> chats
        }
        Column(Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush)) {
            Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = { showNewMessage = true }, modifier = Modifier.align(Alignment.CenterStart).size(40.dp)) {
                    Icon(Icons.Outlined.PersonAddAlt1, "Find people or start a message", tint = SephLoopColors.SephWhite, modifier = Modifier.size(24.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Inbox", style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp), fontWeight = FontWeight.Bold, color = SephLoopColors.SephWhite)
                    if (currentUserId != null && networkOnline) {
                        Box(Modifier.size(8.dp).background(Color(0xFF20C76A), CircleShape))
                    }
                }
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showSearch = !showSearch; search = "" }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Outlined.Search, "Search inbox", tint = SephLoopColors.SephWhite, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(18.dp))
                    Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Outlined.MoreHoriz, "Inbox menu", tint = SephLoopColors.SephWhite, modifier = Modifier.size(24.dp))
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(text = { Text("New message") }, onClick = { menuExpanded = false; showNewMessage = true })
                            if (notifications.any { it.readAt == null } || liveNotifications.any { it.readAt == null }) {
                                DropdownMenuItem(text = { Text("Mark all activity read") }, onClick = {
                                    menuExpanded = false
                                    scope.launch {
                                        runCatching { notificationRepository.markAllRead(); liveNotificationRepository.markAllRead() }
                                            .onSuccess {
                                                val now = Instant.now().toString()
                                                notifications = notifications.map { if (it.readAt == null) it.copy(readAt = now) else it }
                                                liveNotifications = liveNotifications.map { if (it.readAt == null) it.copy(readAt = now) else it }
                                                currentUserId?.let { OfflineCache.saveNotifications(it, notifications) }
                                            }.onFailure { error = it.message ?: "Could not mark activity read." }
                                    }
                                })
                            }
                            if (moderatorAccess) DropdownMenuItem(text = { Text("Moderation") }, onClick = {
                                menuExpanded = false; section = "Moderation"
                                scope.launch { runCatching { moderationReports = repository.moderationReports() }.onFailure { error = it.message } }
                            })
                            if (moderatorAccess) DropdownMenuItem(text = { Text("Publish system notice") }, onClick = {
                                menuExpanded = false
                                showSystemNoticeDialog = true
                            })
                        }
                    }
                }
            }
            PullToRefreshBox(
                isRefreshing = loading,
                onRefresh = { scope.launch { reload() } },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 94.dp)) {
                if (showSearch) item(key = "search") {
                    OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        singleLine = true, placeholder = { Text("Search messages and people") })
                }
                item(key = "stories") {
                    LazyRow(Modifier.fillMaxWidth().padding(top = 10.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        item(key = "my-profile") {
                            Column(Modifier.width(72.dp).clickable { storyPicker.launch(arrayOf("image/*", "video/mp4", "video/webm")) },
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(64.dp)) {
                                    Avatar(myProfile?.avatarUrl, myProfile?.username ?: "You", 64)
                                    Box(
                                        Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp)
                                            .size(20.dp).background(SephLoopColors.SephGradient, CircleShape)
                                            .border(2.dp, Color.White, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("+", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text("Create", color = SephLoopColors.SephWhite, fontSize = 12.sp,
                                    modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                        items(people, key = { "person-" + it.id }) { person ->
                            val personStories = stories.filter { it.userId == person.id }
                            val story = personStories.firstOrNull { !it.isSeen } ?: personStories.firstOrNull()
                            val hasUnseen = personStories.any { !it.isSeen }
                            Column(Modifier.width(72.dp).clickable { if (story != null) storySelected = story else onCreatorSelected(person) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.size(64.dp).border(
                                        if (hasUnseen) androidx.compose.foundation.BorderStroke(2.5.dp, SephLoopColors.SephGradient)
                                        else androidx.compose.foundation.BorderStroke(1.dp, InboxMuted),
                                        CircleShape
                                    ).padding(if (hasUnseen) 3.dp else 2.dp)
                                ) {
                                    Avatar(person.avatarUrl, person.username, 56)
                                    if (person.id in onlineUserIds) {
                                        Box(Modifier.align(Alignment.BottomEnd).size(12.dp)
                                            .background(Color(0xFF20C76A), CircleShape)
                                            .border(2.dp, MaterialTheme.colorScheme.background, CircleShape))
                                    }
                                }
                                Text(person.displayName?.takeIf { it.isNotBlank() } ?: person.username, color = SephLoopColors.SephWhite,
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                }
                item(key = "filters") {
                    LazyRow(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp), contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        items(listOf("Main", "Requests", "Unread"), key = { it }) { filter ->
                            val chosen = inboxFilter == filter
                            Surface(Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).clickable { inboxFilter = filter; section = "Messages" },
                                shape = RoundedCornerShape(17.dp), color = if (chosen) when (SephLoopColors.currentTheme()) { SephLoopColors.PEARL -> Color.White.copy(alpha = 0.76f); SephLoopColors.ZAMBEZI -> Color(0xFFE6F3E2); else -> Color(0xFFEFE6FF) } else InboxCard,
                                border = if (chosen) null else androidx.compose.foundation.BorderStroke(0.5.dp, SephLoopColors.Divider)) {
                                Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                    Text(filter, fontSize = 14.sp, color = if (chosen) SephLoopColors.SephPurple else InboxMuted,
                                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
                if (loading) item(key = "loading") {
                    Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else if (section == "Moderation" && moderatorAccess) {
                    items(moderationReports, key = { "report-" + it.id }) { report ->
                        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), colors = CardDefaults.cardColors(containerColor = InboxCard)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text("Direct-message report · " + report.status.uppercase(), fontWeight = FontWeight.SemiBold)
                                Text(report.reason, color = SephLoopColors.SephWhite)
                                Text("Reported account: " + report.reportedUserId, color = InboxMuted, style = MaterialTheme.typography.labelSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { scope.launch { runCatching { repository.decideReport(report.id, "reviewing") }.onSuccess { moderationReports = repository.moderationReports() } } }) { Text("Review") }
                                    TextButton(onClick = { scope.launch { runCatching { repository.decideReport(report.id, "resolved") }.onSuccess { moderationReports = repository.moderationReports() } } }) { Text("Resolve") }
                                    TextButton(onClick = { scope.launch { runCatching { repository.decideReport(report.id, "dismissed") }.onSuccess { moderationReports = repository.moderationReports() } } }) { Text("Dismiss") }
                                }
                            }
                        }
                    }
                } else if (section == "System notifications") {
                    items(systemNotifications, key = { "system-" + it.id }) { notice ->
                        InboxSummaryRow(
                            notice.title, notice.body, Icons.Outlined.MailOutline,
                            InboxMuted, 0, inboxRelativeTime(notice.createdAt),
                            unreadDot = !notice.isRead, iconTint = SephLoopColors.SephWhite,
                            onClick = {
                                if (!notice.isRead) scope.launch {
                                    runCatching { systemNotificationRepository.markRead(notice.id) }
                                        .onSuccess {
                                            systemNotifications = systemNotifications.map {
                                                if (it.id == notice.id) it.copy(isRead = true) else it
                                            }
                                        }.onFailure { error = it.message ?: "Could not mark notice read." }
                                }
                            }
                        )
                    }
                    if (systemNotifications.isEmpty()) item {
                        EmptyInbox("No system notifications", "Important SephLoop announcements will appear here.")
                    }
                } else if (section == "Activity") {
                    item(key = "activity-filters") {
                        LazyRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("All", "Likes", "Comments", "Followers", "Replies", "LIVE")) { filter ->
                                FilterChip(selected = activityFilter == filter, onClick = { activityFilter = filter },
                                    label = { Text(filter, style = MaterialTheme.typography.labelSmall) })
                            }
                        }
                    }
                    if (activityFilter == "All" || activityFilter == "LIVE") items(liveNotifications, key = { "live-" + it.id }) { live ->
                        val liveText = when (live.kind) {
                            "creator_live" -> "started a LIVE stream"
                            "guest_request" -> "requested to join your LIVE"
                            "guest_approved" -> "approved your guest request"
                            "guest_rejected" -> "declined your guest request"
                            else -> "sent you a LIVE update"
                        }
                        InboxSummaryRow("LIVE activity", liveText, Icons.Outlined.Notifications, SephLoopColors.SephPink,
                            if (live.readAt == null) 1 else 0, inboxRelativeTime(live.createdAt),
                            onClick = { onOpenLive(live.streamId) })
                    }
                    items(notifications.filter { when (activityFilter) { "Followers" -> it.kind == "follow"; "Likes" -> it.kind == "like"; "Comments" -> it.kind == "comment"; "Replies" -> it.kind == "reply"; "LIVE" -> false; else -> true } }, key = { "activity-" + it.id }) { item ->
                        val actor = item.actorDisplayName?.takeIf { it.isNotBlank() } ?: item.actorUsername?.let { "@$it" } ?: "Someone"
                        val action = when (item.kind) { "follow" -> "started following you"; "like" -> "liked your video"; "reply" -> "replied to your comment"; else -> "commented on your video" }
                        InboxSummaryRow(actor, action, if (item.kind == "follow") Icons.Outlined.PersonAddAlt1 else if (item.kind == "like") Icons.Outlined.Favorite else Icons.Outlined.ChatBubbleOutline,
                            SephLoopColors.SephPink, if (item.readAt == null) 1 else 0, inboxRelativeTime(item.createdAt), onClick = {
                                scope.launch { runCatching { notificationRepository.markRead(item.id) }.onSuccess {
                                    notifications = notifications.map { n -> if (n.id == item.id) n.copy(readAt = Instant.now().toString()) else n }
                                    currentUserId?.let { OfflineCache.saveNotifications(it, notifications) }
                                } }
                            })
                    }
                    if (notifications.isEmpty() && liveNotifications.isEmpty()) item { EmptyInbox("No activity yet", "Likes, comments, replies and new followers will show here.") }
                } else {
                    if (inboxFilter == "Main" && follows.isNotEmpty()) item(key = "followers-row") {
                        val newest = follows.first()
                        InboxSummaryRow("New Followers",
                            (newest.actorDisplayName?.takeIf { it.isNotBlank() } ?: newest.actorUsername?.let { "@$it" } ?: "Someone") + " started following you.",
                            Icons.Outlined.PersonAddAlt1, Color(0xFF2E9BFF), unreadFollows, inboxRelativeTime(newest.createdAt),
                            onClick = { section = "Activity"; activityFilter = "Followers" })
                    }
                    if (inboxFilter == "Main" && (activity.isNotEmpty() || liveNotifications.isNotEmpty())) item(key = "activity-row") {
                        val newest = activity.firstOrNull()
                        val actor = newest?.actorDisplayName?.takeIf { it.isNotBlank() } ?: newest?.actorUsername?.let { "@$it" } ?: "Someone"
                        val action = when (newest?.kind) { "like" -> "liked your video"; "reply" -> "replied to your comment"; "comment" -> "commented on your video"; else -> if (liveNotifications.isNotEmpty()) "sent you a LIVE update" else "interacted with your content" }
                        InboxSummaryRow("Activity", if (newest == null) "New LIVE activity" else "$actor $action", Icons.Outlined.Notifications, Color(0xFFFF2E88), unreadActivity,
                            inboxRelativeTime(newest?.createdAt), onClick = { section = "Activity"; activityFilter = "All" })
                    }
                    if (inboxFilter == "Main" && systemNotifications.isNotEmpty()) item(key = "system-notifications-row") {
                        val latest = systemNotifications.first()
                        InboxSummaryRow(
                            "System notifications", latest.title + ": " + latest.body,
                            Icons.Outlined.MailOutline, InboxMuted,
                            0, inboxRelativeTime(latest.createdAt),
                            unreadDot = systemNotifications.any { !it.isRead },
                            iconTint = SephLoopColors.SephWhite,
                            onClick = { section = "System notifications" }
                        )
                    }
                    if (inboxFilter == "Main" && requests.isNotEmpty()) item(key = "requests-row") {
                        InboxSummaryRow("Message requests", requests.size.toString() + " waiting for your response", Icons.Outlined.MailOutline,
                            SephLoopColors.SephPurple, requests.size, "", onClick = { inboxFilter = "Requests" })
                    }
                    if (shownChats.isEmpty() && (inboxFilter != "Main" || (chats.isEmpty() && requests.isEmpty() && follows.isEmpty() && activity.isEmpty() && liveNotifications.isEmpty() && systemNotifications.isEmpty()))) item(key = "empty") {
                        EmptyInbox(if (inboxFilter == "Unread") "No unread messages" else if (inboxFilter == "Requests") "No message requests" else "Your messages will appear here",
                            if (inboxFilter == "Main") "Start a conversation with a creator you follow or send a message request." else "There is nothing here right now.")
                    }
                    items(shownChats, key = { "chat-" + it.id }) { conversation ->
                        ConversationRow(conversation, currentUserId ?: "", isOnline = conversation.otherProfile.id in onlineUserIds,
                            onClick = { scope.launch { openConversation(conversation) } })
                    }
                    error?.let { message -> item(key = "error") { Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) } }
                }
                }
            }
        }
    }


    storySelected?.let { story ->
        InboxStoryViewer(story = story, onDismiss = { storySelected = null }, onCreatorSelected = {
            onCreatorSelected(story.creator)
            storySelected = null
        }, onViewed = { storyId ->
            scope.launch {
                repository.markStoryViewed(storyId)
                stories = stories.map { if (it.id == storyId) it.copy(isSeen = true) else it }
            }
        })
    }
    infoMessage?.let { message ->
        AlertDialog(onDismissRequest = { infoMessage = null }, confirmButton = {
            TextButton(onClick = { infoMessage = null }) { Text("OK") }
        }, text = { Text(message) })
    }
    if (showSystemNoticeDialog) {
        AlertDialog(
            onDismissRequest = { showSystemNoticeDialog = false },
            title = { Text("Publish system notice") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = systemNoticeTitle, onValueChange = { systemNoticeTitle = it },
                        label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = systemNoticeBody, onValueChange = { systemNoticeBody = it },
                        label = { Text("Message") }, minLines = 3)
                    Text("This notice will be visible to all SephLoop users.", color = InboxMuted,
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = systemNoticeTitle.isNotBlank() && systemNoticeBody.isNotBlank() && !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            runCatching { systemNotificationRepository.publish(systemNoticeTitle, systemNoticeBody) }
                                .onSuccess {
                                    showSystemNoticeDialog = false
                                    systemNoticeTitle = ""; systemNoticeBody = ""
                                    reload()
                                    infoMessage = "System notice published."
                                }.onFailure { error = it.message ?: "Could not publish system notice." }
                            busy = false
                        }
                    }) { Text("Publish") }
            },
            dismissButton = { TextButton(onClick = { showSystemNoticeDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun DirectChatScreen(
    conversation: DmConversation,
    messages: List<DmMessage>,
    currentUserId: String,
    composer: String,
    onComposerChange: (String) -> Unit,
    onBack: () -> Unit,
    onSend: () -> Unit,
    onSendAttachment: (Uri) -> Unit,
    onSendSticker: (String) -> Unit,
    onSendGif: (DmGif) -> Unit,
    onSendVoiceNote: (File) -> Unit,
    onAccept: () -> Unit,
    onDeleteRequest: () -> Unit,
    onPin: () -> Unit,
    onMute: () -> Unit,
    onDeleteConversation: () -> Unit,
    onReport: () -> Unit,
    onDeleteMessage: (DmMessage) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val messageImageLoader = remember { ImageLoader.Builder(context).components { add(GifDecoder.Factory()) }.build() }
    var audioRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var voiceFile by remember { mutableStateOf<File?>(null) }
    var recordingVoice by remember { mutableStateOf(false) }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runCatching {
            val file = File(context.cacheDir, "voice-" + System.currentTimeMillis() + ".m4a")
            val recorder = MediaRecorder().apply { setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC); setOutputFile(file.absolutePath); prepare(); start() }
            voiceFile = file; audioRecorder = recorder; recordingVoice = true
        }
    }
    fun startVoiceRecording() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runCatching {
                val file = File(context.cacheDir, "voice-" + System.currentTimeMillis() + ".m4a")
                val recorder = MediaRecorder().apply { setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC); setOutputFile(file.absolutePath); prepare(); start() }
                voiceFile = file; audioRecorder = recorder; recordingVoice = true
            }
        } else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun stopVoiceRecording() {
        val file = voiceFile
        runCatching { audioRecorder?.stop() }
        audioRecorder?.release(); audioRecorder = null; recordingVoice = false
        if (file != null && file.exists() && file.length() > 0) onSendVoiceNote(file)
    }
    DisposableEffect(Unit) { onDispose { runCatching { audioRecorder?.stop() }; audioRecorder?.release() } }
    var menu by remember { mutableStateOf(false) }
    var messageMenuId by remember { mutableStateOf<String?>(null) }
    var showGifPicker by remember { mutableStateOf(false) }
    var gifQuery by remember { mutableStateOf("") }
    var gifResults by remember { mutableStateOf<List<DmGif>>(emptyList()) }
    var gifError by remember { mutableStateOf<String?>(null) }
    val dmRepository = remember { DirectMessageRepository() }
    val chatScope = rememberCoroutineScope()
    var groupBusy by remember { mutableStateOf(false) }
    var groupError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(gifQuery, showGifPicker) {
        if (!showGifPicker) return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        runCatching { dmRepository.searchGifs(gifQuery) }
            .onSuccess { gifResults = it; gifError = null }
            .onFailure { gifResults = emptyList(); gifError = it.message }
    }

    var showGroupInfo by remember { mutableStateOf(false) }
    var groupNameInput by remember(conversation.id) { mutableStateOf(conversation.otherProfile.displayName ?: conversation.otherProfile.username) }
    var groupMembers by remember { mutableStateOf<List<DmGroupMember>>(emptyList()) }
    var groupAvatarUrl by remember { mutableStateOf<String?>(null) }
    val groupAvatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) chatScope.launch {
            groupBusy = true
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read image.")
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                dmRepository.uploadGroupAvatar(conversation.id, bytes, mime)
            }.onSuccess { groupAvatarUrl = it; groupError = "Group photo updated." }
                .onFailure { groupError = it.message ?: "Could not update group photo." }
            groupBusy = false
        }
    }
    var groupSearch by remember { mutableStateOf("") }
    var groupSearchResults by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var myGroupRole by remember { mutableStateOf("member") }
    LaunchedEffect(groupSearch, showGroupInfo) {
        val query = groupSearch.trim()
        if (!showGroupInfo || query.isBlank()) groupSearchResults = emptyList()
        else {
            kotlinx.coroutines.delay(250)
            runCatching { dmRepository.searchCreators(query) }.onSuccess { groupSearchResults = it }
                .onFailure { groupError = it.message }
        }
    }
    val pendingRequest = conversation.status == "pending" && conversation.requestedBy != currentUserId
    val waiting = conversation.status == "pending" && conversation.requestedBy == currentUserId

    if (showGifPicker) {
        AlertDialog(
            onDismissRequest = { showGifPicker = false },
            title = { Text("GIFs") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 500.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = gifQuery, onValueChange = { gifQuery = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search GIPHY") })
                    Text("Powered by GIPHY", color = InboxMuted, style = MaterialTheme.typography.labelSmall)
                    gifError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(gifResults, key = { it.id }) { gif ->
                            Row(Modifier.fillMaxWidth().clickable {
                                onSendGif(gif)
                                showGifPicker = false
                            }, verticalAlignment = Alignment.CenterVertically) {
                                AsyncImage(model = gif.previewUrl, contentDescription = gif.title,
                                    modifier = Modifier.width(116.dp).height(82.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
                                Text(gif.title.ifBlank { "Send GIF" }, modifier = Modifier.weight(1f).padding(start = 10.dp), maxLines = 2)
                                TextButton(onClick = { onSendGif(gif); showGifPicker = false }) { Text("Send") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showGifPicker = false }) { Text("Close") } }
        )
    }
    if (showGroupInfo && conversation.isGroup) {
        AlertDialog(
            onDismissRequest = { showGroupInfo = false; groupError = null; groupSearch = "" },
            title = { Text("Group information") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Avatar(groupAvatarUrl, groupNameInput, 76)
                    if (myGroupRole == "owner" || myGroupRole == "admin") {
                        OutlinedButton(enabled = !groupBusy, onClick = { groupAvatarPicker.launch("image/*") }) { Text("Change group photo") }
                        OutlinedTextField(
                            value = groupNameInput,
                            onValueChange = { groupNameInput = it.take(60) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Group name") }
                        )
                        Button(
                            enabled = groupNameInput.isNotBlank() && !groupBusy,
                            onClick = {
                                chatScope.launch {
                                    groupBusy = true
                                    runCatching { dmRepository.renameGroup(conversation.id, groupNameInput.trim()) }
                                        .onSuccess { groupError = "Group name updated." }
                                        .onFailure { groupError = it.message ?: "Could not rename group." }
                                    groupBusy = false
                                }
                            }
                        ) { Text("Save group name") }
                        OutlinedTextField(
                            value = groupSearch, onValueChange = { groupSearch = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Add members") }
                        )
                        groupSearchResults.filterNot { candidate -> groupMembers.any { it.userId == candidate.id } }.forEach { candidate ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("@${candidate.username}", modifier = Modifier.weight(1f))
                                TextButton(enabled = !groupBusy && groupMembers.size < 50, onClick = {
                                    chatScope.launch {
                                        groupBusy = true
                                        runCatching { dmRepository.addGroupMember(conversation.id, candidate.id) }
                                            .onSuccess {
                                                groupSearch = ""
                                                runCatching { dmRepository.groupDetails(conversation.id) }.onSuccess { (_, avatar, members) -> groupAvatarUrl = avatar; groupMembers = members }
                                            }.onFailure { groupError = it.message ?: "Could not add member." }
                                        groupBusy = false
                                    }
                                }) { Text("Add") }
                            }
                        }
                    }
                    Text("Members (${groupMembers.size}/50)", fontWeight = FontWeight.SemiBold)
                    groupMembers.forEach { member ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(member.profile.displayName ?: member.profile.username)
                                Text("@${member.profile.username} · ${member.role}", color = InboxMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            if ((myGroupRole == "owner" || myGroupRole == "admin") && member.userId != currentUserId && member.role != "owner") {
                                TextButton(enabled = !groupBusy, onClick = {
                                    chatScope.launch {
                                        groupBusy = true
                                        runCatching { dmRepository.removeGroupMember(conversation.id, member.userId) }
                                            .onSuccess { groupMembers = groupMembers.filterNot { it.userId == member.userId } }
                                            .onFailure { groupError = it.message ?: "Could not remove member." }
                                        groupBusy = false
                                    }
                                }) { Text("Remove") }
                            }
                        }
                    }
                    if (myGroupRole != "owner") {
                        TextButton(enabled = !groupBusy, onClick = {
                            chatScope.launch {
                                groupBusy = true
                                runCatching { dmRepository.removeGroupMember(conversation.id, currentUserId) }
                                    .onSuccess { showGroupInfo = false; onBack() }
                                    .onFailure { groupError = it.message ?: "Could not leave group." }
                                groupBusy = false
                            }
                        }) { Text("Leave group", color = MaterialTheme.colorScheme.error) }
                    }
                    if (groupBusy) CircularProgressIndicator()
                    groupError?.let { Text(it, color = if (it.contains("updated")) InboxAccent else MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = { showGroupInfo = false; groupError = null; groupSearch = "" }) { Text("Done") } }
        )
    }
    Column(Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, contentDescription = "Back") }
            Avatar(if (conversation.isGroup) groupAvatarUrl else conversation.otherProfile.avatarUrl, conversation.otherProfile.username, 42)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(conversation.otherProfile.displayName ?: conversation.otherProfile.username, fontWeight = FontWeight.SemiBold)
                Text(if (conversation.isGroup) "Group chat" else "@${conversation.otherProfile.username}", color = InboxMuted, style = MaterialTheme.typography.labelSmall)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "Conversation options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (conversation.pinned) "Unpin conversation" else "Pin conversation") }, onClick = { menu = false; onPin() })
                    DropdownMenuItem(text = { Text(if (conversation.muted) "Unmute notifications" else "Mute notifications") }, onClick = { menu = false; onMute() })
                    if (conversation.isGroup) DropdownMenuItem(text = { Text("Group information") }, onClick = {
                        menu = false
                        showGroupInfo = true
                        chatScope.launch {
                            groupBusy = true
                            runCatching { dmRepository.groupDetails(conversation.id) }.onSuccess { (name, avatar, members) ->
                                groupNameInput = name
                                groupAvatarUrl = avatar
                                groupMembers = members
                                myGroupRole = members.firstOrNull { it.userId == currentUserId }?.role ?: "member"
                            }.onFailure { groupError = it.message ?: "Could not load group details." }
                            groupBusy = false
                        }
                    })
                    if (!conversation.isGroup) DropdownMenuItem(text = { Text("Report account") }, onClick = { menu = false; onReport() })
                    DropdownMenuItem(text = { Text("Delete conversation") }, onClick = { menu = false; onDeleteConversation() })
                }
            }
        }
        HorizontalDivider(color = SephLoopColors.SephGrey.copy(alpha = 0.3f))
        if (pendingRequest) {
            Surface(color = SephLoopColors.SephDarkSoft, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Message request", fontWeight = FontWeight.Bold)
                    Text("Accept this request to continue chatting. If you don't know this person, you can delete or report it.",
                        color = InboxMuted, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onAccept) { Text("Accept") }
                        OutlinedButton(onClick = onDeleteRequest) { Text("Delete") }
                        TextButton(onClick = onReport) { Text("Report") }
                    }
                }
            }
        } else if (waiting) {
            Text("Message request sent. You can continue when they accept.",
                color = InboxMuted, modifier = Modifier.fillMaxWidth().padding(14.dp),
                style = MaterialTheme.typography.bodySmall)
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
            reverseLayout = false,
            verticalArrangement = Arrangement.spacedBy(9.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            items(messages, key = { it.id }) { message ->
                val mine = message.senderId == currentUserId
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Box {
                    Surface(
                        color = if (mine) SephLoopColors.SephPurple else SephLoopColors.SephDarkSoft,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.widthIn(max = 300.dp).combinedClickable(onClick = {}, onLongClick = { if (mine) messageMenuId = message.id })
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            if (message.mediaUrl != null) {
                                if (message.messageType == "image" || message.messageType == "gif" || message.messageType == "sticker") {
                                    AsyncImage(model = message.mediaUrl, imageLoader = messageImageLoader, contentDescription = message.mediaName ?: "Message attachment",
                                        modifier = Modifier.widthIn(max = 240.dp).heightIn(max = 300.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                                } else {
                                    DmMediaPlayer(
                                        url = message.mediaUrl,
                                        isVideo = message.messageType == "video",
                                        modifier = Modifier.widthIn(max = 280.dp)
                                    )
                                }
                            }
                            if (message.body.isNotBlank()) Text(message.body, color = SephLoopColors.SephWhite)
                            Text(message.createdAt.replace("T", " ").take(16),
                                color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.align(Alignment.End).padding(top = 4.dp))
                        }
                    }
                    DropdownMenu(expanded = messageMenuId == message.id, onDismissRequest = { messageMenuId = null }) {
                        DropdownMenuItem(text = { Text("Delete message") }, onClick = { messageMenuId = null; onDeleteMessage(message) })
                    }
                    }
                }
            }
        }
        if (!pendingRequest && !waiting) {
            var showStickers by remember { mutableStateOf(false) }
            val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) onSendAttachment(uri)
            }
            if (recordingVoice) Text("Recording voice note… tap ■ to send", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
            if (showStickers) {
                LazyRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(listOf("😂","❤️","🔥","👏","🥹","😍","🎉","🙏","💯","🤝","👀","🤣")) { sticker ->
                        TextButton(onClick = { onSendSticker(sticker); showStickers = false }) { Text(sticker, style = MaterialTheme.typography.headlineMedium) }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { attachmentPicker.launch("*/*") }) { Text("＋", color = InboxAccent, style = MaterialTheme.typography.headlineSmall) }
                IconButton(onClick = { if (recordingVoice) stopVoiceRecording() else startVoiceRecording() }) { Text(if (recordingVoice) "■" else "🎙", color = if (recordingVoice) MaterialTheme.colorScheme.error else InboxAccent) }
                IconButton(onClick = { showStickers = !showStickers }) { Text("☺", color = InboxAccent, style = MaterialTheme.typography.headlineSmall) }
                TextButton(onClick = { gifQuery = ""; showGifPicker = true }) { Text("GIF", color = InboxAccent) }
                OutlinedTextField(
                    value = composer, onValueChange = onComposerChange,
                    modifier = Modifier.weight(1f), placeholder = { Text("Message…") },
                    maxLines = 4, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() })
                )
                IconButton(onClick = onSend, enabled = composer.isNotBlank()) {
                    Text("➤", color = InboxAccent, style = MaterialTheme.typography.headlineSmall)
                }
            }
        }
    }
}

private fun inboxRelativeTime(timestamp: String?): String {
    if (timestamp.isNullOrBlank()) return ""
    val instant = runCatching { Instant.parse(timestamp) }.getOrNull()
        ?: return timestamp.substringAfter("T", timestamp).take(5)
    val seconds = java.time.Duration.between(instant, Instant.now()).seconds.coerceAtLeast(0)
    return when {
        seconds < 60 -> "now"
        seconds < 3600 -> (seconds / 60).toString() + "m"
        seconds < 86400 -> (seconds / 3600).toString() + "h"
        seconds < 604800 -> (seconds / 86400).toString() + "d"
        else -> (seconds / 604800).toString() + "w"
    }
}

@Composable
private fun InboxSummaryRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconColor: Color,
    unread: Int,
    time: String,
    unreadDot: Boolean = false,
    iconTint: Color = Color.White,
    onClick: () -> Unit
) {
    Row(Modifier.fillMaxWidth().height(72.dp).clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Surface(Modifier.size(52.dp), shape = CircleShape, color = iconColor) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(26.dp)) }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
            Text(title, color = SephLoopColors.SephWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(subtitle, color = InboxMuted, fontSize = 13.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        if (unread > 0) Surface(color = Color(0xFFFF2E55), shape = RoundedCornerShape(10.dp), modifier = Modifier.height(20.dp).defaultMinSize(minWidth = 20.dp)) {
            Box(Modifier.padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                Text(unread.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        } else if (unreadDot) {
            Box(Modifier.size(8.dp).background(Color(0xFFFF2E55), CircleShape))
        } else if (time.isNotBlank()) Text(time, color = InboxMuted, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ConversationRow(
    conversation: DmConversation,
    currentUserId: String,
    isOnline: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().height(72.dp).clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(52.dp)) {
            Avatar(conversation.otherProfile.avatarUrl, conversation.otherProfile.username, 52)
            if (isOnline) {
                Box(Modifier.align(Alignment.BottomEnd).size(12.dp)
                    .background(Color(0xFF20C76A), CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.background, CircleShape))
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(conversation.otherProfile.displayName ?: conversation.otherProfile.username,
                    color = SephLoopColors.SephWhite, fontSize = 15.sp,
                    fontWeight = if (conversation.unreadCount > 0) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (conversation.pinned) Icon(Icons.Outlined.PushPin, contentDescription = "Pinned", tint = InboxAccent, modifier = Modifier.size(12.dp))
                if (conversation.muted) Icon(Icons.Outlined.NotificationsOff, contentDescription = "Muted", tint = InboxMuted, modifier = Modifier.size(13.dp))
            }
            Text(
                conversation.latestBody?.let { if (conversation.latestSenderId == currentUserId) "You: $it" else it }
                    ?: "Start a conversation",
                color = if (conversation.unreadCount > 0) SephLoopColors.SephWhite else InboxMuted,
                fontSize = 13.sp, fontWeight = if (conversation.unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        if (conversation.unreadCount > 0) {
            Surface(color = Color(0xFFFF2E55), shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(20.dp).defaultMinSize(minWidth = 20.dp)) {
                Box(Modifier.padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                    Text(conversation.unreadCount.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Text(inboxRelativeTime(conversation.latestAt),
                color = InboxMuted, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun CreatorRow(profile: Profile, subtitle: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(InboxCard)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(profile.avatarUrl, profile.username, 46)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(profile.displayName ?: profile.username, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = InboxMuted, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun Avatar(url: String?, label: String, size: Int) {
    if (!url.isNullOrBlank()) {
        AsyncImage(model = url, contentDescription = label,
            modifier = Modifier.size(size.dp).clip(CircleShape), contentScale = ContentScale.Crop)
    } else {
        Surface(modifier = Modifier.size(size.dp), shape = CircleShape, color = SephLoopColors.SephDarkSoft) {
            Box(contentAlignment = Alignment.Center) {
                Text(label.take(1).uppercase(), color = SephLoopColors.SephWhite, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun EmptyInbox(title: String, subtitle: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 24.dp, start = 32.dp, end = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(Modifier.size(80.dp), shape = CircleShape, color = SephLoopColors.SephPurple.copy(alpha = 0.12f)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.MailOutline, contentDescription = null, tint = SephLoopColors.SephPurple, modifier = Modifier.size(48.dp))
            }
        }
        Text(title, color = SephLoopColors.SephWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(subtitle, color = InboxMuted, fontSize = 14.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}


@Composable
private fun DmMediaPlayer(url: String, isVideo: Boolean, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = false
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .height(if (isVideo) 210.dp else 58.dp)
            .clip(RoundedCornerShape(12.dp)),
        factory = { viewContext ->
            PlayerView(viewContext).apply {
                this.player = player
                useController = true
                controllerAutoShow = true
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                if (!isVideo) {
                    useArtwork = false
                    setShowSubtitleButton(false)
                }
            }
        },
        update = { it.player = player }
    )
}
