package com.sephloop.app.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@Composable
fun LiveNotificationPreferencesCard() {
    val gateway = remember { EdgeFunctionGateway() }
    val scope = rememberCoroutineScope()
    val options = listOf(
        "push_enabled" to "All LIVE push notifications",
        "creator_live" to "Creators I follow go LIVE",
        "guest_request" to "Guest requests",
        "guest_approved" to "Guest approvals",
        "moderator_added" to "Moderator appointments",
        "replay_ready" to "Replay ready",
        "live_reminder" to "LIVE reminders",
        "live_mention" to "Mentions",
        "stream_scheduled" to "Scheduled streams"
    )
    var values by remember { mutableStateOf(options.associate { it.first to true }) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching {
            val result = gateway.invoke("live-social", buildJsonObject { put("action", "get_notification_preferences") })
            val prefs = result["preferences"]?.jsonObject
            if (prefs != null) values = options.associate { (key, _) ->
                key to (prefs[key]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true)
            }
        }.onFailure { message = it.message ?: "Unable to load preferences." }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("LIVE notification preferences", style = MaterialTheme.typography.titleMedium)
            options.forEach { (key, label) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = values[key] ?: true, onCheckedChange = { values = values + (key to it) })
                }
            }
            Button(onClick = {
                scope.launch {
                    busy = true
                    runCatching {
                        gateway.invoke("live-social", buildJsonObject {
                            put("action", "update_notification_preferences")
                            put("preferences", buildJsonObject { options.forEach { (key, _) -> put(key, values[key] ?: true) } })
                        })
                        message = "Settings saved."
                    }.onFailure { message = it.message ?: "Unable to save preferences." }
                    busy = false
                }
            }, enabled = !busy) { Text("Save preferences") }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
