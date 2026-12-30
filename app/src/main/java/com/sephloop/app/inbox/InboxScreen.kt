package com.sephloop.app.inbox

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
        modifier = Modifier.fillMaxSize().background(Color(0xFF080A09))
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Inbox", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "${notifications.count { it.readAt == null }} unread updates",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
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
            ) { Text("Mark all read", color = MaterialTheme.colorScheme.primary) }
        }

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            Button(onClick = { scope.launch { reload() } }) { Text("Try again") }
        }

        when {
            loading -> Box(
                modifier = Modifier.fillMaxWidth().height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            notifications.isEmpty() -> {
                Spacer(Modifier.height(30.dp))
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color(0xFF171A18),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(26.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("✦", color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.headlineLarge)
                        Text("You're all caught up", style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        Text(
                            "New followers, likes and comments will appear here.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp)) {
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
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (item.readAt == null) Color(0xFF21182A) else Color(0xFF151916)
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier.size(42.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = if (item.readAt == null) Color(0xFF492B61) else Color(0xFF252B27)
                            ) {
                                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        when (item.kind) {
                                            "follow" -> "+"
                                            "like" -> "♥"
                                            "reply", "comment" -> "▤"
                                            else -> "•"
                                        },
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    "$actor $action",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (item.readAt == null) FontWeight.SemiBold else FontWeight.Normal
                                )
                                Text(
                                    item.createdAt.replace("T", " ").take(16),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (item.readAt == null) {
                                    Text(
                                        "NEW",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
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
                                ) { Text("Read", color = MaterialTheme.colorScheme.primary) }
                            }
                        }
                    }
                }
            }
        }
    }
}
