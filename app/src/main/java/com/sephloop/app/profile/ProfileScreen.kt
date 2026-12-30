package com.sephloop.app.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sephloop.app.data.FeedMode
import com.sephloop.app.data.FollowRepository
import com.sephloop.app.data.FollowRequest
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoFeedRepository
import com.sephloop.app.upload.VideoUploadRepository
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val ProfileBackground = Color(0xFF080A09)
private val ProfileSurface = Color(0xFF171A18)
private val ProfileText = Color(0xFFF5F5F5)
private val ProfileMuted = Color(0xFF9A9F9B)
private val ProfileAccent = Color(0xFFB65CFF)

@Composable
fun ProfileScreen(onSignOut: () -> Unit) {
    var profile by remember { mutableStateOf<Profile?>(null) }
    var userId by remember { mutableStateOf<String?>(null) }
    var displayName by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var avatarUrl by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(false) }
    var myVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var savedVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var savedNextCursor by remember { mutableStateOf<String?>(null) }
    var savedHasMore by remember { mutableStateOf(false) }
    var savedLoading by remember { mutableStateOf(false) }
    var savedLoaded by remember { mutableStateOf(false) }
    var savedLoadError by remember { mutableStateOf<String?>(null) }
    var followerCount by remember { mutableStateOf(0) }
    var followingCount by remember { mutableStateOf(0) }
    var incomingRequests by remember { mutableStateOf<List<Pair<Profile, FollowRequest>>>(emptyList()) }
    var respondingTo by remember { mutableStateOf<String?>(null) }
    var selectedTab by remember { mutableStateOf("videos") }
    var editOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var pendingDeletion by remember { mutableStateOf<Video?>(null) }
    var deletingVideo by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun loadProfile() {
        val id = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            ?: throw IllegalStateException("Your session has expired. Please sign in again.")
        userId = id
        val loaded = ProfileRepository().getProfile(id)
        profile = loaded
        displayName = loaded?.displayName.orEmpty()
        bio = loaded?.bio.orEmpty()
        avatarUrl = loaded?.avatarUrl.orEmpty()
        isPrivate = loaded?.isPrivate ?: false
        myVideos = VideoFeedRepository().getFeed(FeedMode.PROFILE, pageSize = 30).videos
        followerCount = runCatching {
            SupabaseClientProvider.client.from("follows")
                .select { filter { eq("following_id", id) } }
                .decodeList<JsonObject>().size
        }.getOrDefault(0)
        followingCount = runCatching {
            SupabaseClientProvider.client.from("follows")
                .select { filter { eq("follower_id", id) } }
                .decodeList<JsonObject>().size
        }.getOrDefault(0)
        incomingRequests = FollowRepository().getIncomingRequests(id).mapNotNull { request ->
            ProfileRepository().getProfile(request.followerId)?.let { requester -> requester to request }
        }
        try {
            val savedPage = VideoFeedRepository().getFeed(FeedMode.SAVED, pageSize = 20)
            savedVideos = savedPage.videos
            savedNextCursor = savedPage.nextCursor
            savedHasMore = savedPage.hasMore
            savedLoaded = true
            savedLoadError = null
        } catch (e: Exception) {
            savedLoadError = e.message ?: "Unable to load saved videos."
        }
    }

    LaunchedEffect(Unit) {
        try { loadProfile() }
        catch (exception: Exception) { error = exception.message ?: "Unable to load your profile." }
        finally { loading = false }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(ProfileBackground)
            .verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(profile?.username?.let { "@$it" } ?: "Profile", color = ProfileText,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Box {
                IconButton(onClick = { optionsOpen = true }) {
                    Icon(Icons.Outlined.MoreHoriz, contentDescription = "Profile options", tint = ProfileText)
                }
                if (optionsOpen) {
                    androidx.compose.material3.DropdownMenu(
                        expanded = true, onDismissRequest = { optionsOpen = false },
                        modifier = Modifier.background(ProfileSurface)
                    ) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Sign out", color = ProfileText) },
                            onClick = { optionsOpen = false; onSignOut() }
                        )
                    }
                }
            }
        }
        when {
            loading -> Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ProfileAccent)
            }
            error != null && profile == null -> Column(Modifier.padding(24.dp)) {
                Text(error.orEmpty(), color = Color(0xFFFF8A80))
                TextButton(onClick = {
                    loading = true
                    scope.launch {
                        try { error = null; loadProfile() }
                        catch (e: Exception) { error = e.message ?: "Unable to load your profile." }
                        finally { loading = false }
                    }
                }) { Text("Try again", color = ProfileText) }
            }
            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (avatarUrl.startsWith("https://")) {
                        AsyncImage(
                            model = avatarUrl, contentDescription = "Profile photo",
                            modifier = Modifier.size(92.dp).clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(Modifier.size(92.dp).clip(CircleShape).background(ProfileSurface),
                            contentAlignment = Alignment.Center) {
                            Text((displayName.ifBlank { profile?.username.orEmpty() }.take(1)).uppercase(),
                                color = ProfileText, style = MaterialTheme.typography.headlineMedium)
                        }
                    }
                    Spacer(Modifier.size(18.dp))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                        ProfileStat(myVideos.size.toString(), "Posts")
                        ProfileStat(followerCount.toString(), "Followers")
                        ProfileStat(followingCount.toString(), "Following")
                    }
                }
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(displayName.ifBlank { profile?.username?.let { "@$it" } ?: "Creator" },
                        color = ProfileText, fontWeight = FontWeight.Bold)
                    Text(profile?.username?.let { "@$it" } ?: "", color = ProfileMuted,
                        style = MaterialTheme.typography.bodySmall)
                    if (bio.isNotBlank()) Text(bio, color = ProfileText, style = MaterialTheme.typography.bodyMedium)
                    if (isPrivate) Text("Private account", color = ProfileMuted, style = MaterialTheme.typography.labelSmall)
                }
                Button(
                    onClick = { editOpen = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    shape = RoundedCornerShape(9.dp)
                ) { Text("Edit profile") }

                if (incomingRequests.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Follow requests (\${incomingRequests.size})",
                            color = ProfileText,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium
                        )
                        incomingRequests.forEach { (requester, _) ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .background(ProfileSurface, RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        requester.displayName?.takeIf { it.isNotBlank() }
                                            ?: "@\${requester.username}",
                                        color = ProfileText,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text("@\${requester.username}", color = ProfileMuted,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(
                                    enabled = respondingTo == null,
                                    onClick = {
                                        respondingTo = requester.id
                                        scope.launch {
                                            try {
                                                FollowRepository().rejectRequest(userId!!, requester.id)
                                                incomingRequests = incomingRequests.filterNot { it.first.id == requester.id }
                                                notice = "Follow request declined."
                                            } catch (e: Exception) {
                                                error = e.message ?: "Unable to decline request."
                                            } finally { respondingTo = null }
                                        }
                                    }
                                ) { Text("Decline", color = ProfileMuted) }
                                Button(
                                    enabled = respondingTo == null,
                                    onClick = {
                                        respondingTo = requester.id
                                        scope.launch {
                                            try {
                                                FollowRepository().acceptRequest(userId!!, requester.id)
                                                incomingRequests = incomingRequests.filterNot { it.first.id == requester.id }
                                                followerCount += 1
                                                notice = "Follow request accepted."
                                            } catch (e: Exception) {
                                                error = e.message ?: "Unable to accept request."
                                            } finally { respondingTo = null }
                                        }
                                    }
                                ) {
                                    if (respondingTo == requester.id) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else Text("Accept")
                                }
                            }
                        }
                    }
                }

                notice?.let { Text(it, color = Color(0xFFB9E8C7), modifier = Modifier.padding(horizontal = 20.dp)) }
                error?.let { Text(it, color = Color(0xFFFF8A80), modifier = Modifier.padding(horizontal = 20.dp)) }

                Divider(color = Color(0xFF292D2A))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ProfileTab("Videos", selectedTab == "videos", Icons.Outlined.GridOn) { selectedTab = "videos" }
                    ProfileTab("Saved", selectedTab == "saved", Icons.Outlined.BookmarkBorder) { selectedTab = "saved" }
                }
                Divider(color = Color(0xFF292D2A))
                if (selectedTab == "videos") {
                    if (myVideos.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
                            Text("Your published videos will appear here.", color = ProfileMuted)
                        }
                    } else {
                        myVideos.chunked(3).forEach { rowVideos ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                rowVideos.forEach { video ->
                                    Box(
                                        Modifier.weight(1f).padding(bottom = 2.dp).aspectRatio(0.72f)
                                            .clip(RoundedCornerShape(3.dp)).background(ProfileSurface)
                                    ) {
                                        if (!video.thumbnailUrl.isNullOrBlank()) {
                                            AsyncImage(video.thumbnailUrl, contentDescription = "Video thumbnail",
                                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        } else {
                                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Outlined.GridOn, null, tint = ProfileMuted)
                                            }
                                        }
                                        Text("▶ ${video.viewCount}", color = Color.White,
                                            modifier = Modifier.align(Alignment.BottomStart)
                                                .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.labelSmall)
                                        TextButton(
                                            onClick = { pendingDeletion = video },
                                            modifier = Modifier.align(Alignment.TopEnd)
                                        ) { Text("⋮", color = Color.White) }
                                    }
                                }
                                repeat(3 - rowVideos.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                } else if (savedVideos.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (savedLoading) CircularProgressIndicator(color = ProfileAccent)
                            else Icon(Icons.Outlined.BookmarkBorder, null, tint = ProfileMuted, modifier = Modifier.size(34.dp))
                            Text(
                                savedLoadError ?: if (savedLoaded) "No saved videos yet." else "Loading saved videos…",
                                color = ProfileMuted
                            )
                            Text("Videos you bookmark are private to your account.", color = ProfileMuted,
                                style = MaterialTheme.typography.bodySmall)
                            if (savedHasMore) {
                                TextButton(
                                    enabled = !savedLoading,
                                    onClick = {
                                        savedLoading = true
                                        scope.launch {
                                            try {
                                                val page = VideoFeedRepository().getFeed(
                                                    FeedMode.SAVED, cursor = savedNextCursor, pageSize = 20
                                                )
                                                savedVideos = savedVideos + page.videos
                                                savedNextCursor = page.nextCursor
                                                savedHasMore = page.hasMore
                                                savedLoadError = null
                                            } catch (e: Exception) {
                                                savedLoadError = e.message ?: "Unable to load more saved videos."
                                            } finally { savedLoading = false }
                                        }
                                    }
                                ) { Text("Load more", color = ProfileText) }
                            } else if (savedLoadError != null) {
                                TextButton(
                                    enabled = !savedLoading,
                                    onClick = {
                                        savedLoading = true
                                        scope.launch {
                                            try {
                                                val page = VideoFeedRepository().getFeed(FeedMode.SAVED, pageSize = 20)
                                                savedVideos = page.videos
                                                savedNextCursor = page.nextCursor
                                                savedHasMore = page.hasMore
                                                savedLoaded = true
                                                savedLoadError = null
                                            } catch (e: Exception) {
                                                savedLoadError = e.message ?: "Unable to load saved videos."
                                            } finally { savedLoading = false }
                                        }
                                    }
                                ) { Text("Retry", color = ProfileText) }
                            }
                        }
                    }
                } else {
                    savedVideos.chunked(3).forEach { rowVideos ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            rowVideos.forEach { video ->
                                Box(
                                    Modifier.weight(1f).padding(bottom = 2.dp).aspectRatio(0.72f)
                                        .clip(RoundedCornerShape(3.dp)).background(ProfileSurface)
                                ) {
                                    if (!video.thumbnailUrl.isNullOrBlank()) {
                                        AsyncImage(video.thumbnailUrl, contentDescription = "Saved video thumbnail",
                                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    } else {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Outlined.BookmarkBorder, null, tint = ProfileMuted)
                                        }
                                    }
                                    Text("▶ ${video.viewCount}", color = Color.White,
                                        modifier = Modifier.align(Alignment.BottomStart)
                                            .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            repeat(3 - rowVideos.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (savedLoadError != null) {
                        Text(savedLoadError.orEmpty(), color = Color(0xFFFF8A80),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                    if (savedHasMore) {
                        Button(
                            onClick = {
                                if (!savedLoading) {
                                    savedLoading = true
                                    scope.launch {
                                        try {
                                            val page = VideoFeedRepository().getFeed(
                                                FeedMode.SAVED,
                                                cursor = savedNextCursor,
                                                pageSize = 20
                                            )
                                            savedVideos = savedVideos + page.videos
                                            savedNextCursor = page.nextCursor
                                            savedHasMore = page.hasMore
                                            savedLoadError = null
                                        } catch (e: Exception) {
                                            savedLoadError = e.message ?: "Unable to load more saved videos."
                                        } finally { savedLoading = false }
                                    }
                                }
                            },
                            enabled = !savedLoading,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                            shape = RoundedCornerShape(9.dp)
                        ) {
                            if (savedLoading) CircularProgressIndicator(
                                modifier = Modifier.size(18.dp), strokeWidth = 2.dp
                            ) else Text("Load more saved videos")
                        }
                    }
                }
            }
        }
    }

    if (editOpen) {
        AlertDialog(
            onDismissRequest = { if (!saving) editOpen = false },
            title = { Text("Edit profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(avatarUrl, { avatarUrl = it }, label = { Text("Profile photo URL (HTTPS)") }, singleLine = true)
                    OutlinedTextField(displayName, { displayName = it }, label = { Text("Display name") }, singleLine = true)
                    OutlinedTextField(bio, { bio = it }, label = { Text("Bio") }, minLines = 3)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Private account")
                        Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !saving && userId != null, onClick = {
                    val id = userId ?: return@TextButton
                    val cleanAvatar = avatarUrl.trim()
                    if (cleanAvatar.isNotEmpty() && !cleanAvatar.startsWith("https://")) {
                        error = "Profile photo links must start with https://."
                        return@TextButton
                    }
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            ProfileRepository().updateProfile(id, displayName.trim().ifBlank { null },
                                bio.trim().ifBlank { null }, cleanAvatar.ifBlank { null }, isPrivate)
                            profile = ProfileRepository().getProfile(id)
                            notice = "Profile updated."
                            editOpen = false
                        } catch (e: Exception) { error = e.message ?: "Unable to save profile." }
                        finally { saving = false }
                    }
                }) { Text(if (saving) "Saving…" else "Save") }
            },
            dismissButton = { TextButton(onClick = { editOpen = false }, enabled = !saving) { Text("Cancel") } }
        )
    }

    pendingDeletion?.let { video ->
        AlertDialog(
            onDismissRequest = { if (!deletingVideo) pendingDeletion = null },
            title = { Text("Delete this video?") },
            text = { Text("The video and its stored media will be permanently deleted.") },
            confirmButton = {
                TextButton(enabled = !deletingVideo, onClick = {
                    deletingVideo = true
                    scope.launch {
                        try {
                            VideoUploadRepository().deleteVideo(video.id)
                            myVideos = myVideos.filterNot { it.id == video.id }
                            pendingDeletion = null
                            notice = "Video deleted."
                        } catch (e: Exception) { error = e.message ?: "Unable to delete this video." }
                        finally { deletingVideo = false }
                    }
                }) { Text(if (deletingVideo) "Deleting…" else "Delete") }
            },
            dismissButton = { TextButton(enabled = !deletingVideo, onClick = { pendingDeletion = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ProfileStat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = ProfileText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
        Text(label, color = ProfileMuted, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ProfileTab(label: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 30.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = if (selected) ProfileAccent else ProfileMuted)
        Text(label, color = if (selected) ProfileText else ProfileMuted, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        if (selected) Spacer(Modifier.fillMaxWidth().height(2.dp).background(ProfileAccent))
    }
}
