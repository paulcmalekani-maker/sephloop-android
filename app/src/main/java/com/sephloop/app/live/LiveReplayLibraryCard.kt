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

private data class ReplayLibraryItem(val id: String, val createdAt: String)

@Composable
fun LiveReplayLibraryCard() {
    val gateway = remember { EdgeFunctionGateway() }
    val scope = rememberCoroutineScope()
    var replays by remember { mutableStateOf<List<ReplayLibraryItem>>(emptyList()) }
    var playbackUrl by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching {
            val result = gateway.invoke("live-replays", buildJsonObject { put("action", "list_my_replays") })
            replays = result["replays"]?.jsonArray?.mapNotNull { item ->
                runCatching {
                    val row = item.jsonObject
                    ReplayLibraryItem(
                        id = row["id"]?.jsonPrimitive?.content.orEmpty(),
                        createdAt = row["ready_at"]?.jsonPrimitive?.content.orEmpty()
                    )
                }.getOrNull()
            }.orEmpty()
        }.onFailure { message = it.message ?: "Unable to load your replays." }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your LIVE replays", style = MaterialTheme.typography.titleMedium)
            if (replays.isEmpty()) Text("No completed replays yet.", style = MaterialTheme.typography.bodySmall)
            replays.forEach { replay ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(replay.createdAt.replace("T", " ").take(16), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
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
                }
            }
            if (busy) Text("Preparing replay…", style = MaterialTheme.typography.bodySmall)
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            playbackUrl?.let { LiveReplayPlayer(it) }
        }
    }
}
