package com.sephloop.app.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import coil.compose.AsyncImage
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.ui.SephLoopColors
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import com.sephloop.app.data.EdgeFunctionGateway
import com.sephloop.app.data.SupabaseClientProvider
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.awaitCancellation
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private data class LiveChatComment(val id: String, val userId: String, val body: String, val displayName: String = "", val avatarUrl: String? = null)
private data class LiveGuestRequest(val id: String, val guestId: String, val status: String, val isMuted: Boolean)
private data class LiveHeartEvent(val id: Int, val emoji: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveSocialPanel(streamId: String, isHost: Boolean, isModerator: Boolean, canRequestGuest: Boolean, onShare: () -> Unit = {}, onEndLive: () -> Unit = {}, micEnabled: Boolean = true, cameraEnabled: Boolean = true, onToggleMic: () -> Unit = {}, onToggleCamera: () -> Unit = {}) {
    val canModerate = isHost || isModerator
    val commentShadow = Shadow(Color.Black.copy(alpha = 0.9f), Offset(0f, 1.5f), 3f)
    val gateway = remember { EdgeFunctionGateway() }
    val scope = rememberCoroutineScope()
    val commentListState = rememberLazyListState()
    val clipboardManager = LocalClipboardManager.current
    var heartPressed by remember(streamId) { mutableStateOf(false) }
    var comments by remember(streamId) { mutableStateOf<List<LiveChatComment>>(emptyList()) }
    var guestRequests by remember(streamId) { mutableStateOf<List<LiveGuestRequest>>(emptyList()) }
    var bannedUsers by remember(streamId) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var moderators by remember(streamId) { mutableStateOf<List<String>>(emptyList()) }
    var draft by remember(streamId) { mutableStateOf("") }
    var notice by remember(streamId) { mutableStateOf<String?>(null) }
    var showManage by remember(streamId) { mutableStateOf(false) }
    var showMore by remember(streamId) { mutableStateOf(false) }
    var delaySeconds by remember(streamId) { mutableStateOf(2) }
    var moderatorUserId by remember(streamId) { mutableStateOf("") }
    var busy by remember(streamId) { mutableStateOf(false) }
    var heartSequence by remember(streamId) { mutableStateOf(0) }
    val hearts = remember(streamId) { mutableStateListOf<LiveHeartEvent>() }
    fun addHeart(emoji: String) {
        heartSequence += 1
        hearts.add(LiveHeartEvent(heartSequence, emoji))
        if (hearts.size > 10) hearts.removeAt(0)
    }

    suspend fun refreshComments() {
        val result = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_comments")
            put("stream_id", streamId)
        })
        val rawComments = result["comments"]?.jsonArray?.mapNotNull { item ->
            runCatching {
                val value = item.jsonObject
                LiveChatComment(
                    value["id"]?.jsonPrimitive?.content.orEmpty(),
                    value["user_id"]?.jsonPrimitive?.content.orEmpty(),
                    value["body"]?.jsonPrimitive?.content.orEmpty()
                )
            }.getOrNull()
        }.orEmpty().takeLast(6)
        val profiles = runCatching { ProfileRepository().getProfiles(rawComments.map { it.userId }) }
            .getOrDefault(emptyList()).associateBy { it.id }
        comments = rawComments.map { comment ->
            val profile = profiles[comment.userId]
            comment.copy(
                displayName = profile?.displayName?.takeIf { it.isNotBlank() } ?: profile?.username ?: "Viewer",
                avatarUrl = profile?.avatarUrl
            )
        }
    }

    suspend fun refreshModeration() {
        if (!canModerate) return
        val bans = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_bans")
            put("stream_id", streamId)
        })
        bannedUsers = bans["bans"]?.jsonArray?.mapNotNull { item ->
            runCatching {
                val row = item.jsonObject
                row["user_id"]?.jsonPrimitive?.content.orEmpty() to row["reason"]?.jsonPrimitive?.content.orEmpty()
            }.getOrNull()
        }.orEmpty()
        val mods = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_moderators")
            put("stream_id", streamId)
        })
        moderators = mods["moderators"]?.jsonArray?.mapNotNull { item ->
            runCatching { item.jsonObject["user_id"]?.jsonPrimitive?.content }.getOrNull()
        }.orEmpty().filterNotNull()
        val guests = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_guest_requests")
            put("stream_id", streamId)
        })
        guestRequests = guests["requests"]?.jsonArray?.mapNotNull { item ->
            runCatching {
                val value = item.jsonObject
                LiveGuestRequest(
                    value["id"]?.jsonPrimitive?.content.orEmpty(),
                    value["guest_id"]?.jsonPrimitive?.content.orEmpty(),
                    value["status"]?.jsonPrimitive?.content.orEmpty(),
                    value["is_muted"]?.jsonPrimitive?.content == "true"
                )
            }.getOrNull()
        }.orEmpty()
    }

    suspend fun sendComment() {
        val body = draft.trim()
        if (body.isEmpty() || busy) return
        busy = true
        try {
            gateway.invoke("live-social", buildJsonObject {
                put("action", "post_comment")
                put("stream_id", streamId)
                put("body", body)
            })
            draft = ""
            refreshComments()
            notice = null
        } catch (e: Exception) {
            notice = if (e.message?.contains("live_slow_mode") == true) {
                "Please wait before commenting again."
            } else {
                "Comment could not be sent."
            }
        } finally { busy = false }
    }

    suspend fun sendReaction(emoji: String) {
        try {
            gateway.invoke("live-social", buildJsonObject {
                put("action", "react")
                put("stream_id", streamId)
                put("emoji", emoji)
            })
        } catch (_: Exception) { notice = "Reaction could not be sent." }
    }

    LaunchedEffect(comments.size) { if (comments.isNotEmpty()) commentListState.animateScrollToItem(comments.lastIndex) }

    LaunchedEffect(streamId, canModerate) {
        val supabase = SupabaseClientProvider.client
        val channel = supabase.channel("live:$streamId") { isPrivate = true }
        val newComments = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "new_comment")
        val hiddenComments = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "comment_hidden")
        val newReactions = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "new_reaction")
        val newGifts = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "new_gift")
        val commentsJob = launch {
            newComments.collect { runCatching { refreshComments() }.onFailure { notice = "Live chat is temporarily unavailable." } }
        }
        val hiddenJob = launch {
            hiddenComments.collect { runCatching { refreshComments() }.onFailure { notice = "Live chat is temporarily unavailable." } }
        }
        val moderationJob = if (canModerate) launch {
            while (true) {
                delay(8_000)
                runCatching { refreshModeration() }.onFailure { notice = "LIVE management is temporarily unavailable." }
            }
        } else null
        val reactionJob = launch {
            newReactions.collect { addHeart("♥") }
        }
        val giftJob = launch { newGifts.collect { addHeart("✦") } }
        try {
            supabase.realtime.connect()
            channel.subscribe(blockUntilSubscribed = true)
            runCatching { refreshComments(); refreshModeration() }
            awaitCancellation()
        } catch (_: Exception) {
            notice = "Live chat is temporarily unavailable."
        } finally {
            commentsJob.cancel()
            hiddenJob.cancel()
            moderationJob?.cancel()
            reactionJob.cancel()
            giftJob.cancel()
            runCatching { supabase.realtime.removeChannel(channel) }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (comments.isNotEmpty()) {
            LazyColumn(
                state = commentListState,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(0.72f)
                    .padding(start = 12.dp, bottom = 76.dp).heightIn(max = 300.dp),
                reverseLayout = false,
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                itemsIndexed(comments.takeLast(6), key = { _, item -> item.id }) { index, comment ->
                    Row(modifier = Modifier.graphicsLayer { alpha = 0.55f + index * 0.09f }, verticalAlignment = Alignment.CenterVertically) {
                        if (!comment.avatarUrl.isNullOrBlank()) {
                            AsyncImage(model = comment.avatarUrl, contentDescription = null, modifier = Modifier.size(28.dp).clip(CircleShape))
                        } else {
                            Surface(color = Color(0x55333333), shape = CircleShape, modifier = Modifier.size(28.dp)) {
                                Box(contentAlignment = Alignment.Center) { Text(comment.displayName.take(1).uppercase(), color = Color.White, fontSize = 11.sp) }
                            }
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(comment.displayName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = MaterialTheme.typography.bodyMedium.copy(shadow = commentShadow))
                        Spacer(Modifier.width(5.dp))
                        Text(comment.body, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodyMedium.copy(shadow = commentShadow))
                    }
                }
            }
        }
        hearts.forEach { heart ->
            FloatingLiveHeart(
                event = heart,
                riseDistance = maxHeight * 0.4f,
                onFinished = { hearts.remove(heart) }
            )
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().imePadding().padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f).height(40.dp),
                color = Color(0x59000000),
                shape = RoundedCornerShape(22.dp)
            ) {
                Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it.take(500) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { scope.launch { sendComment() } }),
                        decorationBox = { inner ->
                            Box {
                                if (draft.isEmpty()) Text("Comment", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
                                inner()
                            }
                        }
                    )
                    if (draft.isNotBlank()) {
                        TextButton(onClick = { scope.launch { sendComment() } }, enabled = !busy) {
                            Icon(Icons.Default.Send, contentDescription = "Send comment", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            TextButton(onClick = { addHeart("♥"); heartPressed = true; scope.launch { sendReaction("❤️"); delay(350); heartPressed = false } }) {
                Icon(Icons.Default.Favorite, contentDescription = "Send heart", tint = if (heartPressed) Color(0xFFFF2E88) else Color.White, modifier = Modifier.size(28.dp))
            }
            TextButton(onClick = {
                scope.launch {
                    runCatching {
                        gateway.invoke("live-social", buildJsonObject {
                            put("action", "send_gift")
                            put("stream_id", streamId)
                            put("gift_code", "star")
                        })
                    }.onFailure { notice = "Gift could not be sent." }
                }
            }) { Icon(Icons.Default.CardGiftcard, contentDescription = "Send gift", tint = Color.White, modifier = Modifier.size(26.dp)) }
            TextButton(onClick = {
                if (canModerate) showManage = true else showMore = true
            }) { Icon(Icons.Default.MoreVert, contentDescription = "LIVE options", tint = Color.White, modifier = Modifier.size(24.dp)) }
        }
        notice?.let { Text(it, color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 58.dp)) }
    }

    if (showMore || showManage) {
        ModalBottomSheet(
            onDismissRequest = { showMore = false; showManage = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally).size(width = 38.dp, height = 4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (showManage) "Manage LIVE" else "LIVE options", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { showMore = false; showManage = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (showManage) {
                        if (isHost) {
                            TextButton(onClick = onShare) { Text("Share invite") }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = onToggleMic) { Text(if (micEnabled) "Mute microphone" else "Unmute microphone") }
                                TextButton(onClick = onToggleCamera) { Text(if (cameraEnabled) "Turn camera off" else "Turn camera on") }
                            }
                            Text("LIVE replay", style = MaterialTheme.typography.titleSmall)
                            LiveReplayControls(streamId = streamId, isHost = true)
                        }
                        Text("Comment delay", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0, 2, 5, 10).forEach { seconds ->
                                TextButton(onClick = {
                                    delaySeconds = seconds
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "set_slow_mode")
                                                put("stream_id", streamId)
                                                put("seconds", seconds)
                                            })
                                            notice = null
                                        }.onFailure { notice = "Could not update comment delay." }
                                    }
                                }) { Text(if (delaySeconds == seconds) "✓ ${seconds}s" else "${seconds}s") }
                            }
                        }
                        Text("Moderators", style = MaterialTheme.typography.titleSmall)
                        moderators.forEach { moderatorId ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(moderatorId.take(12), style = MaterialTheme.typography.bodySmall)
                                if (isHost) TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "remove_moderator")
                                                put("stream_id", streamId)
                                                put("user_id", moderatorId)
                                            })
                                            refreshModeration()
                                        }.onFailure { notice = "Could not remove moderator." }
                                    }
                                }) { Text("Remove") }
                            }
                        }
                        Text("Banned viewers", style = MaterialTheme.typography.titleSmall)
                        if (bannedUsers.isEmpty()) Text("No banned viewers.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        bannedUsers.forEach { banned ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(banned.first.take(12), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "unban_user")
                                                put("stream_id", streamId)
                                                put("user_id", banned.first)
                                            })
                                            refreshModeration()
                                        }.onFailure { notice = "Could not unblock viewer." }
                                    }
                                }) { Text("Unban") }
                            }
                        }
                        if (isHost) {
                            Text("Add moderator", style = MaterialTheme.typography.titleSmall)
                            BasicTextField(value = moderatorUserId, onValueChange = { moderatorUserId = it.take(36) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        gateway.invoke("live-social", buildJsonObject {
                                            put("action", "add_moderator")
                                            put("stream_id", streamId)
                                            put("user_id", moderatorUserId)
                                        })
                                        moderatorUserId = ""
                                        refreshModeration()
                                    }.onFailure { notice = "Could not add moderator." }
                                }
                            }, enabled = moderatorUserId.length == 36) { Text("Add moderator") }
                        }
                        Text("Recent comments", style = MaterialTheme.typography.titleSmall)
                        comments.forEach { comment ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(comment.userId.take(8), style = MaterialTheme.typography.labelSmall)
                                    Text(comment.body, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "hide_comment")
                                                put("stream_id", streamId)
                                                put("comment_id", comment.id)
                                            })
                                            refreshComments()
                                        }.onFailure { notice = "Could not hide comment." }
                                    }
                                }) { Text("Hide") }
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "ban_user")
                                                put("stream_id", streamId)
                                                put("user_id", comment.userId)
                                                put("reason", "Removed by the host")
                                            })
                                            refreshModeration()
                                        }.onFailure { notice = "Could not block viewer." }
                                    }
                                }) { Text("Ban") }
                            }
                        }
                        guestRequests.filter { it.status == "approved" }.forEach { request ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Guest · ${request.guestId.take(8)}", style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching {
                                                gateway.invoke("live-social", buildJsonObject {
                                                    put("action", "set_guest_muted")
                                                    put("stream_id", streamId)
                                                    put("user_id", request.guestId)
                                                    put("muted", !request.isMuted)
                                                })
                                                refreshModeration()
                                            }.onFailure { notice = "Could not update guest microphone." }
                                        }
                                    }) { Text(if (request.isMuted) "Unmute" else "Mute") }
                                    if (isHost) TextButton(onClick = {
                                        scope.launch {
                                            runCatching {
                                                gateway.invoke("live-social", buildJsonObject {
                                                    put("action", "decide_guest")
                                                    put("stream_id", streamId)
                                                    put("request_id", request.id)
                                                    put("decision", "removed")
                                                })
                                                refreshModeration()
                                            }.onFailure { notice = "Could not remove guest." }
                                        }
                                    }) { Text("Remove") }
                                }
                            }
                        }
                        guestRequests.filter { it.status == "pending" }.forEach { request ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Guest request", style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = { scope.launch { runCatching { gateway.invoke("live-social", buildJsonObject { put("action", "decide_guest"); put("stream_id", streamId); put("request_id", request.id); put("decision", "approved") }); refreshModeration() }.onFailure { notice = "Could not approve guest." } } }) { Text("Approve") }
                                    TextButton(onClick = { scope.launch { runCatching { gateway.invoke("live-social", buildJsonObject { put("action", "decide_guest"); put("stream_id", streamId); put("request_id", request.id); put("decision", "rejected") }); refreshModeration() }.onFailure { notice = "Could not decline guest." } } }) { Text("Decline") }
                                }
                            }
                        }
                    } else {
                        TextButton(onClick = onShare) { Text("Share LIVE") }
                        TextButton(onClick = {
                            clipboardManager.setText(AnnotatedString("sephloop://live/$streamId"))
                            notice = "LIVE link copied."
                        }) { Text("Copy link") }
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    gateway.invoke("live-social", buildJsonObject {
                                        put("action", "report_live")
                                        put("stream_id", streamId)
                                        put("reason", "Inappropriate content")
                                    })
                                    notice = "Report submitted."
                                }.onFailure { notice = "Could not submit report." }
                            }
                        }) { Text("Report LIVE") }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("👏", "😂", "🔥", "💜").forEach { emoji ->
                                Surface(
                                    modifier = Modifier.size(44.dp).clickable { scope.launch { sendReaction(emoji) } },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(emoji, fontSize = 20.sp)
                                    }
                                }
                            }
                        }
                        if (canRequestGuest) TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    gateway.invoke("live-social", buildJsonObject {
                                        put("action", "request_guest")
                                        put("stream_id", streamId)
                                    })
                                    notice = "Guest request sent."
                                }.onFailure { notice = "Could not request a guest seat." }
                            }
                        }) { Text("Request guest seat") }
                    }
                    if (showManage && isHost) {
                        TextButton(onClick = { showManage = false; onEndLive() }) { Text("End LIVE", color = Color(0xFFFF2E88)) }
                    }
                    TextButton(onClick = { showMore = false; showManage = false }) { Text("Close") }
            }
        }
    }
}

@Composable
private fun BoxScope.FloatingLiveHeart(event: LiveHeartEvent, riseDistance: Dp, onFinished: () -> Unit) {
    val density = LocalDensity.current
    val riseDistancePx = with(density) { riseDistance.toPx() }
    val progress = remember(event.id) { Animatable(0f) }
    LaunchedEffect(event.id) {
        progress.animateTo(1f, animationSpec = tween(durationMillis = 1450))
        onFinished()
    }
    Text(
        text = event.emoji,
        color = if (SephLoopColors.isZambezi) {
            when (event.id % 4) {
                0 -> Color(0xFFDE2010)
                1 -> Color(0xFF198A00)
                2 -> Color(0xFFF57C00)
                else -> Color.White
            }
        } else {
            when (event.id % 4) {
                0 -> Color(0xFFFF2E88)
                1 -> Color(0xFFFF526F)
                2 -> Color(0xFFB66CFF)
                else -> Color.White
            }
        },
        fontSize = (22 + (event.id % 3) * 4).sp,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 24.dp, bottom = 150.dp)
            .offset(x = (-(event.id % 3) * 20).dp)
            .graphicsLayer {
                alpha = 1f - progress.value
                translationY = -progress.value * riseDistancePx
                translationX = sin(progress.value * 6.28f) * 16f
                scaleX = 0.85f + progress.value * 0.25f
                scaleY = 0.85f + progress.value * 0.25f
            }
            .shadow(5.dp)
    )
}