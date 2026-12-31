package com.sephloop.app.live
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.realtime.channel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sephloop.app.data.EdgeFunctionGateway
import com.sephloop.app.data.SupabaseClientProvider
import io.github.jan.supabase.realtime.broadcastFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private data class LiveChatComment(
    val id: String,
    val userId: String,
    val body: String,
    val createdAt: String
)

private data class LiveGuestRequest(
    val id: String,
    val guestId: String,
    val status: String,
    val isMuted: Boolean
)

private data class LiveEngagementEvent(
    val id: String,
    val userId: String,
    val description: String,
    val createdAt: String
)

@Composable
fun LiveSocialPanel(streamId: String, isHost: Boolean, isModerator: Boolean, canRequestGuest: Boolean) {
    val canModerate = isHost || isModerator
    val gateway = remember { EdgeFunctionGateway() }
    val scope = rememberCoroutineScope()
    var comments by remember(streamId) { mutableStateOf<List<LiveChatComment>>(emptyList()) }
    var engagement by remember(streamId) { mutableStateOf<List<LiveEngagementEvent>>(emptyList()) }
    var guestRequests by remember(streamId) { mutableStateOf<List<LiveGuestRequest>>(emptyList()) }
    var bannedUsers by remember(streamId) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var moderators by remember(streamId) { mutableStateOf<List<String>>(emptyList()) }
    var draft by remember(streamId) { mutableStateOf("") }
    var busy by remember(streamId) { mutableStateOf(false) }
    var message by remember(streamId) { mutableStateOf<String?>(null) }
    var showModeration by remember(streamId) { mutableStateOf(false) }
    var moderatorUserId by remember(streamId) { mutableStateOf("") }

    fun parseComments(array: JsonArray): List<LiveChatComment> = array.mapNotNull { item ->
        runCatching {
            val value = item.jsonObject
            LiveChatComment(
                id = value["id"]?.jsonPrimitive?.content.orEmpty(),
                userId = value["user_id"]?.jsonPrimitive?.content.orEmpty(),
                body = value["body"]?.jsonPrimitive?.content.orEmpty(),
                createdAt = value["created_at"]?.jsonPrimitive?.content.orEmpty()
            )
        }.getOrNull()
    }

    fun parseGuestRequests(array: JsonArray): List<LiveGuestRequest> = array.mapNotNull { item ->
        runCatching {
            val value = item.jsonObject
            LiveGuestRequest(
                id = value["id"]?.jsonPrimitive?.content.orEmpty(),
                guestId = value["guest_id"]?.jsonPrimitive?.content.orEmpty(),
                status = value["status"]?.jsonPrimitive?.content.orEmpty(),
                isMuted = value["is_muted"]?.jsonPrimitive?.content == "true"
            )
        }.getOrNull()
    }

    suspend fun refreshModeration() {
        if (!canModerate) return
        val guests = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_guest_requests")
            put("stream_id", streamId)
        })
        guestRequests = guests["requests"]?.jsonArray?.let(::parseGuestRequests).orEmpty()
        val bans = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_bans")
            put("stream_id", streamId)
        })
        bannedUsers = bans["bans"]?.jsonArray?.mapNotNull { item ->
            runCatching {
                val row = item.jsonObject
                row["user_id"]?.jsonPrimitive?.content.orEmpty() to
                    row["reason"]?.jsonPrimitive?.content.orEmpty()
            }.getOrNull()
        }.orEmpty()
        val mods = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_moderators")
            put("stream_id", streamId)
        })
        moderators = mods["moderators"]?.jsonArray?.mapNotNull { item ->
            runCatching { item.jsonObject["user_id"]?.jsonPrimitive?.content }.getOrNull()
        }.orEmpty().filterNotNull()
    }

    suspend fun refreshComments() {
        val result = gateway.invoke("live-social", buildJsonObject {
            put("action", "list_comments")
            put("stream_id", streamId)
        })
        comments = result["comments"]?.jsonArray?.let(::parseComments).orEmpty()
    }

    suspend fun refresh() {
        try {
            refreshComments()
            refreshModeration()
            message = null
        } catch (e: Exception) {
            message = e.message ?: "Live chat is temporarily unavailable."
        }
    }

    LaunchedEffect(streamId, canModerate) {
        val supabase = SupabaseClientProvider.client
        val channel = supabase.channel("live:$streamId") { isPrivate = true }
        val newComments = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "new_comment")
        val hiddenComments = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "comment_hidden")
        val newReactions = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "new_reaction")
        val newGifts = channel.broadcastFlow<kotlinx.serialization.json.JsonObject>(event = "new_gift")
        val commentJob = launch {
            newComments.collect {
                runCatching { refreshComments() }
                    .onFailure { message = it.message ?: "Could not refresh LIVE comments." }
            }
        }
        val hiddenJob = launch {
            hiddenComments.collect {
                runCatching { refreshComments() }
                    .onFailure { message = it.message ?: "Could not refresh LIVE comments." }
            }
        }
        val moderationJob = if (canModerate) launch {
            while (true) {
                delay(8_000)
                runCatching { refreshModeration() }
                    .onFailure { message = it.message ?: "Could not refresh LIVE moderation." }
            }
        } else null
        val reactionJob = launch {
            newReactions.collect { event ->
                val id = event["id"]?.jsonPrimitive?.content.orEmpty()
                val userId = event["user_id"]?.jsonPrimitive?.content.orEmpty()
                val emoji = event["emoji"]?.jsonPrimitive?.content.orEmpty()
                val createdAt = event["created_at"]?.jsonPrimitive?.content.orEmpty()
                if (id.isNotBlank()) {
                    engagement = (engagement + LiveEngagementEvent(id, userId, "reacted with $emoji", createdAt)).takeLast(20)
                }
            }
        }
        val giftJob = launch {
            newGifts.collect { event ->
                val id = event["id"]?.jsonPrimitive?.content.orEmpty()
                val userId = event["user_id"]?.jsonPrimitive?.content.orEmpty()
                val giftCode = event["gift_code"]?.jsonPrimitive?.content.orEmpty()
                val createdAt = event["created_at"]?.jsonPrimitive?.content.orEmpty()
                val gift = when (giftCode) {
                    "heart" -> "❤️"
                    "flower" -> "🌸"
                    "star" -> "⭐"
                    "fire" -> "🔥"
                    "crown" -> "👑"
                    else -> "🎁"
                }
                if (id.isNotBlank()) {
                    engagement = (engagement + LiveEngagementEvent(id, userId, "sent $gift gift", createdAt)).takeLast(20)
                }
            }
        }
        try {
            supabase.realtime.connect()
            channel.subscribe(blockUntilSubscribed = true)
            refresh()
            awaitCancellation()
        } catch (e: Exception) {
            message = e.message ?: "Live chat connection was interrupted."
        } finally {
            commentJob.cancel()
            hiddenJob.cancel()
            moderationJob?.cancel()
            reactionJob.cancel()
            giftJob.cancel()
            runCatching { supabase.realtime.removeChannel(channel) }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth().height(280.dp),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("LIVE chat", style = MaterialTheme.typography.titleSmall)
                if (canModerate) {
                    TextButton(onClick = { showModeration = true }) { Text("Manage LIVE") }
                } else if (canRequestGuest) {
                    TextButton(onClick = {
                        scope.launch {
                            runCatching {
                                gateway.invoke("live-social", buildJsonObject {
                                    put("action", "request_guest")
                                    put("stream_id", streamId)
                                })
                                message = "Guest request sent."
                            }.onFailure { message = it.message ?: "Guest request failed." }
                        }
                    }) { Text("Request guest seat") }
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                items(comments, key = { it.id }) { comment ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${comment.userId.take(8)}: ${comment.body}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (canModerate) {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        gateway.invoke("live-social", buildJsonObject {
                                            put("action", "hide_comment")
                                            put("stream_id", streamId)
                                            put("comment_id", comment.id)
                                        })
                                        refresh()
                                    }.onFailure { message = it.message }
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
                                        message = "Viewer banned from this LIVE."
                                    }.onFailure { message = it.message }
                                }
                            }) { Text("Ban") }
                            if (isHost) {
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "add_moderator")
                                                put("stream_id", streamId)
                                                put("user_id", comment.userId)
                                            })
                                            message = "Moderator added."
                                        }.onFailure { message = it.message }
                                    }
                                }) { Text("Mod") }
                            }
                        }
                    }
                }
                items(engagement, key = { "engagement-" + it.id }) { event ->
                    Text(
                        text = "${event.userId.take(8)} ${event.description}",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                if (comments.isEmpty()) item {
                    Text("Be the first to say something.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (canModerate) {
                    item { Text("Banned viewers", style = MaterialTheme.typography.labelLarge) }
                    items(bannedUsers, key = { it.first }) { banned ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(banned.first.take(12), style = MaterialTheme.typography.labelSmall)
                                if (banned.second.isNotBlank()) Text(banned.second, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        gateway.invoke("live-social", buildJsonObject {
                                            put("action", "unban_user")
                                            put("stream_id", streamId)
                                            put("user_id", banned.first)
                                        })
                                        refresh()
                                    }.onFailure { message = it.message }
                                }
                            }) { Text("Unban") }
                        }
                    }
                    if (isHost) {
                        item { Text("Moderators", style = MaterialTheme.typography.labelLarge) }
                        items(moderators, key = { it }) { moderatorId ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(moderatorId.take(12), style = MaterialTheme.typography.labelSmall)
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "remove_moderator")
                                                put("stream_id", streamId)
                                                put("user_id", moderatorId)
                                            })
                                            refresh()
                                        }.onFailure { message = it.message }
                                    }
                                }) { Text("Remove") }
                            }
                        }
                    }
                    items(guestRequests.filter { it.status == "approved" }, key = { it.id }) { request ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Guest · ${request.guestId.take(8)}", style = MaterialTheme.typography.labelSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "set_guest_muted")
                                                put("stream_id", streamId)
                                                put("user_id", request.guestId)
                                                put("muted", !request.isMuted)
                                            })
                                            refresh()
                                        }.onFailure { message = it.message }
                                    }
                                }) { Text(if (request.isMuted) "Unmute" else "Mute") }
                                if (isHost) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching {
                                                gateway.invoke("live-social", buildJsonObject {
                                                    put("action", "decide_guest")
                                                    put("stream_id", streamId)
                                                    put("request_id", request.id)
                                                    put("decision", "removed")
                                                })
                                                refresh()
                                            }.onFailure { message = it.message ?: "Could not remove guest." }
                                        }
                                    }) { Text("Remove") }
                                }
                            }
                        }
                    }
                    items(guestRequests.filter { it.status == "pending" }, key = { it.id }) { request ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Guest request · ${request.guestId.take(8)}", style = MaterialTheme.typography.labelSmall)
                            if (isHost) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    gateway.invoke("live-social", buildJsonObject {
                                                        put("action", "decide_guest")
                                                        put("stream_id", streamId)
                                                        put("request_id", request.id)
                                                        put("decision", "approved")
                                                    })
                                                    refresh()
                                                }.onFailure { message = it.message }
                                            }
                                        },
                                        enabled = !busy
                                    ) { Text("Approve") }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    gateway.invoke("live-social", buildJsonObject {
                                                        put("action", "decide_guest")
                                                        put("stream_id", streamId)
                                                        put("request_id", request.id)
                                                        put("decision", "rejected")
                                                    })
                                                    refresh()
                                                }.onFailure { message = it.message }
                                            }
                                        },
                                        enabled = !busy
                                    ) { Text("Decline") }
                                }
                            } else {
                                Text("Host approval required", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(500) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Write a comment") },
                    singleLine = true
                )
                Button(
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty() && !busy) {
                            busy = true
                            scope.launch {
                                runCatching {
                                    gateway.invoke("live-social", buildJsonObject {
                                        put("action", "post_comment")
                                        put("stream_id", streamId)
                                        put("body", text)
                                    })
                                    draft = ""
                                    refresh()
                                }.onFailure { message = it.message ?: "Comment could not be sent." }
                                busy = false
                            }
                        }
                    },
                    enabled = draft.isNotBlank() && !busy
                ) { Text("Send") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("❤️", "👏", "😂", "🔥", "💜").forEach { emoji ->
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    gateway.invoke("live-social", buildJsonObject {
                                        put("action", "react")
                                        put("stream_id", streamId)
                                        put("emoji", emoji)
                                    })
                                }.onFailure { message = it.message }
                            }
                        }
                    ) { Text(emoji) }
                }
            }
            if (isHost) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0, 2, 5, 10).forEach { seconds ->
                        OutlinedButton(onClick = {
                            scope.launch {
                                runCatching {
                                    gateway.invoke("live-social", buildJsonObject {
                                        put("action", "set_slow_mode")
                                        put("stream_id", streamId)
                                        put("seconds", seconds)
                                    })
                                    message = "Slow mode set to ${seconds}s."
                                }.onFailure { message = it.message }
                            }
                        }) { Text("${seconds}s") }
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            runCatching {
                                gateway.invoke("live-social", buildJsonObject {
                                    put("action", "send_gift")
                                    put("stream_id", streamId)
                                    put("gift_code", "star")
                                })
                            }.onFailure { message = it.message }
                        }
                    }) { Text("Gift ⭐") }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            runCatching {
                                gateway.invoke("live-social", buildJsonObject {
                                    put("action", "send_gift")
                                    put("stream_id", streamId)
                                    put("gift_code", "star")
                                })
                            }.onFailure { message = it.message }
                        }
                    }) { Text("Send ⭐ gift") }
                    OutlinedButton(onClick = {
                        scope.launch {
                            runCatching {
                                gateway.invoke("live-social", buildJsonObject {
                                    put("action", "report_live")
                                    put("stream_id", streamId)
                                    put("reason", "Inappropriate content")
                                })
                                message = "Report submitted."
                            }.onFailure { message = it.message }
                        }
                    }) { Text("Report") }
                }
            }
        }
    if (showModeration && canModerate) {
        Dialog(onDismissRequest = { showModeration = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Card(Modifier.fillMaxWidth().padding(12.dp).height(620.dp), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("LIVE moderation", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { showModeration = false }) { Text("Close") }
                    }
                    if (isHost) {
                        Text("Appoint moderator", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(value = moderatorUserId, onValueChange = { moderatorUserId = it.trim().take(36) },
                            modifier = Modifier.fillMaxWidth(), label = { Text("User ID") }, singleLine = true)
                        Button(onClick = {
                            scope.launch {
                                runCatching {
                                    gateway.invoke("live-social", buildJsonObject {
                                        put("action", "add_moderator")
                                        put("stream_id", streamId)
                                        put("user_id", moderatorUserId)
                                    })
                                    moderatorUserId = ""
                                    refresh()
                                }.onFailure { message = it.message ?: "Could not appoint moderator." }
                            }
                        }, enabled = moderatorUserId.length == 36 && !busy) { Text("Appoint") }
                    }
                    Text("Moderators", style = MaterialTheme.typography.titleSmall)
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(moderators, key = { it }) { moderatorId ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(moderatorId, style = MaterialTheme.typography.bodySmall)
                                if (isHost) TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "remove_moderator")
                                                put("stream_id", streamId)
                                                put("user_id", moderatorId)
                                            })
                                            refresh()
                                        }.onFailure { message = it.message }
                                    }
                                }) { Text("Remove") }
                            }
                        }
                        item { Text("Banned viewers", style = MaterialTheme.typography.titleSmall) }
                        items(bannedUsers, key = { it.first }) { banned ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(banned.first, style = MaterialTheme.typography.bodySmall)
                                    if (banned.second.isNotBlank()) Text(banned.second, style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            gateway.invoke("live-social", buildJsonObject {
                                                put("action", "unban_user")
                                                put("stream_id", streamId)
                                                put("user_id", banned.first)
                                            })
                                            refresh()
                                        }.onFailure { message = it.message }
                                    }
                                }) { Text("Unban") }
                            }
                        }
                    }
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    }
}
