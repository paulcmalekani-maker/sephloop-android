package com.sephloop.app.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sephloop.app.data.EdgeFunctionGateway
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private data class ReplayLibraryItem(
    val id: String,
    val createdAt: String,
    val status: String
)

@Composable
fun LiveReplayLibraryCard() {
    val gateway = remember { EdgeFunctionGateway() }
    val scope = rememberCoroutineScope()
    var replays by remember { mutableStateOf<List<ReplayLibraryItem>>(emptyList()) }
    var playbackUrl by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun refreshReplays() {
        val result = gateway.invoke("live-replays", buildJsonObject { put("action", "list_my_replays") })
        replays = result["replays"]?.jsonArray?.mapNotNull { item ->
            runCatching {
                val row = item.jsonObject
                ReplayLibraryItem(
                    id = row["id"]?.jsonPrimitive?.content.orEmpty(),
                    createdAt = row["ready_at"]?.jsonPrimitive?.content
                        ?: row["created_at"]?.jsonPrimitive?.content.orEmpty(),
                    status = row["status"]?.jsonPrimitive?.content.orEmpty()
                )
            }.getOrNull()
        }.orEmpty()
    }

    LaunchedEffect(Unit) {
        runCatching { refreshReplays() }
            .onFailure { message = it.message ?: "Unable to load your replays." }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your LIVE replays", style = MaterialTheme.typography.titleMedium)
            if (replays.isEmpty()) {
                Text("No LIVE recordings yet.", style = MaterialTheme.typography.bodySmall)
            }
            replays.forEach { replay ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            replay.createdAt.replace("T", " ").take(16),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            when (replay.status) {
                                "ready" -> "Ready to watch"
                                "recording" -> "Recording still active"
                                "processing" -> "Finishing upload"
                                "failed" -> "Recording failed"
                                "deleted" -> "Deleted"
                                else -> replay.status.replaceFirstChar { it.uppercase() }
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    when (replay.status) {
                        "ready" -> OutlinedButton(onClick = {
                            scope.launch {
                                busy = true
                                runCatching {
                                    val result = gateway.invoke("live-replays", buildJsonObject {
                                        put("action", "playback_url")
                                        put("replay_id", replay.id)
                                    })
                                    playbackUrl = result["playback_url"]?.jsonPrimitive?.content
                                    message = null
                                }.onFailure { message = it.message ?: "Unable to open replay." }
                                busy = false
                            }
                        }, enabled = !busy) { Text("Play") }
                        "recording", "processing" -> OutlinedButton(onClick = {
                            scope.launch {
                                busy = true
                                runCatching {
                                    if (replay.status == "recording") {
                                        gateway.invoke("live-replays", buildJsonObject {
                                            put("action", "stop_recording")
                                            put("replay_id", replay.id)
                                        })
                                        replays = replays.map {
                                            if (it.id == replay.id) it.copy(status = "processing") else it
                                        }
                                    }
                                    val result = gateway.invoke("live-replays", buildJsonObject {
                                        put("action", "sync_replay")
                                        put("replay_id", replay.id)
                                    })
                                    val returnedStatus = result["status"]?.jsonPrimitive?.content.orEmpty()
                                    val nextStatus = if (returnedStatus == "recording") "processing" else returnedStatus
                                    replays = replays.map { if (it.id == replay.id) it.copy(status = nextStatus) else it }
                                    message = if (nextStatus == "ready") "Replay is ready." else "Replay status: $nextStatus"
                                    if (nextStatus == "ready") refreshReplays()
                                }.onFailure { message = it.message ?: "Unable to check replay status." }
                                busy = false
                            }
                        }, enabled = !busy) { Text(if (replay.status == "recording") "Stop & check" else "Check") }
                    }
                }
            }
            if (busy) Text("Working…", style = MaterialTheme.typography.bodySmall)
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            playbackUrl?.let { LiveReplayPlayer(it) }
        }
    }
}
