package com.sephloop.app.inbox
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.auth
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.PersonAddAlt1
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.NotificationsOff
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
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.compose.AsyncImage
import com.sephloop.app.data.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import io.github.jan.supabase.realtime.PostgresAction
import java.time.Instant

private val InboxBg get() = SephLoopColors.Black
private val InboxCard get() = SephLoopColors.DarkSurface
private val InboxAccent get() = SephLoopColors.Primary
private val InboxMuted get() = SephLoopColors.SephGrey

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
    val scope = rememberCoroutineScope()
    val networkOnline by NetworkStatus.online.collectAsState()
    var currentUserId by remember { mutableStateOf<String?>(null) }
    var conversations by remember { mutableStateOf<List<DmConversation>>(emptyList()) }
    LaunchedEffect(conversations) { onUnreadCountChanged(conversations.sumOf { it.unreadCount }) }
    var stories by remember { mutableStateOf<List<InboxStory>>(emptyList()) }
    var notifications by remember { mutableStateOf<List<SocialNotification>>(emptyList()) }
    var liveNotifications by remember { mutableStateOf<List<LiveActivityNotification>>(emptyList()) }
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
        moderatorAccess = runCatching { repository.canModerate() }.getOrDefault(false)
        reload()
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
    Column(Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Inbox", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { scope.launch { reload() } }) { Icon(Icons.Outlined.Refresh, "Refresh inbox", tint = SephLoopColors.SephWhite) }
                IconButton(onClick = { showSearch = !showSearch; search = "" }) { Icon(Icons.Outlined.Search, "Search conversations", tint = SephLoopColors.SephWhite) }
                IconButton(onClick = { showNewMessage = true }) { Icon(Icons.Outlined.Add, "New message", tint = InboxAccent) }
            }
        }
        if (showSearch) {
            OutlinedTextField(
                value = search, onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = SephLoopColors.SephWhite,
                    unfocusedTextColor = SephLoopColors.SephWhite,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = SephLoopColors.DarkSurface,
                    unfocusedContainerColor = SephLoopColors.DarkSurface
                ),
                label = { Text("Search conversations") }
            )
        }
        if (stories.isNotEmpty()) {
            Text("Stories", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(stories.distinctBy { it.userId }, key = { it.userId }) { story ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(66.dp).clickable { storySelected = story }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Surface(
                                modifier = Modifier.size(58.dp),
                                shape = CircleShape,
                                color = Color.Transparent,
                                border = androidx.compose.foundation.BorderStroke(2.dp, InboxAccent)
                            ) {
                                Box(Modifier.padding(3.dp)) {
                                    Avatar(story.creator.avatarUrl, story.creator.username, 52)
                                }
                            }
                        }
                        Text(story.creator.username, maxLines = 1, style = MaterialTheme.typography.labelSmall,
                            color = SephLoopColors.SephDark)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            (listOf("Messages", "Activity") + if (moderatorAccess) listOf("Moderation") else emptyList()).forEach { item ->
                Column(Modifier.clickable { section = item }.padding(vertical = 10.dp)) {
                    Text(item, color = if (section == item) SephLoopColors.SephDark else InboxMuted,
                        fontWeight = if (section == item) FontWeight.Bold else FontWeight.Normal)
                    if (section == item) Spacer(Modifier.padding(top = 5.dp).fillMaxWidth(0.6f).height(2.dp).background(InboxAccent))
                }
            }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { scope.launch { reload() } }) { Text("Try again") }
        }
        if (loading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (section == "Messages") {
            val requests = conversations.filter { it.status == "pending" && it.requestedBy != currentUserId }
            val chats = conversations.filter { it.status == "accepted" || (it.status == "pending" && it.requestedBy == currentUserId) }
                .filter { search.isBlank() || it.otherProfile.username.contains(search, true) ||
                    (it.otherProfile.displayName ?: "").contains(search, true) }
                .sortedWith(compareByDescending<DmConversation> { it.pinned }.thenByDescending { it.latestAt ?: "" })
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 94.dp)) {
                if (requests.isNotEmpty()) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(InboxCard).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.MailOutline, contentDescription = null, tint = InboxAccent, modifier = Modifier.size(24.dp))
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("Message requests", fontWeight = FontWeight.SemiBold)
                                Text("${requests.size} waiting for your response", color = InboxMuted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    items(requests, key = { "request-" + it.id }) { request ->
                        ConversationRow(
                            conversation = request,
                            currentUserId = currentUserId ?: "",
                            onClick = { scope.launch { openConversation(request) } }
                        )
                    }
                }
                items(chats, key = { it.id }) { conversation ->
                    ConversationRow(
                        conversation = conversation,
                        currentUserId = currentUserId ?: "",
                        onClick = { scope.launch { openConversation(conversation) } }
                    )
                }
                if (chats.isEmpty() && requests.isEmpty()) {
                    item {
                        EmptyInbox(
                            title = "Your messages will appear here",
                            subtitle = "Start a conversation with a creator you follow or send a message request."
                        )
                    }
                }
            }
        } else if (section == "Moderation" && moderatorAccess) {
            LaunchedEffect(section) {
                runCatching { repository.moderationReports() }.onSuccess { moderationReports = it }
                    .onFailure { error = it.message ?: "Could not load moderation queue." }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 94.dp)) {
                items(moderationReports, key = { it.id }) { report ->
                    Card(colors = CardDefaults.cardColors(containerColor = InboxCard)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("Direct-message report · " + report.status.uppercase(), fontWeight = FontWeight.SemiBold)
                            Text(report.reason, color = SephLoopColors.SephDark)
                            Text("Reported account: " + report.reportedUserId, color = InboxMuted, style = MaterialTheme.typography.labelSmall)
                            Text(report.createdAt.replace("T", " ").take(16), color = InboxMuted, style = MaterialTheme.typography.labelSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { scope.launch { runCatching { repository.decideReport(report.id, "reviewing") }.onSuccess { moderationReports = repository.moderationReports() }.onFailure { error = it.message } } }) { Text("Review") }
                                TextButton(onClick = { scope.launch { runCatching { repository.decideReport(report.id, "resolved") }.onSuccess { moderationReports = repository.moderationReports() }.onFailure { error = it.message } } }) { Text("Resolve") }
                                TextButton(onClick = { scope.launch { runCatching { repository.decideReport(report.id, "dismissed") }.onSuccess { moderationReports = repository.moderationReports() }.onFailure { error = it.message } } }) { Text("Dismiss") }
                            }
                        }
                    }
                }
                if (moderationReports.isEmpty()) item { EmptyInbox("No reports", "There are no direct-message reports to review.") }
            }
        } else {
            val filtered = if (activityFilter == "LIVE") emptyList() else notifications.filter { notification ->
                when (activityFilter) {
                    "Likes" -> notification.kind == "like"
                    "Comments" -> notification.kind == "comment" || notification.kind == "reply"
                    "Followers" -> notification.kind == "follow"
                    "Replies" -> notification.kind == "reply"
                    else -> true
                }
            }
            val filteredLive = if (activityFilter == "All" || activityFilter == "LIVE") liveNotifications else emptyList()
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("All", "Likes", "Comments", "Followers", "Replies", "LIVE")) { filter ->
                    FilterChip(
                        selected = activityFilter == filter,
                        onClick = { activityFilter = filter },
                        label = { Text(filter, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    enabled = notifications.any { it.readAt == null } || liveNotifications.any { it.readAt == null },
                    onClick = {
                        scope.launch {
                            runCatching {
                                notificationRepository.markAllRead()
                                liveNotificationRepository.markAllRead()
                            }
                                .onSuccess {
                                    val now = Instant.now().toString()
                                    notifications = notifications.map { if (it.readAt == null) it.copy(readAt = now) else it }
                                    currentUserId?.let { OfflineCache.saveNotifications(it, notifications) }
                                    liveNotifications = liveNotifications.map { if (it.readAt == null) it.copy(readAt = now) else it }
                                }
                                .onFailure { error = it.message ?: "Could not mark activity read." }
                        }
                    }
                ) { Text("Mark all read") }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 94.dp)) {
                items(filteredLive, key = { "live-" + it.id }) { item ->
                    val action = when (item.kind) {
                        "creator_live" -> "started a LIVE stream"
                        "guest_request" -> "requested to join your LIVE"
                        "guest_approved" -> "approved your guest request"
                        "guest_rejected" -> "declined your guest request"
                        "guest_removed" -> "removed you from the LIVE stage"
                        "moderator_added" -> "made you a LIVE moderator"
                        else -> "sent you a LIVE notification"
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenLive(item.streamId) },
                        colors = CardDefaults.cardColors(containerColor = if (item.readAt == null) SephLoopColors.SephDarkSoft else InboxCard),
                        shape = RoundedCornerShape(15.dp)
                    ) {
                        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("LIVE", color = InboxAccent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(action, fontWeight = if (item.readAt == null) FontWeight.SemiBold else FontWeight.Normal)
                                Text(item.createdAt.replace("T", " ").take(16), color = InboxMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            if (item.readAt == null) TextButton(onClick = {
                                scope.launch {
                                    runCatching { liveNotificationRepository.markRead(item.id) }
                                        .onSuccess {
                                            liveNotifications = liveNotifications.map { n ->
                                                if (n.id == item.id) n.copy(readAt = Instant.now().toString()) else n
                                            }
                                        }
                                        .onFailure { error = it.message ?: "Could not mark LIVE notification read." }
                                }
                            }) { Text("Read") }
                        }
                    }
                }
                items(filtered, key = { "social-" + it.id }) { item ->
                    val actor = item.actorDisplayName?.takeIf { it.isNotBlank() }
                        ?: item.actorUsername?.let { "@$it" } ?: "Someone"
                    val action = when (item.kind) {
                        "follow" -> "started following you"
                        "like" -> "liked your video"
                        "reply" -> "replied to your comment"
                        else -> "commented on your video"
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = if (item.readAt == null) SephLoopColors.SephDarkSoft else InboxCard),
                        shape = RoundedCornerShape(15.dp)
                    ) {
                        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when (item.kind) {
                                    "follow" -> Icons.Outlined.PersonAddAlt1
                                    "like" -> Icons.Outlined.Favorite
                                    else -> Icons.Outlined.ChatBubbleOutline
                                },
                                contentDescription = item.kind,
                                tint = InboxAccent,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text("$actor $action", fontWeight = if (item.readAt == null) FontWeight.SemiBold else FontWeight.Normal)
                                Text(item.createdAt.replace("T", " ").take(16), color = InboxMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            if (item.readAt == null) TextButton(onClick = {
                                scope.launch {
                                    runCatching { notificationRepository.markRead(item.id) }
                                        .onSuccess {
                                            notifications = notifications.map { n -> if (n.id == item.id) n.copy(readAt = Instant.now().toString()) else n }
                                            currentUserId?.let { OfflineCache.saveNotifications(it, notifications) }
                                        }
                                        .onFailure { error = it.message ?: "Could not mark read." }
                                }
                            }) { Text("Read") }
                        }
                    }
                }
                if (filtered.isEmpty() && filteredLive.isEmpty()) item { EmptyInbox("No activity yet", "Likes, comments, replies, new followers and LIVE activity will show here.") }
            }
        }
    }
    }

    storySelected?.let { story ->
        InboxStoryViewer(story = story, onDismiss = { storySelected = null }, onCreatorSelected = {
            onCreatorSelected(story.creator)
            storySelected = null
        })
    }
    infoMessage?.let { message ->
        AlertDialog(onDismissRequest = { infoMessage = null }, confirmButton = {
            TextButton(onClick = { infoMessage = null }) { Text("OK") }
        }, text = { Text(message) })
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

@Composable
private fun ConversationRow(
    conversation: DmConversation,
    currentUserId: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(conversation.otherProfile.avatarUrl, conversation.otherProfile.username, 52)
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(conversation.otherProfile.displayName ?: conversation.otherProfile.username,
                    fontWeight = if (conversation.unreadCount > 0) FontWeight.Bold else FontWeight.Medium)
                if (conversation.pinned) Icon(Icons.Outlined.PushPin, contentDescription = "Pinned", tint = InboxAccent, modifier = Modifier.size(13.dp))
                if (conversation.muted) Icon(Icons.Outlined.NotificationsOff, contentDescription = "Muted", tint = InboxMuted, modifier = Modifier.size(14.dp))
            }
            Text(
                conversation.latestBody?.let { if (conversation.latestSenderId == currentUserId) "You: $it" else it }
                    ?: "Start a conversation",
                color = if (conversation.unreadCount > 0) SephLoopColors.SephDark else InboxMuted,
                maxLines = 1, style = MaterialTheme.typography.bodySmall
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(conversation.latestAt?.replace("T", " ")?.take(10) ?: "",
                color = InboxMuted, style = MaterialTheme.typography.labelSmall)
            if (conversation.unreadCount > 0) {
                Surface(shape = CircleShape, color = InboxAccent) {
                    Text(conversation.unreadCount.toString(), modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        color = SephLoopColors.SephWhite, style = MaterialTheme.typography.labelSmall)
                }
            }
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
        Modifier.fillMaxWidth().padding(vertical = 42.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Outlined.MailOutline, contentDescription = null, tint = InboxAccent, modifier = Modifier.size(38.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(subtitle, color = InboxMuted, style = MaterialTheme.typography.bodySmall)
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
