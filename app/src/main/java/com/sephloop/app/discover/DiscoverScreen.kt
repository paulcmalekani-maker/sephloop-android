package com.sephloop.app.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.FollowRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoFeedRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun DiscoverScreen(onCreatorSelected: (Profile) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        val term = query.trim()
        if (term.isBlank()) {
            results = emptyList()
            loading = false
            error = null
        } else {
            kotlinx.coroutines.delay(350)
            loading = true
            error = null
            try {
                results = withContext(Dispatchers.IO) {
                    ProfileRepository().searchCreators(term)
                }
            } catch (exception: Exception) {
                error = exception.message ?: "Creator search is unavailable."
            } finally {
                loading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Discover creators", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search usernames") },
            singleLine = true
        )
        when {
            loading -> CircularProgressIndicator()
            error != null -> Text(error ?: "Search failed.", color = MaterialTheme.colorScheme.error)
            query.isBlank() -> Text(
                "Search for creators by username.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            results.isEmpty() -> Text(
                "No creators found.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(results, key = { it.id }) { profile ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    profile.displayName?.takeIf { it.isNotBlank() } ?: "@${profile.username}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    "@${profile.username}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                profile.bio?.takeIf { it.isNotBlank() }?.let {
                                    Spacer(Modifier.height(4.dp))
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            TextButton(onClick = { onCreatorSelected(profile) }) {
                                Text("View")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CreatorProfileScreen(profile: Profile, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var currentUserId by remember(profile.id) { mutableStateOf<String?>(null) }
    var following by remember(profile.id) { mutableStateOf(false) }
    var loadingFollow by remember(profile.id) { mutableStateOf(true) }
    var followError by remember(profile.id) { mutableStateOf<String?>(null) }
    var creatorVideos by remember(profile.id) { mutableStateOf<List<Video>>(emptyList()) }

    LaunchedEffect(profile.id) {
        try {
            val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            currentUserId = userId
            creatorVideos = VideoFeedRepository().getPublicFeedByCreator(profile.id)
            if (userId != null && userId != profile.id) {
                following = FollowRepository().isFollowing(userId, profile.id)
            }
        } catch (exception: Exception) {
            followError = exception.message ?: "Unable to load follow status."
        } finally {
            loadingFollow = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back to Discover") }
        Text(
            profile.displayName?.takeIf { it.isNotBlank() } ?: "@${profile.username}",
            style = MaterialTheme.typography.headlineMedium
        )
        Text("@${profile.username}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        profile.bio?.takeIf { it.isNotBlank() }?.let { Text(it) }
        if (currentUserId != null && currentUserId != profile.id) {
            androidx.compose.material3.Button(
                enabled = !loadingFollow,
                onClick = {
                    val userId = currentUserId ?: return@Button
                    loadingFollow = true
                    followError = null
                    scope.launch {
                        try {
                            following = FollowRepository().toggleFollow(userId, profile.id)
                        } catch (exception: Exception) {
                            followError = exception.message ?: "Unable to update follow status."
                        } finally {
                            loadingFollow = false
                        }
                    }
                }
            ) {
                Text(if (loadingFollow) "Please wait…" else if (following) "Following" else "Follow")
            }
        }
        followError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("Videos · ${creatorVideos.size}", style = MaterialTheme.typography.titleMedium)
        if (creatorVideos.isEmpty()) {
            Text("No public videos yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            creatorVideos.take(10).forEach { video ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(video.caption?.takeIf { it.isNotBlank() } ?: "Video", style = MaterialTheme.typography.titleSmall)
                        Text("${video.durationSeconds.toInt()} seconds", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
