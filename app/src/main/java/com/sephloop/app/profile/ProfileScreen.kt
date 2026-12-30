package com.sephloop.app.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoFeedRepository
import com.sephloop.app.data.FeedMode
import com.sephloop.app.data.SupabaseClientProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import com.sephloop.app.upload.VideoUploadRepository

@Composable
fun ProfileScreen(onSignOut: () -> Unit) {
    var profile by remember { mutableStateOf<Profile?>(null) }
    var userId by remember { mutableStateOf<String?>(null) }
    var displayName by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var avatarUrl by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(false) }
    var myVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var pendingDeletion by remember { mutableStateOf<Video?>(null) }
    var deletingVideo by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        try {
            val id = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
                ?: throw IllegalStateException("Your session has expired. Please sign in again.")
            userId = id
            val loaded = ProfileRepository().getProfile(id)
            profile = loaded
            displayName = loaded?.displayName.orEmpty()
            bio = loaded?.bio.orEmpty()
            avatarUrl = loaded?.avatarUrl.orEmpty()
            isPrivate = loaded?.isPrivate ?: false
            myVideos = runCatching {
                VideoFeedRepository().getFeed(FeedMode.PROFILE, pageSize = 20).videos
            }.getOrDefault(emptyList())
        } catch (exception: Exception) {
            error = exception.message ?: "Unable to load your profile."
        } finally {
            loading = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF080A09)).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Profile", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
        when {
            loading -> CircularProgressIndicator()
            error != null && profile == null -> {
                Text(error ?: "Unable to load profile.", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onSignOut) { Text("Sign out", color = Color.White) }
            }
            else -> {
                Text(
                    profile?.username?.let { "@$it" } ?: "Creator account",
                    style = MaterialTheme.typography.titleMedium
                )
                if (avatarUrl.startsWith("https://")) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = "Profile photo",
                        modifier = Modifier.height(96.dp).clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                }
                OutlinedTextField(
                    value = avatarUrl,
                    onValueChange = { avatarUrl = it; notice = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Profile photo URL (HTTPS)") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it; notice = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Display name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = bio,
                    onValueChange = { bio = it; notice = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Bio") },
                    minLines = 3,
                    maxLines = 5
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Private account")
                    Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                }
                notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    enabled = !saving && userId != null,
                    onClick = {
                        val id = userId ?: return@Button
                        val cleanAvatar = avatarUrl.trim()
                        if (cleanAvatar.isNotEmpty() && !cleanAvatar.startsWith("https://")) {
                            error = "Profile photo links must start with https://."
                            return@Button
                        }
                        saving = true
                        error = null
                        notice = null
                        scope.launch {
                            try {
                                ProfileRepository().updateProfile(
                                    userId = id,
                                    displayName = displayName.trim().ifBlank { null },
                                    bio = bio.trim().ifBlank { null },
                                    avatarUrl = cleanAvatar.ifBlank { null },
                                    isPrivate = isPrivate
                                )
                                profile = ProfileRepository().getProfile(id)
                                notice = "Profile updated."
                            } catch (exception: Exception) {
                                error = exception.message ?: "Unable to save your profile."
                            } finally {
                                saving = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (saving) CircularProgressIndicator(
                        modifier = Modifier.height(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    ) else Text("Save profile")
                }
                Spacer(Modifier.height(8.dp))
                Text("Videos · " + myVideos.size, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                if (myVideos.isEmpty()) {
                    Text("Your published videos will appear here.", color = Color.LightGray)
                } else {
                    myVideos.forEach { video ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        video.caption?.takeIf { it.isNotBlank() } ?: "Untitled video",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        video.durationSeconds.toInt().toString() + " seconds · " + video.viewCount + " views",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    enabled = !deletingVideo,
                                    onClick = { pendingDeletion = video }
                                ) { Text("Delete") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onSignOut) { Text("Sign out") }
            }
        }
    }
    pendingDeletion?.let { video ->
        AlertDialog(
            onDismissRequest = { if (!deletingVideo) pendingDeletion = null },
            title = { Text("Delete this video?") },
            text = { Text("The video and its stored source, playback file and thumbnail will be permanently deleted.") },
            confirmButton = {
                TextButton(
                    enabled = !deletingVideo,
                    onClick = {
                        deletingVideo = true
                        scope.launch {
                            try {
                                VideoUploadRepository().deleteVideo(video.id)
                                myVideos = myVideos.filterNot { it.id == video.id }
                                pendingDeletion = null
                                notice = "Video deleted."
                            } catch (exception: Exception) {
                                error = exception.message ?: "Unable to delete this video."
                            } finally {
                                deletingVideo = false
                            }
                        }
                    }
                ) { Text(if (deletingVideo) "Deleting…" else "Delete") }
            },
            dismissButton = {
                TextButton(enabled = !deletingVideo, onClick = { pendingDeletion = null }) { Text("Cancel") }
            }
        )
    }
}
