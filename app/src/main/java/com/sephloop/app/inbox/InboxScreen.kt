package com.sephloop.app.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.sephloop.app.data.NotificationRepository
import com.sephloop.app.data.SocialNotification
import kotlinx.coroutines.launch

@Composable
fun InboxScreen() {
    var notifications by remember { mutableStateOf<List<SocialNotification>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        loading = true
        error = null
        try {
            notifications = NotificationRepository().getNotifications()
        } catch (exception: Exception) {
            error = exception.message ?: "Unable to load notifications."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Inbox", style = MaterialTheme.typography.headlineMedium)
            TextButton(
                enabled = !busy && notifications.any { it.readAt == null },
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            NotificationRepository().markAllRead()
                            notifications = notifications.map {
                                if (it.readAt == null) it.copy(readAt = java.time.Instant.now().toString()) else it
                            }
                        } catch (exception: Exception) {
                            error = exception.message ?: "Unable to mark notifications as read."
                        } finally {
                            busy = false
                        }
                    }
                }
            ) { Text("Mark all read") }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            Button(onClick = { scope.launch { reload() } }) { Text("Try again") }
        }
        when {
            loading -> CircularProgressIndicator()
            notifications.isEmpty() -> {
                Spacer(Modifier.height(28.dp))
                Text("You're all caught up", style = MaterialTheme.typography.titleLarge)
                Text(
                    "New followers, likes and comments will appear here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(notifications, key = { it.id }) { item ->
                    val actor = item.actorDisplayName?.takeIf { it.isNotBlank() }
                        ?: item.actorUsername?.let { "@$it" }
                        ?: "Someone"
                    val action = when (item.kind) {
                        "follow" -> "started following you"
                        "like" -> "liked your video"
                        "reply" -> "replied to your comment"
                        else -> "commented on your video"
                    }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("$actor $action", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    item.createdAt.replace("T", " ").take(16),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (item.readAt == null) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            try {
                                                NotificationRepository().markRead(item.id)
                                                notifications = notifications.map {
                                                    if (it.id == item.id) it.copy(readAt = java.time.Instant.now().toString()) else it
                                                }
                                            } catch (exception: Exception) {
                                                error = exception.message ?: "Unable to mark as read."
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                ) { Text("New") }
                            }
                        }
                    }
                }
            }
        }
    }
}
