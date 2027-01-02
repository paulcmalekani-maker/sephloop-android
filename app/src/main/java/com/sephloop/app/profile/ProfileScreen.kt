package com.sephloop.app.profile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.storage.storage

import android.content.Intent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.filled.Bookmark
import kotlin.math.abs
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PersonAddAlt1
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.sephloop.app.data.FollowRepository
import com.sephloop.app.data.FollowStatus
import com.sephloop.app.data.FollowRequest
import com.sephloop.app.data.OfflineCache
import com.sephloop.app.data.NetworkStatus
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoGallerySaver
import com.sephloop.app.data.VideoInteractionRepository
import com.sephloop.app.data.VideoMediaCache
import com.sephloop.app.feed.CommentSectionSheet
import com.sephloop.app.data.VideoPlaybackRepository
import com.sephloop.app.upload.VideoUploadRepository
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.UUID

private val ProfileBackground get() = SephLoopColors.Black
private val ProfileSurface get() = SephLoopColors.DarkSurface
private val ProfileText get() = SephLoopColors.SephWhite
private val ProfileMuted get() = SephLoopColors.SephGrey
private val ProfileAccent get() = SephLoopColors.Primary
private enum class CreatorTab(val label: String) {
    VIDEOS("Posts"), REPOSTS("Reposts"), LIKED("Liked"), SAVED("Saved")
}
private fun profileTabAccent(tab: CreatorTab): Color {
    if (!SephLoopColors.isZambezi) return ProfileAccent
    return when (tab) {
        CreatorTab.VIDEOS -> Color(0xFFEF7D00)
        CreatorTab.REPOSTS -> Color(0xFF198A00)
        CreatorTab.LIKED -> Color(0xFFDE2010)
        CreatorTab.SAVED -> Color(0xFF111111)
    }
}

@Composable
fun ProfileScreen(
    onSignOut: () -> Unit,
    onCreatorSelected: (Profile) -> Unit,
    onOpenSettings: () -> Unit,
    onVideoViewerVisibilityChanged: (Boolean) -> Unit = {},
    onOpenInbox: () -> Unit = {},
    unreadCount: Int = 0,
    onOpenHashtag: (String) -> Unit = {},
    onUseSound: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val networkOnline by NetworkStatus.online.collectAsState()
    val creatorRepo = remember { CreatorProfileRepository() }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var userId by remember { mutableStateOf<String?>(null) }
    var displayName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var selectedGalleryVideo by remember { mutableStateOf<Video?>(null) }
    LaunchedEffect(selectedGalleryVideo != null) { onVideoViewerVisibilityChanged(selectedGalleryVideo != null) }
    var bio by remember { mutableStateOf("") }
    var avatarUrl by remember { mutableStateOf("") }
    var coverUrl by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(false) }
    var videos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var reposts by remember { mutableStateOf<List<Video>>(emptyList()) }
    var likedVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var savedVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var playlists by remember { mutableStateOf<List<CreatorPlaylist>>(emptyList()) }
    var selectedPlaylist by remember { mutableStateOf<CreatorPlaylist?>(null) }
    var playlistVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var highlights by remember { mutableStateOf<List<CreatorHighlight>>(emptyList()) }
    var activeStories by remember { mutableStateOf<List<CreatorStory>>(emptyList()) }
    var analytics by remember { mutableStateOf(CreatorAnalytics()) }
    var dailyAnalytics by remember { mutableStateOf<List<CreatorDailyAnalytics>>(emptyList()) }
    var analyticsDays by remember { mutableStateOf(30) }
    var followers by remember { mutableStateOf<List<CreatorPerson>>(emptyList()) }
    var following by remember { mutableStateOf<List<CreatorPerson>>(emptyList()) }
    var incomingRequests by remember { mutableStateOf<List<Pair<Profile, FollowRequest>>>(emptyList()) }
    var respondingTo by remember { mutableStateOf<String?>(null) }
    var selectedTab by rememberSaveable { mutableStateOf(CreatorTab.VIDEOS) }
    var tabSwipeProgress by remember { mutableFloatStateOf(0f) }
    var tabIsDragging by remember { mutableStateOf(false) }
    val profileTabScrollStates = mapOf(
        CreatorTab.VIDEOS to rememberScrollState(),
        CreatorTab.REPOSTS to rememberScrollState(),
        CreatorTab.LIKED to rememberScrollState(),
        CreatorTab.SAVED to rememberScrollState()
    )
    var editOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var showProfileStories by remember { mutableStateOf(false) }
    var showProfilePlaylists by remember { mutableStateOf(false) }
    var showAnalytics by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    var peopleDialog by remember { mutableStateOf<String?>(null) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var managePlaylist by remember { mutableStateOf<CreatorPlaylist?>(null) }
    var managePlaylistTitle by remember { mutableStateOf("") }
    var managePlaylistDescription by remember { mutableStateOf("") }
    var managePlaylistPublic by remember { mutableStateOf(true) }
    var showHighlightDialog by remember { mutableStateOf(false) }
    var showStoryPreview by remember { mutableStateOf<CreatorHighlight?>(null) }
    var manageHighlight by remember { mutableStateOf<CreatorHighlight?>(null) }
    var manageHighlightTitle by remember { mutableStateOf("") }
    var selectedStory by remember { mutableStateOf<CreatorStory?>(null) }
    var playlistTitle by remember { mutableStateOf("") }
    var playlistDescription by remember { mutableStateOf("") }
    var highlightTitle by remember { mutableStateOf("") }
    var pendingDeletion by remember { mutableStateOf<Video?>(null) }
    var videoToAddToPlaylist by remember { mutableStateOf<Video?>(null) }
    var deletingVideo by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var refreshingVideoSection by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(notice) {
        if (notice == "Video deleted") {
            delay(2500L)
            if (notice == "Video deleted") notice = null
        }
    }

    suspend fun loadAll() {
        val id = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            ?: throw IllegalStateException("Sign in to view your profile.")
        userId = id
        OfflineCache.readProfile(id)?.let { cached ->
            profile = cached
            displayName = cached.displayName.orEmpty()
            username = cached.username
            bio = cached.bio.orEmpty()
            avatarUrl = cached.avatarUrl.orEmpty()
            coverUrl = cached.coverUrl.orEmpty()
            isPrivate = cached.isPrivate
        }
        videos = OfflineCache.readProfileVideos(id)
        if (profile != null) loading = false
        if (!networkOnline && profile != null) return

        // The profile header is the anchor. Other sections load independently so
        // one unavailable feature cannot hide the rest of the profile.
        val loaded = runCatching { ProfileRepository().getProfile(id) }.getOrNull()
            ?: OfflineCache.readProfile(id)
            ?: throw IllegalStateException("Your profile is not available right now.")
        profile = loaded
        OfflineCache.saveProfile(loaded)
        displayName = loaded.displayName.orEmpty()
        username = loaded.username
        bio = loaded.bio.orEmpty()
        avatarUrl = loaded.avatarUrl.orEmpty()
        coverUrl = loaded.coverUrl.orEmpty()
        isPrivate = loaded.isPrivate

        runCatching { creatorRepo.loadVideos(id) }.onSuccess {
            videos = it
            OfflineCache.saveProfileVideos(id, it)
        }
        runCatching { creatorRepo.loadPlaylists(id) }.onSuccess { playlists = it }
        runCatching { creatorRepo.loadHighlights(id) }.onSuccess { highlights = it }
        runCatching { creatorRepo.loadActiveStories(id) }.onSuccess { activeStories = it }
        runCatching {
            FollowRepository().getIncomingRequests(id).mapNotNull { request ->
                ProfileRepository().getProfile(request.followerId)?.let { it to request }
            }
        }.onSuccess { incomingRequests = it }
        runCatching { creatorRepo.loadAnalytics(id) }.onSuccess { analytics = it }
        val endDay = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
        runCatching {
            creatorRepo.loadDailyAnalytics(
                id,
                endDay.minusDays(analyticsDays.toLong() - 1).toString(),
                endDay.toString()
            )
        }.onSuccess { dailyAnalytics = it }
        runCatching { creatorRepo.loadPeople(id, true) }.onSuccess { followers = it }
        runCatching { creatorRepo.loadPeople(id, false) }.onSuccess { following = it }
        runCatching { creatorRepo.loadReposted(id) }.onSuccess { reposts = it }
        runCatching { creatorRepo.loadLiked(id) }.onSuccess { likedVideos = it }
        runCatching { creatorRepo.loadSavedVideos() }.onSuccess { savedVideos = it }
    }

    LaunchedEffect(networkOnline) {
        try { loadAll() }
        catch (e: Exception) { error = e.message ?: "Unable to load your profile." }
        finally { loading = false }
    }

    suspend fun uploadProfileImage(uri: Uri, kind: String) {
        val id = userId ?: return
        uploading = true
        error = null
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read the selected image.")
            require(bytes.size <= 10 * 1024 * 1024) { "Choose an image smaller than 10 MB." }
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            require(mime in listOf("image/jpeg", "image/png", "image/webp")) { "Choose a JPG, PNG or WebP image." }
            val extension = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
            val path = "$id/$kind-${UUID.randomUUID()}.$extension"
            val bucket = SupabaseClientProvider.client.storage.from("profile-media")
            bucket.upload(path, bytes) { upsert = false }
            val publicUrl = bucket.publicUrl(path)
            SupabaseClientProvider.client.from("profiles").update({
                if (kind == "avatar") set("avatar_url", publicUrl) else set("cover_url", publicUrl)
            }) { filter { eq("id", id) } }
            if (kind == "avatar") avatarUrl = publicUrl else coverUrl = publicUrl
            profile = ProfileRepository().getProfile(id)
            notice = if (kind == "avatar") "Profile photo updated." else "Profile cover updated."
        } catch (e: Exception) {
            error = e.message ?: "Image upload failed."
        } finally { uploading = false }
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { uploadProfileImage(uri, "avatar") }
    }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { uploadProfileImage(uri, "cover") }
    }
    val storyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val id = userId ?: return@launch
            uploading = true
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Could not read the selected story.")
                require(bytes.size <= 50 * 1024 * 1024) { "Choose story media smaller than 50 MB." }
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val mediaType = if (mime.startsWith("video/")) "video" else "image"
                require(mime in listOf("image/jpeg", "image/png", "image/webp", "video/mp4", "video/webm")) {
                    "Choose JPG, PNG, WebP, MP4 or WebM media."
                }
                val extension = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; "video/mp4" -> "mp4"; "video/webm" -> "webm"; else -> "jpg" }
                val path = "$id/story-${UUID.randomUUID()}.$extension"
                val bucket = SupabaseClientProvider.client.storage.from("story-media")
                bucket.upload(path, bytes) { upsert = false }
                creatorRepo.addStory(id, path, null, mediaType)
                activeStories = creatorRepo.loadActiveStories(id)
                notice = "Story added. It will be available for 24 hours."
            } catch (e: Exception) { error = e.message ?: "Unable to upload story." }
            finally { uploading = false }
        }
    }

    val visibleVideos = selectedPlaylist?.let { playlistVideos } ?: when (selectedTab) {
        CreatorTab.VIDEOS -> videos
        CreatorTab.REPOSTS -> reposts
        CreatorTab.LIKED -> likedVideos
        CreatorTab.SAVED -> savedVideos
    }

    MaterialTheme(colorScheme = SephLoopColors.colorScheme()) {
    Box(Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush)) {
    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush)
            .verticalScroll(profileTabScrollStates.getValue(selectedTab)).padding(bottom = 94.dp)
            .pointerInput(selectedTab) {
                var horizontalDistance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { tabIsDragging = true; tabSwipeProgress = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        horizontalDistance += dragAmount
                        tabSwipeProgress = (horizontalDistance * CreatorTab.entries.size / size.width.coerceAtLeast(1).toFloat()).coerceIn(-1f, 1f)
                    },
                    onDragEnd = {
                        if (abs(horizontalDistance) > 55f) {
                            val direction = if (horizontalDistance < 0f) 1 else -1
                            selectedTab = CreatorTab.entries[(selectedTab.ordinal + direction).coerceIn(0, CreatorTab.entries.lastIndex)]
                            selectedPlaylist = null
                        }
                        horizontalDistance = 0f
                        tabSwipeProgress = 0f
                        tabIsDragging = false
                    },
                    onDragCancel = {
                        horizontalDistance = 0f
                        tabSwipeProgress = 0f
                        tabIsDragging = false
                    }
                )
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Outlined.Settings, "Settings", tint = ProfileText)
            }
            Text(
                displayName.ifBlank { profile?.username ?: "Profile" },
                modifier = Modifier.weight(1f),
                color = ProfileText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(onClick = onOpenInbox) {
                        Icon(Icons.Outlined.NotificationsNone, "Notifications", tint = ProfileText)
                    }
                    if (unreadCount > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 7.dp)
                                .size(7.dp).clip(CircleShape).background(Color(0xFFDE2010))
                        )
                    }
                }
                Box {
                    IconButton(onClick = { optionsOpen = true }) {
                        Icon(Icons.Outlined.MoreHoriz, "Profile options", tint = ProfileText)
                    }
                    DropdownMenu(
                        expanded = optionsOpen,
                        onDismissRequest = { optionsOpen = false },
                        modifier = Modifier
                            .width(276.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(ProfileSurface)
                            .border(
                                BorderStroke(1.dp, ProfileMuted.copy(alpha = 0.22f)),
                                RoundedCornerShape(20.dp)
                            )
                            .padding(vertical = 7.dp)
                    ) {
                        Text(
                            "YOUR ACCOUNT",
                            color = ProfileMuted,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp,
                            modifier = Modifier.padding(start = 18.dp, top = 9.dp, bottom = 5.dp)
                        )
                        DropdownMenuItem(
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text("Settings and privacy", color = ProfileText, fontWeight = FontWeight.SemiBold)
                                    Text("Account, security and preferences", color = ProfileMuted,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            },
                            onClick = { optionsOpen = false; onOpenSettings() },
                            leadingIcon = { Icon(Icons.Outlined.Settings, null, tint = ProfileAccent) }
                        )
                        DropdownMenuItem(
                            text = { Text("Share profile", color = ProfileText, fontWeight = FontWeight.Medium) },
                            onClick = {
                                optionsOpen = false
                                val handle = profile?.username ?: return@DropdownMenuItem
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "Find me on SephLoop: sephloop://profile/$handle")
                                }
                                context.startActivity(Intent.createChooser(send, "Share profile"))
                            },
                            leadingIcon = { Icon(Icons.Outlined.Share, null, tint = ProfileMuted) }
                        )
                        DropdownMenuItem(
                            text = { Text("My QR code", color = ProfileText, fontWeight = FontWeight.Medium) },
                            onClick = { optionsOpen = false; showQr = true },
                            leadingIcon = { Icon(Icons.Outlined.QrCode2, null, tint = ProfileMuted) }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            color = ProfileMuted.copy(alpha = 0.18f)
                        )
                        Text(
                            "CREATOR TOOLS",
                            color = ProfileMuted,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp,
                            modifier = Modifier.padding(start = 18.dp, top = 5.dp, bottom = 5.dp)
                        )
                        DropdownMenuItem(
                            text = { Text("Creator analytics", color = ProfileText, fontWeight = FontWeight.Medium) },
                            onClick = { optionsOpen = false; showAnalytics = true },
                            leadingIcon = { Icon(Icons.Outlined.Analytics, null, tint = ProfileAccent) }
                        )
                        DropdownMenuItem(
                            text = { Text("Stories and highlights", color = ProfileText, fontWeight = FontWeight.Medium) },
                            onClick = { optionsOpen = false; showProfileStories = !showProfileStories },
                            leadingIcon = { Icon(Icons.Outlined.VideoLibrary, null, tint = ProfileMuted) }
                        )
                        DropdownMenuItem(
                            text = { Text("Playlists", color = ProfileText, fontWeight = FontWeight.Medium) },
                            onClick = { optionsOpen = false; showProfilePlaylists = !showProfilePlaylists },
                            leadingIcon = { Icon(Icons.Outlined.MusicNote, null, tint = ProfileMuted) }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            color = ProfileMuted.copy(alpha = 0.18f)
                        )
                        DropdownMenuItem(
                            text = { Text("Sign out", color = SephLoopColors.SephPink, fontWeight = FontWeight.SemiBold) },
                            onClick = { optionsOpen = false; confirmSignOut = true },
                            leadingIcon = { Icon(Icons.Outlined.ArrowBack, null, tint = SephLoopColors.SephPink) }
                        )
                    }
                }
            }
        }
        if (confirmSignOut) {
            AlertDialog(
                onDismissRequest = { confirmSignOut = false },
                containerColor = ProfileSurface,
                titleContentColor = ProfileText,
                textContentColor = ProfileMuted,
                title = { Text("Sign out of SephLoop?") },
                text = { Text("You can sign back in whenever you are ready.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmSignOut = false
                        onSignOut()
                    }) {
                        Text("Sign out", color = SephLoopColors.SephPink, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmSignOut = false }) {
                        Text("Cancel", color = ProfileText)
                    }
                }
            )
        }
        when {
            loading -> Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ProfileAccent)
            }
            error != null && profile == null -> Column(Modifier.padding(24.dp)) {
                Text(error.orEmpty(), color = SephLoopColors.SephPink)
                TextButton(onClick = {
                    loading = true
                    scope.launch {
                        try { error = null; loadAll() }
                        catch (e: Exception) { error = e.message ?: "Unable to load profile." }
                        finally { loading = false }
                    }
                }) { Text("Try again") }
            }
            else -> {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        Modifier.size(96.dp).clip(CircleShape)
                            .background(SephLoopColors.SephGradient).padding(2.dp).clip(CircleShape)
                            .background(ProfileBackground).padding(2.dp).clip(CircleShape)
                            .clickable { avatarPicker.launch("image/*") }
                    ) {
                        if (avatarUrl.startsWith("https://")) AsyncImage(
                            avatarUrl, "Profile photo", Modifier.fillMaxSize().clip(CircleShape),
                            contentScale = ContentScale.Crop
                        ) else Box(
                            Modifier.fillMaxSize().clip(CircleShape).background(ProfileSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                (displayName.ifBlank { profile?.username.orEmpty() }.take(1)).uppercase(),
                                color = ProfileText,
                                style = MaterialTheme.typography.headlineLarge
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            profile?.username?.let { "@$it" } ?: "",
                            color = ProfileText,
                            fontWeight = FontWeight.Bold
                        )
                        if (profile?.isVerified == true) {
                            Icon(Icons.Outlined.Check, contentDescription = "Verified creator", tint = ProfileAccent, modifier = Modifier.size(16.dp))
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ProfileStat(formatProfileCount(analytics.following.toLong()), "Following", Modifier.weight(1f)) {
                            peopleDialog = "Following"
                        }
                        ProfileStat(formatProfileCount(analytics.followers.toLong()), "Followers", Modifier.weight(1f)) {
                            peopleDialog = "Followers"
                        }
                        ProfileStat(formatProfileCount(analytics.likes.toLong()), "Likes", Modifier.weight(1f))
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { editOpen = true },
                        modifier = Modifier.weight(1f).height(46.dp)
                            .background(SephLoopColors.SephGradient, RoundedCornerShape(24.dp)),
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White)
                    ) { Text("Edit profile", fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = {
                            val handle = profile?.username ?: return@OutlinedButton
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Find me on SephLoop: sephloop://profile/$handle")
                            }
                            context.startActivity(Intent.createChooser(send, "Share profile"))
                        },
                        modifier = Modifier.size(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SephLoopColors.Divider),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = ProfileSurface, contentColor = ProfileText),
                        contentPadding = PaddingValues(0.dp)
                    ) { Icon(Icons.Outlined.Share, "Share profile", Modifier.size(20.dp)) }
                    OutlinedButton(
                        onClick = { showQr = true },
                        modifier = Modifier.size(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SephLoopColors.Divider),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = ProfileSurface, contentColor = ProfileText),
                        contentPadding = PaddingValues(0.dp)
                    ) { Icon(Icons.Outlined.QrCode2, "QR code", modifier = Modifier.size(20.dp)) }
                }
                if (bio.isNotBlank()) {
                    Text(
                        bio,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                        color = ProfileText,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
                if (isPrivate) Text("Private account", color = ProfileText, style = MaterialTheme.typography.labelSmall)

                // Story and highlight tools remain available from the profile menu.
                if (showProfileStories) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    StoryCircle("+", "Add story", true) { storyPicker.launch(arrayOf("image/*", "video/mp4", "video/webm")) }
                    activeStories.take(8).forEach { story ->
                        StoryCircle("", "Your story", false, story.mediaUrl) { selectedStory = story }
                    }
                    highlights.forEach { highlight ->
                        StoryCircle("", highlight.title, false,
                            highlight.coverUrl ?: highlight.stories.firstOrNull()?.mediaUrl) {
                            showStoryPreview = highlight
                        }
                    }
                    StoryCircle("+", "New highlight", true) { showHighlightDialog = true }
                }

                if (incomingRequests.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Follow requests (${incomingRequests.size})", color = ProfileText,
                            fontWeight = FontWeight.Bold)
                        incomingRequests.forEach { (requester, _) ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(ProfileSurface).padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(requester.displayName?.ifBlank { null } ?: "@${requester.username}",
                                        color = ProfileText, fontWeight = FontWeight.SemiBold)
                                    Text("@${requester.username}", color = ProfileMuted,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(enabled = respondingTo == null, onClick = {
                                    respondingTo = requester.id
                                    scope.launch {
                                        try {
                                            FollowRepository().rejectRequest(userId!!, requester.id)
                                            incomingRequests = incomingRequests.filterNot { it.first.id == requester.id }
                                        } catch (e: Exception) { error = e.message }
                                        finally { respondingTo = null }
                                    }
                                }) { Text("Decline") }
                                Button(enabled = respondingTo == null, onClick = {
                                    respondingTo = requester.id
                                    scope.launch {
                                        try {
                                            FollowRepository().acceptRequest(userId!!, requester.id)
                                            incomingRequests = incomingRequests.filterNot { it.first.id == requester.id }
                                            analytics = analytics.copy(followers = analytics.followers + 1)
                                        } catch (e: Exception) { error = e.message }
                                        finally { respondingTo = null }
                                    }
                                }) { Text("Accept") }
                            }
                        }
                    }
                }

                if (notice != null && notice != "Video deleted") Text(notice.orEmpty(), color = SephLoopColors.SephWhite,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                if (error != null) Text(error.orEmpty(), color = SephLoopColors.SephPink,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                if (uploading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = ProfileAccent)

                // Creator playlists remain accessible from the profile options menu.
                if (showProfilePlaylists && (playlists.isNotEmpty() || videos.isNotEmpty())) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Playlists", color = ProfileText, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showPlaylistDialog = true }) { Text("＋ Create") }
                    }
                    if (playlists.isNotEmpty()) Row(Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        playlists.forEach { playlist ->
                            Surface(color = ProfileSurface, shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.width(150.dp).clickable {
                                    scope.launch { playlistVideos = creatorRepo.loadPlaylistVideos(playlist.id); selectedPlaylist = playlist }
                                }) {
                                Column(Modifier.padding(12.dp)) {
                                    Icon(Icons.Outlined.VideoLibrary, null, tint = ProfileAccent)
                                    Spacer(Modifier.height(8.dp))
                                    Text(playlist.title, color = ProfileText, fontWeight = FontWeight.SemiBold)
                                    Text("${playlist.videoCount} videos", color = ProfileMuted,
                                        style = MaterialTheme.typography.labelSmall)
                                    TextButton(onClick = {
                                        managePlaylist = playlist
                                        managePlaylistTitle = playlist.title
                                        managePlaylistDescription = playlist.description.orEmpty()
                                        managePlaylistPublic = playlist.isPublic
                                    }) { Text("Manage") }
                                }
                            }
                        }
                    }
                } else if (showProfilePlaylists) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showPlaylistDialog = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = null)
                            Spacer(Modifier.width(5.dp))
                            Text("Create playlist")
                        }
                    }
                }

                selectedPlaylist?.let { playlist ->
                    TextButton(onClick = { selectedPlaylist = null; playlistVideos = emptyList() }) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = null)
                        Spacer(Modifier.width(5.dp))
                        Text("All videos · ${playlist.title}")
                    }
                    playlistVideos.forEachIndexed { index, item ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(item.caption?.take(28)?.ifBlank { "Video" } ?: "Video",
                                color = ProfileText, modifier = Modifier.weight(1f))
                            TextButton(enabled = index > 0, onClick = {
                                val moved = playlistVideos.toMutableList()
                                val previous = moved[index - 1]
                                moved[index - 1] = moved[index]
                                moved[index] = previous
                                playlistVideos = moved
                                scope.launch { runCatching { creatorRepo.reorderPlaylist(playlist.id, moved.map { it.id }) }
                                    .onFailure { error = it.message ?: "Unable to reorder playlist." } }
                            }) { Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Move up") }
                            TextButton(enabled = index < playlistVideos.lastIndex, onClick = {
                                val moved = playlistVideos.toMutableList()
                                val next = moved[index + 1]
                                moved[index + 1] = moved[index]
                                moved[index] = next
                                playlistVideos = moved
                                scope.launch { runCatching { creatorRepo.reorderPlaylist(playlist.id, moved.map { it.id }) }
                                    .onFailure { error = it.message ?: "Unable to reorder playlist." } }
                            }) { Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Move down") }
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        creatorRepo.removeVideoFromPlaylist(playlist.id, item.id)
                                        playlistVideos = creatorRepo.loadPlaylistVideos(playlist.id)
                                        playlists = creatorRepo.loadPlaylists(userId!!)
                                    }.onFailure { error = it.message ?: "Unable to remove video." }
                                }
                            }) { Text("Remove") }
                        }
                    }
                }
                Divider(color = SephLoopColors.Border, modifier = Modifier.padding(top = 10.dp))
                androidx.compose.foundation.layout.BoxWithConstraints(
                    Modifier.fillMaxWidth().height(58.dp)
                ) {
                    val tabWidth = maxWidth / CreatorTab.entries.size
                    val animatedIndicatorOffset by animateDpAsState(
                        targetValue = tabWidth * selectedTab.ordinal + (tabWidth - 44.dp) / 2,
                        animationSpec = tween(200),
                        label = "profile-tab-indicator"
                    )
                    val indicatorOffset = if (tabIsDragging) {
                        tabWidth * (selectedTab.ordinal - tabSwipeProgress) + (tabWidth - 44.dp) / 2
                    } else animatedIndicatorOffset
                    val indicatorColor by animateColorAsState(
                        targetValue = profileTabAccent(selectedTab),
                        animationSpec = tween(200),
                        label = "profile-tab-colour"
                    )
                    Row(Modifier.fillMaxSize()) {
                        CreatorTab.entries.forEach { tab ->
                            val icon = when (tab) {
                                CreatorTab.VIDEOS -> Icons.Outlined.GridOn
                                CreatorTab.REPOSTS -> Icons.Outlined.Repeat
                                CreatorTab.LIKED -> if (selectedTab == tab) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder
                                CreatorTab.SAVED -> if (selectedTab == tab) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder
                            }
                            val iconTint by animateColorAsState(
                                targetValue = if (selectedTab == tab) profileTabAccent(tab) else if (SephLoopColors.isZambezi && tab == CreatorTab.VIDEOS) Color(0xFF111111) else ProfileMuted,
                                animationSpec = tween(200),
                                label = "profile-tab-icon"
                            )
                            Box(
                                Modifier.weight(1f).fillMaxHeight().clickable {
                                    selectedTab = tab
                                    selectedPlaylist = null
                                },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(icon, tab.label, tint = iconTint, modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                    Box(
                        Modifier.offset(x = indicatorOffset, y = 54.dp)
                            .width(44.dp).height(2.dp)
                            .background(if (SephLoopColors.isZambezi) SolidColor(indicatorColor) else SephLoopColors.SephGradient, RoundedCornerShape(2.dp))
                    )
                }
                Divider(color = SephLoopColors.Border)

                if (visibleVideos.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(210.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(when (selectedTab) {
                                CreatorTab.SAVED -> Icons.Outlined.BookmarkBorder
                                CreatorTab.REPOSTS -> Icons.Outlined.Repeat
                                else -> Icons.Outlined.VideoLibrary
                            }, null, tint = ProfileMuted, modifier = Modifier.size(34.dp))
                            Spacer(Modifier.height(8.dp))
                            Text(when (selectedTab) {
                                CreatorTab.VIDEOS -> "Your published posts will appear here."
                                CreatorTab.REPOSTS -> "Posts you repost will appear here."
                                CreatorTab.LIKED -> "Posts you like will appear here."
                                CreatorTab.SAVED -> "Posts you save will appear here."
                            }, color = ProfileMuted)
                            TextButton(
                                enabled = !refreshingVideoSection,
                                onClick = {
                                    refreshingVideoSection = true
                                    scope.launch {
                                        val currentId = userId ?: return@launch
                                        try {
                                            when (selectedTab) {
                                                CreatorTab.VIDEOS -> withContext(Dispatchers.IO) { creatorRepo.loadVideos(currentId) }.also {
                                                    videos = it
                                                    OfflineCache.saveProfileVideos(currentId, it)
                                                }
                                                CreatorTab.REPOSTS -> reposts = withContext(Dispatchers.IO) { creatorRepo.loadReposted(currentId) }
                                                CreatorTab.LIKED -> likedVideos = withContext(Dispatchers.IO) { creatorRepo.loadLiked(currentId) }
                                                CreatorTab.SAVED -> savedVideos = withContext(Dispatchers.IO) { creatorRepo.loadSavedVideos() }
                                            }
                                        } catch (_: Exception) {
                                            notice = "This section is unavailable right now. Try again."
                                        } finally {
                                            refreshingVideoSection = false
                                        }
                                    }
                                }
                            ) {
                                if (refreshingVideoSection) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Retry")
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        visibleVideos.chunked(3).forEach { rowVideos ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            rowVideos.forEach { video ->
                                Box(Modifier.weight(1f).aspectRatio(0.75f)
                                    .background(ProfileSurface)
                                    .clickable { selectedGalleryVideo = video }) {
                                    if (!video.thumbnailUrl.isNullOrBlank()) AsyncImage(
                                        video.thumbnailUrl, "Video thumbnail", Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop)
                                    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.VideoLibrary, null, tint = ProfileMuted)
                                    }
                                    if (video.mediaType == "video") {
                                        Row(
                                            Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Canvas(Modifier.size(14.dp).shadow(2.dp, CircleShape)) {
                                                val triangle = Path().apply {
                                                    moveTo(size.width * 0.18f, size.height * 0.10f)
                                                    lineTo(size.width * 0.84f, size.height * 0.50f)
                                                    lineTo(size.width * 0.18f, size.height * 0.90f)
                                                    close()
                                                }
                                                drawPath(
                                                    triangle,
                                                    SephLoopColors.OnMedia,
                                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.1.dp.toPx())
                                                )
                                            }
                                            Text(
                                                formatProfileCount(video.viewCount),
                                                color = SephLoopColors.OnMedia,
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    shadow = Shadow(SephLoopColors.SephDark.copy(alpha = 0.95f), Offset(0f, 1f), 3f)
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                                repeat(3 - rowVideos.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editOpen) AlertDialog(
        onDismissRequest = { if (!saving) editOpen = false },
        title = { Text("Edit profile") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(displayName, { displayName = it }, label = { Text("Display name") }, singleLine = true)
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it.removePrefix("@").lowercase().filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' }.take(30) },
                    label = { Text("Username") },
                    prefix = { Text("@") },
                    supportingText = { Text("3–30 characters. Letters, numbers and underscores only.") },
                    singleLine = true
                )
                OutlinedTextField(bio, { bio = it }, label = { Text("Bio") }, minLines = 3)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Private account"); Switch(isPrivate, { isPrivate = it })
                }
                OutlinedButton(onClick = { avatarPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Upload profile photo")
                }
                OutlinedButton(onClick = { coverPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Upload profile cover")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && userId != null, onClick = {
                val id = userId ?: return@TextButton
                saving = true
                scope.launch {
                    try {
                        ProfileRepository().updateProfile(id, displayName.trim().ifBlank { null },
                            bio.trim().ifBlank { null }, avatarUrl.ifBlank { null }, isPrivate, username)
                        SupabaseClientProvider.client.from("profiles").update({
                            set("cover_url", coverUrl.ifBlank { null })
                        }) { filter { eq("id", id) } }
                        profile = ProfileRepository().getProfile(id)
                        notice = "Profile updated."
                        editOpen = false
                    } catch (e: Exception) {
                        val message = e.message.orEmpty()
                        error = if (message.contains("duplicate key", true) || message.contains("unique", true))
                            "That username is already taken. Choose another one."
                        else message.ifBlank { "Unable to save profile." }
                    }
                    finally { saving = false }
                }
            }) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(onClick = { editOpen = false }, enabled = !saving) { Text("Cancel") } }
    )

    selectedGalleryVideo?.let { video ->
        SharedProfileVideoViewer(
            videos = visibleVideos,
            initialVideo = video,
            currentUserId = userId,
            currentProfile = profile,
            onDismiss = { selectedGalleryVideo = null },
            onDeleteVideo = { selected ->
                selectedGalleryVideo = null
                pendingDeletion = selected
            },
            onAddToPlaylist = { selected ->
                selectedGalleryVideo = null
                videoToAddToPlaylist = selected
            },
            onCreatorSelected = onCreatorSelected,
            onOpenHashtag = onOpenHashtag,
            onUseSound = onUseSound
        )
    }

    managePlaylist?.let { playlist ->
        AlertDialog(
            onDismissRequest = { managePlaylist = null },
            title = { Text("Manage playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(managePlaylistTitle, { managePlaylistTitle = it }, label = { Text("Playlist name") })
                    OutlinedTextField(managePlaylistDescription, { managePlaylistDescription = it }, label = { Text("Description") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Public playlist", modifier = Modifier.weight(1f))
                        Switch(managePlaylistPublic, { managePlaylistPublic = it })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { scope.launch {
                    runCatching {
                        creatorRepo.updatePlaylist(playlist.id, managePlaylistTitle, managePlaylistDescription, managePlaylistPublic)
                        playlists = creatorRepo.loadPlaylists(userId!!)
                    }.onFailure { error = it.message ?: "Unable to update playlist." }
                    managePlaylist = null
                } }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { scope.launch {
                        runCatching {
                            creatorRepo.deletePlaylist(playlist.id)
                            playlists = creatorRepo.loadPlaylists(userId!!)
                            if (selectedPlaylist?.id == playlist.id) { selectedPlaylist = null; playlistVideos = emptyList() }
                        }.onFailure { error = it.message ?: "Unable to delete playlist." }
                        managePlaylist = null
                    } }) { Text("Delete") }
                    TextButton(onClick = { managePlaylist = null }) { Text("Close") }
                }
            }
        )
    }
    if (showPlaylistDialog) AlertDialog(
        onDismissRequest = { showPlaylistDialog = false },
        title = { Text("Create playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(playlistTitle, { playlistTitle = it }, label = { Text("Playlist name") })
                OutlinedTextField(playlistDescription, { playlistDescription = it }, label = { Text("Description (optional)") })
            }
        },
        confirmButton = {
            TextButton(enabled = playlistTitle.isNotBlank(), onClick = {
                scope.launch {
                    try {
                        creatorRepo.createPlaylist(userId!!, playlistTitle, playlistDescription)
                        playlists = creatorRepo.loadPlaylists(userId!!)
                        playlistTitle = ""; playlistDescription = ""; showPlaylistDialog = false
                    } catch (e: Exception) { error = e.message ?: "Unable to create playlist." }
                }
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = { showPlaylistDialog = false }) { Text("Cancel") } }
    )

    if (showHighlightDialog) AlertDialog(
        onDismissRequest = { showHighlightDialog = false },
        title = { Text("Create story highlight") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(highlightTitle, { highlightTitle = it }, label = { Text("Highlight name") })
                Text("Available stories: ${activeStories.size}", color = ProfileMuted)
                Text("Stories are saved to your profile highlights. Add a story first if this list is empty.",
                    color = ProfileMuted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = highlightTitle.isNotBlank() && activeStories.isNotEmpty(), onClick = {
                scope.launch {
                    try {
                        creatorRepo.createHighlight(userId!!, highlightTitle,
                            activeStories.map { it.id })
                        highlights = creatorRepo.loadHighlights(userId!!)
                        highlightTitle = ""; showHighlightDialog = false
                    } catch (e: Exception) { error = e.message ?: "Unable to create highlight." }
                }
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = { showHighlightDialog = false }) { Text("Cancel") } }
    )

    showAnalytics.takeIf { it }?.let {
        CreatorAnalyticsDialog(analytics, videos, dailyAnalytics, analyticsDays, onRangeSelected = { days ->
            analyticsDays = days
            scope.launch {
                val id = userId ?: return@launch
                val end = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
                runCatching { dailyAnalytics = creatorRepo.loadDailyAnalytics(id, end.minusDays(days.toLong() - 1).toString(), end.toString()) }
                    .onFailure { error = it.message ?: "Unable to load analytics history." }
            }
        }, onDismiss = { showAnalytics = false })
    }
    showQr.takeIf { it }?.let {
        val handle = profile?.username ?: "sephloop"
        QrProfileDialog(handle, onDismiss = { showQr = false })
    }
    peopleDialog?.let { label ->
        val list = if (label == "Followers") followers else following
        AlertDialog(
            onDismissRequest = { peopleDialog = null },
            title = { Text(label) },
            text = {
                if (list.isEmpty()) Text("No ${label.lowercase()} to show yet.")
                else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list) { person ->
                        Row(Modifier.fillMaxWidth().clickable { peopleDialog = null; onCreatorSelected(person.profile) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (!person.profile.avatarUrl.isNullOrBlank()) AsyncImage(
                                person.profile.avatarUrl, null, Modifier.size(42.dp).clip(CircleShape),
                                contentScale = ContentScale.Crop)
                            else Box(Modifier.size(42.dp).clip(CircleShape).background(ProfileSurface),
                                contentAlignment = Alignment.Center) {
                                Text(person.profile.username.take(1).uppercase(), color = ProfileText)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(person.profile.displayName?.ifBlank { null } ?: "@${person.profile.username}",
                                    color = ProfileText)
                                Text("@${person.profile.username}", color = ProfileMuted,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { peopleDialog = null }) { Text("Close") } }
        )
    }
    selectedStory?.let { story ->
        AlertDialog(
            onDismissRequest = { selectedStory = null },
            title = { Text("Your story") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (story.mediaType == "video") CreatorStoryVideo(story.mediaUrl)
                    else AsyncImage(story.mediaUrl, "Your story",
                        Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop)
                    story.caption?.let { Text(it) }
                    Text("Stories expire after 24 hours.", color = ProfileMuted,
                        style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        scope.launch {
                            runCatching {
                                creatorRepo.deleteStory(story.id)
                                activeStories = creatorRepo.loadActiveStories(userId!!)
                                highlights = creatorRepo.loadHighlights(userId!!)
                                selectedStory = null
                                notice = "Story deleted."
                            }.onFailure { error = it.message ?: "Unable to delete story." }
                        }
                    }) { Text("Delete story") }
                    TextButton(onClick = { selectedStory = null }) { Text("Close") }
                }
            }
        )
    }
    showStoryPreview?.let { highlight ->
        AlertDialog(
            onDismissRequest = { showStoryPreview = null },
            title = { Text(highlight.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    highlight.stories.forEach { story ->
                        if (story.mediaType == "video") CreatorStoryVideo(story.mediaUrl, Modifier.height(220.dp))
                        else AsyncImage(story.mediaUrl, "Story", Modifier.fillMaxWidth().height(180.dp)
                            .clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                        story.caption?.let { Text(it) }
                    }
                    if (highlight.stories.isEmpty()) Text("No stories in this highlight.")
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        manageHighlight = highlight
                        manageHighlightTitle = highlight.title
                    }) { Text("Edit") }
                    TextButton(onClick = {
                        scope.launch {
                            runCatching {
                                creatorRepo.deleteHighlight(highlight.id)
                                highlights = creatorRepo.loadHighlights(userId!!)
                                showStoryPreview = null
                                notice = "Highlight deleted."
                            }.onFailure { error = it.message ?: "Unable to delete highlight." }
                        }
                    }) { Text("Delete") }
                    TextButton(onClick = { showStoryPreview = null }) { Text("Close") }
                }
            }
        )
    }
    manageHighlight?.let { highlight ->
        AlertDialog(
            onDismissRequest = { manageHighlight = null },
            title = { Text("Edit highlight") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(manageHighlightTitle, { manageHighlightTitle = it },
                        label = { Text("Highlight name") }, singleLine = true)
                    Text("Stories in this highlight", fontWeight = FontWeight.SemiBold)
                    highlight.stories.forEach { story ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(story.caption?.ifBlank { null } ?: "Story", color = ProfileText,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        creatorRepo.removeStoryFromHighlight(highlight.id, story.id)
                                        highlights = creatorRepo.loadHighlights(userId!!)
                                        manageHighlight = highlights.firstOrNull { it.id == highlight.id }
                                            ?: run { manageHighlight = null; null }
                                    }.onFailure { error = it.message ?: "Unable to remove story." }
                                }
                            }) { Text("Remove") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching {
                            creatorRepo.renameHighlight(highlight.id, manageHighlightTitle)
                            highlights = creatorRepo.loadHighlights(userId!!)
                            showStoryPreview = highlights.firstOrNull { it.id == highlight.id }
                        }.onFailure { error = it.message ?: "Unable to rename highlight." }
                        manageHighlight = null
                    }
                }, enabled = manageHighlightTitle.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { manageHighlight = null }) { Text("Cancel") } }
        )
    }
    videoToAddToPlaylist?.let { video ->
        AlertDialog(onDismissRequest = { videoToAddToPlaylist = null }, title = { Text("Add to playlist") },
            text = {
                if (playlists.isEmpty()) Text("Create a playlist first.")
                else Column {
                    playlists.forEach { playlist ->
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    creatorRepo.addVideoToPlaylist(playlist.id, video.id)
                                    playlists = creatorRepo.loadPlaylists(userId!!)
                                    notice = "Added to " + playlist.title
                                    videoToAddToPlaylist = null
                                } catch (e: Exception) { error = e.message ?: "Unable to add video." }
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text(playlist.title) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { videoToAddToPlaylist = null }) { Text("Close") } })
    }
    pendingDeletion?.let { video ->
        AlertDialog(
            onDismissRequest = { if (!deletingVideo) pendingDeletion = null },
            title = { Text("Delete this video?") },
            text = { Text("This video will be permanently deleted.") },
            confirmButton = {
                TextButton(enabled = !deletingVideo, onClick = {
                    deletingVideo = true
                    scope.launch {
                        try {
                            VideoUploadRepository().deleteVideo(video.id)
                            videos = videos.filterNot { it.id == video.id }
                            pendingDeletion = null; notice = "Video deleted"
                        } catch (e: Exception) { error = e.message ?: "Unable to delete video." }
                        finally { deletingVideo = false }
                    }
                }) { Text(if (deletingVideo) "Deleting…" else "Delete", color = SephLoopColors.SephPink) }
            },
            dismissButton = { TextButton(onClick = { pendingDeletion = null }) { Text("Cancel") } }
        )
    }
    if (notice == "Video deleted") {
        Snackbar(
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            containerColor = SephLoopColors.DarkSurface,
            contentColor = SephLoopColors.SephWhite
        ) { Text("Video deleted") }
    }
    }
    }
}


@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun SharedProfileVideoViewer(
    videos: List<Video>,
    initialVideo: Video,
    currentUserId: String?,
    currentProfile: Profile?,
    onDismiss: () -> Unit,
    onDeleteVideo: ((Video) -> Unit)?,
    onAddToPlaylist: ((Video) -> Unit)?,
    onCreatorSelected: (Profile) -> Unit = {},
    onOpenHashtag: (String) -> Unit = {},
    onUseSound: (String) -> Unit = {},
    commentingProfile: Profile? = currentProfile
) {
    val context = LocalContext.current
    val settingsPrefs = remember(context) {
        context.getSharedPreferences("sephloop_settings", Context.MODE_PRIVATE)
    }
    var dataSaverEnabled by remember(settingsPrefs) {
        mutableStateOf(settingsPrefs.getBoolean("data_saver", false))
    }
    DisposableEffect(settingsPrefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "data_saver") dataSaverEnabled = prefs.getBoolean("data_saver", false)
        }
        settingsPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { settingsPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var publicMediaDataSourceFactory by remember { mutableStateOf<DataSource.Factory?>(null) }
    var mediaCacheReady by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        try {
            publicMediaDataSourceFactory = withContext(Dispatchers.IO) {
                runCatching { VideoMediaCache.dataSourceFactory(context) }.getOrNull()
            }
        } finally {
            mediaCacheReady = true
        }
    }
    var video by remember { mutableStateOf(initialVideo) }
    val scope = rememberCoroutineScope()
    val interactions = remember { VideoInteractionRepository() }
    var playbackUrl by remember(video.id) { mutableStateOf(video.playbackUrl) }
    var appliedDataSaver by remember(video.id) { mutableStateOf(false) }
    var imageUrl by remember(video.id) { mutableStateOf(video.thumbnailUrl ?: video.playbackUrl) }
    var imageLoading by remember(video.id) { mutableStateOf(video.mediaType == "image" && video.thumbnailUrl.isNullOrBlank() && video.playbackUrl.isNullOrBlank()) }
    var imageRetryKey by remember(video.id) { mutableStateOf(0) }
    var imageRefreshAttempted by remember(video.id) { mutableStateOf(false) }
    var loadError by remember(video.id) { mutableStateOf<String?>(null) }
    var loading by remember(video.id) { mutableStateOf(video.mediaType == "video" && video.playbackUrl.isNullOrBlank()) }
    var liked by remember(video.id) { mutableStateOf(false) }
    var bookmarked by remember(video.id) { mutableStateOf(false) }
    var reposted by remember(video.id) { mutableStateOf(false) }
    var followStatus by remember(video.id) { mutableStateOf(FollowStatus.NONE) }
    var followBusy by remember(video.id) { mutableStateOf(false) }
    var likeCount by remember(video.id) { mutableStateOf(video.likeCount.toLong()) }
    var commentCount by remember(video.id) { mutableStateOf(video.commentCount.toLong()) }
    var bookmarkCount by remember(video.id) { mutableStateOf(video.bookmarkCount.toLong()) }
    var showComments by remember(video.id) { mutableStateOf(false) }
    var playing by remember(video.id) { mutableStateOf(true) }
    var actionBusy by remember(video.id) { mutableStateOf(false) }
    var likePopped by remember(video.id) { mutableStateOf(false) }
    val likeScale by animateFloatAsState(
        targetValue = if (likePopped) 1.2f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "profile-viewer-like-pop"
    )
    LaunchedEffect(likePopped) {
        if (likePopped) {
            delay(150L)
            likePopped = false
        }
    }
    var downloadBusy by remember(video.id) { mutableStateOf(false) }
    var downloadProgress by remember(video.id) { mutableStateOf(0f) }
    var downloadStage by remember(video.id) { mutableStateOf<String?>(null) }
    var notice by remember(video.id) { mutableStateOf<String?>(null) }
    var showVideoOptions by remember(video.id) { mutableStateOf(false) }
    var captionExpanded by remember(video.id) { mutableStateOf(false) }
    var playbackRefreshAttempted by remember(video.id) { mutableStateOf(false) }
    var playbackRetryKey by remember(video.id) { mutableStateOf(0) }

    LaunchedEffect(video.id, currentUserId) {
        val id = currentUserId ?: return@LaunchedEffect
        liked = runCatching { interactions.isLiked(video.id, id) }.getOrDefault(false)
        bookmarked = runCatching { interactions.isBookmarked(video.id, id) }.getOrDefault(false)
        reposted = runCatching { CreatorProfileRepository().isReposted(id, video.id) }.getOrDefault(false)
        val creatorId = video.creator?.id
        if (!creatorId.isNullOrBlank() && creatorId != id) {
            followStatus = runCatching { FollowRepository().getStatus(id, creatorId) }
                .getOrDefault(FollowStatus.NONE)
        }
    }

    LaunchedEffect(video.id, video.mediaType, imageRetryKey) {
        if (video.mediaType != "image") return@LaunchedEffect
        if (imageUrl.isNullOrBlank()) imageLoading = true
        try {
            imageUrl = withContext(Dispatchers.IO) {
                VideoPlaybackRepository().refreshThumbnailUrl(video.id)
            }
        } catch (_: Exception) {
            // Keep the existing image URL if a refresh is temporarily unavailable.
        } finally {
            imageLoading = false
        }
    }

    LaunchedEffect(video.id, playbackUrl, playbackRetryKey, dataSaverEnabled) {
        if (
            video.mediaType == "video" &&
            (playbackUrl.isNullOrBlank() || appliedDataSaver != dataSaverEnabled)
        ) {
            loading = true
            try {
                playbackUrl = withContext(Dispatchers.IO) {
                    VideoPlaybackRepository().refreshPlaybackUrl(video.id, dataSaverEnabled)
                }
                appliedDataSaver = dataSaverEnabled
                playbackRefreshAttempted = false
                loadError = null
            } catch (e: Exception) {
                loadError = "This video is unavailable. Check your connection and try again."
            } finally {
                loading = false
            }
        }
    }

    val mediaSourceFactory = remember(video.visibility, publicMediaDataSourceFactory) {
        if (video.visibility == "public") {
            publicMediaDataSourceFactory?.let { DefaultMediaSourceFactory(it) }
        } else null
    }

    val player = com.sephloop.app.video.rememberSharedVideoPlayer(
        playerKey = video.id,
        mediaUri = playbackUrl.takeIf { video.mediaType == "video" },
        active = video.mediaType == "video" &&
            (video.visibility != "public" || mediaCacheReady),
        shouldPlay = playing,
        mediaSourceFactory = mediaSourceFactory,
        cacheKey = "${video.id}:${if (dataSaverEnabled) "data-saver" else "normal"}",
        onPlayerError = {
            if (!playbackRefreshAttempted) {
                playbackRefreshAttempted = true
                loading = true
                scope.launch {
                    try {
                        playbackUrl = withContext(Dispatchers.IO) {
                            VideoPlaybackRepository().refreshPlaybackUrl(video.id, dataSaverEnabled)
                        }
                        appliedDataSaver = dataSaverEnabled
                        loadError = null
                    } catch (_: Exception) {
                        loadError = "This video could not be played. Try again."
                    } finally {
                        loading = false
                    }
                }
            } else {
                loadError = "This video could not be played. Try again."
            }
        }
    )


    fun handleDoubleTapLike() {
        val id = currentUserId
        if (id == null) {
            notice = "Sign in to like this video."
        } else if (!actionBusy && !liked) {
            actionBusy = true
            likePopped = true
            scope.launch {
                try {
                    val wasLiked = liked
                    val nowLiked = withContext(Dispatchers.IO) {
                        interactions.toggleLike(video.id, id)
                    }
                    liked = nowLiked
                    if (nowLiked != wasLiked) {
                        likeCount = (likeCount + if (nowLiked) 1 else -1).coerceAtLeast(0)
                    }
                } catch (exception: Exception) {
                    notice = exception.message ?: "Unable to update your like. Please try again."
                } finally {
                    actionBusy = false
                }
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(video.id, lifecycleOwner) {
        var visibleMs = 0L
        while (isActive && visibleMs < 3_000L) {
            delay(100L)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                visibleMs += 100L
            }
        }
        if (isActive && visibleMs >= 3_000L) {
            runCatching {
                interactions.recordView(video.id, UUID.randomUUID().toString())
            }
        }
    }

    LaunchedEffect(video.id, currentUserId, player, lifecycleOwner) {
        if (video.mediaType != "video" || player == null || currentUserId == null) {
            return@LaunchedEffect
        }
        var lastPositionMs = player.currentPosition.coerceAtLeast(0L)
        var lastObservedPositionMs = lastPositionMs
        var unreportedWatchMs = 0L
        try {
            while (isActive) {
                if (
                    player.isPlaying &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) {
                    val positionMs = player.currentPosition.coerceAtLeast(0L)
                    val durationMs = player.duration.takeIf { it > 0L }
                        ?: (video.durationSeconds * 1_000.0).toLong()
                    val loopCompleted = lastObservedPositionMs > positionMs + 1_500L &&
                        durationMs > 0L && lastObservedPositionMs >= durationMs - 3_000L
                    if (loopCompleted) {
                        val finalSegmentMs = (durationMs - lastObservedPositionMs).coerceAtLeast(0L)
                        val watchedMs = unreportedWatchMs + finalSegmentMs
                        if (watchedMs > 0L) {
                            runCatching {
                                interactions.recordWatch(video.id, watchedMs / 1_000.0, completed = true)
                            }
                        }
                        unreportedWatchMs = 0L
                        lastPositionMs = positionMs
                    } else if (lastObservedPositionMs > positionMs + 1_500L) {
                        // A manual seek backwards is not a completed watch.
                        lastPositionMs = positionMs
                    } else {
                        unreportedWatchMs += (positionMs - lastPositionMs).coerceIn(0L, 2_500L)
                        lastPositionMs = positionMs
                        if (unreportedWatchMs >= 10_000L) {
                            runCatching {
                                interactions.recordWatch(video.id, unreportedWatchMs / 1_000.0)
                            }
                            unreportedWatchMs = 0L
                        }
                    }
                    lastObservedPositionMs = positionMs
                } else {
                    lastPositionMs = player.currentPosition.coerceAtLeast(0L)
                    lastObservedPositionMs = lastPositionMs
                }
                delay(2_000L)
            }
        } finally {
            val pendingWatchMs = unreportedWatchMs
            if (pendingWatchMs > 0L) {
                withContext(NonCancellable) {
                    runCatching {
                        interactions.recordWatch(video.id, pendingWatchMs / 1_000.0)
                    }
                }
            }
        }
    }

    fun startVideoDownload() {
        if (downloadBusy) return
        downloadBusy = true
        downloadProgress = 0f
        downloadStage = "preparing"
        notice = "Preparing branded download…"
        scope.launch {
            try {
                VideoGallerySaver().save(context, video) { downloaded, total ->
                    scope.launch(Dispatchers.Main) {
                        if (downloadBusy) {
                            downloadStage = "saving"
                            downloadProgress = if (total > 0L) {
                                (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            } else 0f
                            notice = if (total > 0L) {
                                "Saving to gallery… ${(downloadProgress * 100).toInt()}%"
                            } else "Saving to gallery…"
                        }
                    }
                }
                downloadProgress = 1f
                downloadStage = "saved"
                notice = if (video.mediaType == "image") "Photo saved to your gallery."
                    else "Branded video saved to your gallery."
            } catch (exception: kotlinx.coroutines.CancellationException) {
                throw exception
            } catch (exception: Exception) {
                downloadStage = "error"
                notice = exception.message ?: "Unable to save this media. Please try again."
            } finally {
                downloadBusy = false
            }
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVideoDownload()
        else {
            downloadStage = "error"
            notice = "Allow storage access to save media on this Android version."
        }
    }

    fun requestVideoDownload() {
        if (currentUserId == null) {
            notice = "Sign in to download this media."
        } else if (
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            startVideoDownload()
        }
    }

    BackHandler(onBack = onDismiss)
    Box(
            Modifier.fillMaxSize().background(SephLoopColors.SephDark)
                .pointerInput(videos, video.id) {
                    var verticalDistance = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, dragAmount -> verticalDistance += dragAmount },
                        onDragEnd = {
                            if (abs(verticalDistance) > 70f) {
                                val currentIndex = videos.indexOfFirst { it.id == video.id }
                                val nextIndex = if (verticalDistance < 0f) currentIndex + 1 else currentIndex - 1
                                if (nextIndex in videos.indices) video = videos[nextIndex]
                            }
                            verticalDistance = 0f
                        },
                        onDragCancel = { verticalDistance = 0f }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            when {
                video.mediaType == "image" && imageLoading -> CircularProgressIndicator(color = ProfileAccent)
                video.mediaType == "image" && imageUrl.isNullOrBlank() -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("This photo is unavailable.", color = SephLoopColors.OnMedia)
                    TextButton(onClick = {
                        imageRefreshAttempted = false
                        imageRetryKey++
                    }) {
                        Text("Retry", color = SephLoopColors.OnMedia)
                    }
                }
                video.mediaType == "image" -> AsyncImage(
                    model = imageUrl,
                    contentDescription = video.caption ?: "Post image",
                    modifier = Modifier.fillMaxSize().pointerInput(video.id) {
                        detectTapGestures(onDoubleTap = { handleDoubleTapLike() })
                    },
                    contentScale = ContentScale.Crop,
                    onError = {
                        if (!imageRefreshAttempted) {
                            imageRefreshAttempted = true
                            imageUrl = null
                            imageRetryKey++
                        }
                    }
                )
                loading || (
                    video.mediaType == "video" &&
                        video.visibility == "public" &&
                        !mediaCacheReady
                    ) -> CircularProgressIndicator(color = ProfileAccent)
                loadError != null || player == null -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(loadError ?: "This video is unavailable.", color = SephLoopColors.OnMedia)
                    TextButton(onClick = {
                        playbackRefreshAttempted = false
                        loadError = null
                        loading = true
                        playbackUrl = null
                        playbackRetryKey++
                    }) { Text("Retry", color = SephLoopColors.OnMedia) }
                }
                else -> com.sephloop.app.video.SharedVideoSurface(
                    player = player,
                    modifier = Modifier.fillMaxSize(),
                    onTap = { playing = !playing },
                    onDoubleTap = { handleDoubleTapLike() }
                )
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopStart).padding(
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                    start = 12.dp
                ).background(SephLoopColors.SephDark.copy(alpha = 0.58f), CircleShape)
            ) {
                Icon(Icons.Outlined.ArrowBack, contentDescription = "Close video", tint = SephLoopColors.OnMedia)
            }

            Column(
                modifier = Modifier.align(Alignment.CenterEnd).padding(
                    end = 8.dp,
                    top = 44.dp,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 34.dp
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(15.dp)
            ) {
                val creator = video.creator
                if (creator != null && currentUserId != creator.id) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier.size(42.dp).clip(CircleShape)
                                .background(SephLoopColors.SephDarkSoft)
                                .clickable {
                                    onCreatorSelected(
                                        Profile(
                                            id = creator.id,
                                            username = creator.username,
                                            displayName = creator.displayName,
                                            avatarUrl = creator.avatarUrl,
                                            isVerified = creator.isVerified
                                        )
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (!creator.avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = creator.avatarUrl,
                                    contentDescription = "Open @${creator.username}",
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Text(creator.username.take(1).uppercase(), color = SephLoopColors.OnMedia,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                        IconButton(
                            enabled = !followBusy,
                            onClick = {
                                val id = currentUserId
                                if (id == null) {
                                    notice = "Sign in to follow @${creator.username}."
                                    return@IconButton
                                }
                                followBusy = true
                                scope.launch {
                                    try {
                                        val repository = FollowRepository()
                                        val nextStatus = withContext(Dispatchers.IO) {
                                            when (followStatus) {
                                                FollowStatus.FOLLOWING -> {
                                                    repository.unfollow(id, creator.id)
                                                    FollowStatus.NONE
                                                }
                                                FollowStatus.REQUESTED -> {
                                                    repository.cancelRequest(id, creator.id)
                                                    FollowStatus.NONE
                                                }
                                                FollowStatus.NONE -> repository.followOrRequest(id, creator.id)
                                            }
                                        }
                                        followStatus = nextStatus
                                        notice = when (nextStatus) {
                                            FollowStatus.FOLLOWING -> "Following @${creator.username}."
                                            FollowStatus.REQUESTED -> "Follow request sent to @${creator.username}."
                                            FollowStatus.NONE -> "You are no longer following @${creator.username}."
                                        }
                                    } catch (exception: Exception) {
                                        notice = exception.message ?: "Unable to update follow status."
                                    } finally {
                                        followBusy = false
                                    }
                                }
                            }
                        ) {
                            Icon(
                                when (followStatus) {
                                    FollowStatus.FOLLOWING -> Icons.Outlined.Check
                                    FollowStatus.REQUESTED -> Icons.Outlined.PersonAddAlt1
                                    FollowStatus.NONE -> Icons.Outlined.PersonAddAlt1
                                },
                                contentDescription = when (followStatus) {
                                    FollowStatus.FOLLOWING -> "Following @${creator.username}"
                                    FollowStatus.REQUESTED -> "Cancel follow request to @${creator.username}"
                                    FollowStatus.NONE -> "Follow @${creator.username}"
                                },
                                tint = if (followStatus == FollowStatus.FOLLOWING) SephLoopColors.MediaAccent
                                    else SephLoopColors.OnMedia,
                                modifier = Modifier.size(25.dp)
                            )
                        }
                        Text(
                            when (followStatus) {
                                FollowStatus.FOLLOWING -> "Following"
                                FollowStatus.REQUESTED -> "Requested"
                                FollowStatus.NONE -> "Follow"
                            },
                            color = SephLoopColors.OnMedia,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(enabled = !actionBusy, onClick = {
                        val id = currentUserId
                        if (id == null) {
                            notice = "Sign in to like this video."
                            return@IconButton
                        }
                        actionBusy = true
                        likePopped = true
                        scope.launch {
                            try {
                                val wasLiked = liked
                                val nowLiked = withContext(Dispatchers.IO) {
                                    interactions.toggleLike(video.id, id)
                                }
                                liked = nowLiked
                                if (nowLiked != wasLiked) {
                                    likeCount = (likeCount + if (nowLiked) 1 else -1).coerceAtLeast(0)
                                }
                            } catch (exception: Exception) {
                                notice = exception.message ?: "Unable to update your like. Please try again."
                            } finally { actionBusy = false }
                        }
                    }) {
                        Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (liked) "Unlike video" else "Like video",
                            tint = if (liked) SephLoopColors.MediaAccent else SephLoopColors.OnMedia,
                            modifier = Modifier.size(34.dp).graphicsLayer {
                                scaleX = likeScale
                                scaleY = likeScale
                            })
                    }
                    Text(formatProfileCount(likeCount), color = SephLoopColors.OnMedia, style = MaterialTheme.typography.labelSmall)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = { showComments = true }) {
                        Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "Comments",
                            tint = SephLoopColors.OnMedia, modifier = Modifier.size(32.dp))
                    }
                    Text(formatProfileCount(commentCount), color = SephLoopColors.OnMedia, style = MaterialTheme.typography.labelSmall)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(enabled = !actionBusy, onClick = {
                        val id = currentUserId
                        if (id == null) {
                            notice = "Sign in to save this video."
                            return@IconButton
                        }
                        actionBusy = true
                        scope.launch {
                            try {
                                val wasBookmarked = bookmarked
                                val nowBookmarked = withContext(Dispatchers.IO) {
                                    interactions.toggleBookmark(video.id, id)
                                }
                                bookmarked = nowBookmarked
                                if (nowBookmarked != wasBookmarked) {
                                    bookmarkCount = (bookmarkCount + if (nowBookmarked) 1 else -1).coerceAtLeast(0)
                                }
                            } catch (exception: Exception) {
                                notice = exception.message ?: "Unable to update saved videos."
                            } finally { actionBusy = false }
                        }
                    }) {
                        Icon(if (bookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = if (bookmarked) "Remove saved video" else "Save video",
                            tint = if (bookmarked) SephLoopColors.MediaAccent else SephLoopColors.OnMedia,
                            modifier = Modifier.size(30.dp))
                    }
                    Text(formatProfileCount(bookmarkCount), color = SephLoopColors.OnMedia,
                        style = MaterialTheme.typography.labelSmall)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(enabled = !actionBusy, onClick = {
                        val id = currentUserId
                        if (id == null) {
                            notice = "Sign in to repost this video."
                            return@IconButton
                        }
                        actionBusy = true
                        scope.launch {
                            try {
                                val wasReposted = reposted
                                withContext(Dispatchers.IO) {
                                    CreatorProfileRepository().toggleRepost(id, video.id, wasReposted)
                                }
                                reposted = !wasReposted
                                notice = if (reposted) "Video reposted." else "Repost removed."
                            } catch (exception: Exception) {
                                notice = exception.message ?: "Unable to update your repost."
                            } finally { actionBusy = false }
                        }
                    }) {
                        Icon(Icons.Outlined.Repeat,
                            contentDescription = if (reposted) "Remove repost" else "Repost video",
                            tint = if (reposted) SephLoopColors.MediaAccent else SephLoopColors.OnMedia,
                            modifier = Modifier.size(30.dp))
                    }
                    Text(if (reposted) "Reposted" else "Repost", color = SephLoopColors.OnMedia,
                        style = MaterialTheme.typography.labelSmall)
                }
                IconButton(enabled = !downloadBusy, onClick = { requestVideoDownload() }) {
                    if (downloadBusy) CircularProgressIndicator(
                        Modifier.size(22.dp),
                        color = SephLoopColors.OnMedia,
                        strokeWidth = 2.dp
                    ) else Icon(
                        Icons.Outlined.Download,
                        contentDescription = "Download",
                        tint = SephLoopColors.OnMedia,
                        modifier = Modifier.size(32.dp)
                    )
                }
                IconButton(onClick = { showVideoOptions = true }) {
                    FeedProfileShareIcon()
                }
            }

            Column(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(0.78f)
                    .padding(
                        start = 16.dp,
                        end = 8.dp,
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.clickable {
                        video.creator?.let { creator ->
                            onCreatorSelected(
                                Profile(
                                    id = creator.id,
                                    username = creator.username,
                                    displayName = creator.displayName,
                                    avatarUrl = creator.avatarUrl,
                                    isVerified = creator.isVerified
                                )
                            )
                        }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "@${video.creator?.username ?: currentProfile?.username.orEmpty()}",
                        color = SephLoopColors.OnMedia,
                        fontWeight = FontWeight.Bold
                    )
                    if (video.creator?.isVerified == true) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = "Verified creator",
                            tint = SephLoopColors.OnMedia,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                video.caption?.takeIf { it.isNotBlank() }?.let { caption ->
                    val visibleCaption = if (!captionExpanded && caption.length > 120) {
                        caption.take(117).trimEnd() + "… more"
                    } else caption
                    val annotatedCaption = remember(video.id, visibleCaption) {
                        androidx.compose.ui.text.buildAnnotatedString {
                            append(visibleCaption)
                            Regex("#[A-Za-z0-9_]{1,30}").findAll(visibleCaption).forEach { match ->
                                addStringAnnotation(
                                    tag = "hashtag",
                                    annotation = match.value.removePrefix("#"),
                                    start = match.range.first,
                                    end = match.range.last + 1
                                )
                                addStyle(
                                    androidx.compose.ui.text.SpanStyle(
                                        color = SephLoopColors.SephPink,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    match.range.first,
                                    match.range.last + 1
                                )
                            }
                        }
                    }
                    androidx.compose.foundation.text.ClickableText(
                        text = annotatedCaption,
                        style = MaterialTheme.typography.bodyMedium.copy(color = SephLoopColors.OnMedia),
                        maxLines = if (captionExpanded) Int.MAX_VALUE else 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        onClick = { offset ->
                            val hashtag = annotatedCaption.getStringAnnotations("hashtag", offset, offset)
                                .firstOrNull()
                            if (hashtag != null) onOpenHashtag(hashtag.item)
                            else if (caption.length > 120) captionExpanded = !captionExpanded
                        }
                    )
                }
                if (video.mediaType == "video") {
                    Row(
                        modifier = Modifier.clickable(enabled = !video.soundId.isNullOrBlank()) {
                            video.soundId?.let(onUseSound)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Outlined.MusicNote, null, tint = SephLoopColors.OnMedia, modifier = Modifier.size(14.dp))
                        Text(
                            "Original sound · ${video.creator?.username ?: "SephLoop"}",
                            color = SephLoopColors.OnMedia,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
                notice?.let { Text(it, color = SephLoopColors.OnMedia, style = MaterialTheme.typography.labelSmall) }
                if (downloadStage == "preparing" || downloadStage == "saving") {
                    LinearProgressIndicator(
                        progress = { if (downloadStage == "saving") downloadProgress else 0.12f },
                        modifier = Modifier.fillMaxWidth(0.72f),
                        color = SephLoopColors.MediaAccent,
                        trackColor = SephLoopColors.SephGrey.copy(alpha = 0.25f)
                    )
                }
                if (downloadStage == "error") {
                    TextButton(onClick = { requestVideoDownload() }) {
                        Text("Retry download", color = SephLoopColors.OnMedia)
                    }
                }
            }
            if (video.mediaType == "video" && !playing) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = "Play video",
                    tint = SephLoopColors.OnMedia, modifier = Modifier.align(Alignment.Center).size(58.dp))
            }
        }

    if (showVideoOptions) {
        ModalBottomSheet(
            onDismissRequest = { showVideoOptions = false },
            containerColor = SephLoopColors.DarkSurface,
            contentColor = SephLoopColors.SephWhite
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Video options", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ProfileVideoOption(Icons.Outlined.Share, "Share") {
                        showVideoOptions = false
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                buildString {
                                    append("Watch this on SephLoop.")
                                    video.caption?.takeIf { it.isNotBlank() }?.let {
                                        append("\n\n")
                                        append(it)
                                    }
                                    append("\n\nsephloop://video/${video.id}")
                                }
                            )
                        }
                        runCatching { context.startActivity(Intent.createChooser(send, "Share video")) }
                    }
                    ProfileVideoOption(Icons.Outlined.Download, "Save media") {
                        showVideoOptions = false
                        requestVideoDownload()
                    }
                    if (currentUserId == video.userId && onAddToPlaylist != null && onDeleteVideo != null) {
                        ProfileVideoOption(Icons.Outlined.Add, "Add to playlist") {
                            showVideoOptions = false
                            onAddToPlaylist?.invoke(video)
                        }
                        ProfileVideoOption(Icons.Outlined.Delete, "Delete", destructive = true) {
                            showVideoOptions = false
                            onDeleteVideo?.invoke(video)
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    if (showComments) {
        CommentSectionSheet(
            video = video,
            commentCount = commentCount,
            currentUserId = currentUserId,
            currentProfile = commentingProfile,
            onDismiss = { showComments = false },
            onRequireSignIn = { notice = "Sign in to comment." },
            onCountChanged = { delta -> commentCount = (commentCount + delta).coerceAtLeast(0) }
        )
    }
}

@Composable
private fun ProfileVideoOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier.width(76.dp).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(
                    if (destructive) SephLoopColors.SephGrey.copy(alpha = 0.28f)
                    else SephLoopColors.SephDarkSoft
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label,
                tint = if (destructive) SephLoopColors.SephPink else SephLoopColors.OnMedia,
                modifier = Modifier.size(24.dp))
        }
        Text(label, color = SephLoopColors.OnMedia, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun FeedProfileShareIcon() {
    Canvas(Modifier.size(34.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.82f)
            cubicTo(size.width * 0.12f, size.height * 0.35f, size.width * 0.42f, size.height * 0.18f, size.width * 0.76f, size.height * 0.25f)
        }
        drawPath(path, SephLoopColors.OnMedia,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = size.minDimension * 0.12f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round))
        val head = Path().apply {
            moveTo(size.width * 0.58f, size.height * 0.04f)
            lineTo(size.width * 0.94f, size.height * 0.26f)
            lineTo(size.width * 0.61f, size.height * 0.48f)
            close()
        }
        drawPath(head, SephLoopColors.OnMedia)
    }
}

private fun formatProfileCount(value: Long): String = when {
    value >= 1_000_000 -> java.text.DecimalFormat("0.0").format(value / 1_000_000.0) + "M"
    value >= 10_000 -> (value / 1_000).toString() + "K"
    else -> value.toString()
}

@Composable
private fun ProfileStat(value: String, label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    if (label != "Following") Box(Modifier.width(1.dp).height(36.dp).background(SephLoopColors.SephGrey)); Column(modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = ProfileText, fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleLarge)
        Text(label, color = if (SephLoopColors.isZambezi) ProfileText else ProfileMuted, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun StoryCircle(title: String, label: String, add: Boolean, image: String? = null, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(68.dp).clickable(onClick = onClick)) {
        Box(Modifier.size(62.dp).clip(CircleShape).background(
            if (add) ProfileSurface else ProfileAccent).padding(3.dp)
            .clip(CircleShape).background(ProfileBackground).padding(3.dp)
            .clip(CircleShape).background(ProfileSurface), contentAlignment = Alignment.Center) {
            if (!image.isNullOrBlank()) AsyncImage(image, label, Modifier.fillMaxSize().clip(CircleShape),
                contentScale = ContentScale.Crop)
            else if (add) Icon(Icons.Outlined.Add, contentDescription = label, tint = ProfileAccent, modifier = Modifier.size(25.dp))
            else Text("S", color = ProfileText, style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = ProfileMuted, style = MaterialTheme.typography.labelSmall,
            maxLines = 1)
    }
}

@Composable
private fun CreatorAnalyticsDialog(
    analytics: CreatorAnalytics,
    videos: List<Video>,
    daily: List<CreatorDailyAnalytics>,
    selectedDays: Int,
    onRangeSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Creator analytics") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Account performance", color = ProfileMuted,
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 30, 90).forEach { days ->
                        FilterChip(selected = selectedDays == days, onClick = { onRangeSelected(days) },
                            label = { Text("${days}d") })
                    }
                }
                AnalyticsMetric("Video views", analytics.videoViews.toString())
                AnalyticsMetric("Likes", analytics.likes.toString())
                AnalyticsMetric("Profile views", analytics.profileViews.toString())
                AnalyticsMetric("Followers", analytics.followers.toString())
                Divider()
                Text("Daily video views", fontWeight = FontWeight.Bold)
                if (daily.isEmpty()) {
                    Text("Daily history starts from 30 December 2026. Earlier daily figures were not recorded.",
                        color = ProfileMuted, style = MaterialTheme.typography.labelSmall)
                } else {
                    val peak = (daily.maxOfOrNull { it.videoViews } ?: 1L).coerceAtLeast(1L)
                    daily.takeLast(14).forEach { item ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(item.day.takeLast(5), color = ProfileMuted,
                                style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(42.dp))
                            Box(Modifier.weight(1f).height(9.dp).clip(RoundedCornerShape(8.dp))
                                .background(ProfileSurface)) {
                                Box(Modifier.fillMaxWidth((item.videoViews.toFloat() / peak).coerceIn(0f, 1f))
                                    .height(9.dp).clip(RoundedCornerShape(8.dp)).background(ProfileAccent))
                            }
                            Text(item.videoViews.toString(), color = ProfileText,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Divider()
                Text("Top videos", fontWeight = FontWeight.Bold)
                videos.sortedByDescending { it.viewCount }.take(5).forEach { video ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(video.caption?.take(24)?.ifBlank { "Video" } ?: "Video",
                            color = ProfileText, modifier = Modifier.weight(1f))
                        Text("${video.viewCount} views", color = ProfileMuted)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
private fun AnalyticsMetric(label: String, value: String) {
    Surface(color = ProfileSurface, shape = RoundedCornerShape(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = ProfileMuted); Text(value, color = ProfileText, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun QrProfileDialog(username: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val payload = remember(username) { "sephloop://profile/$username" }
    val bitmap = remember(payload) {
        runCatching {
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 720, 720)
            Bitmap.createBitmap(720, 720, Bitmap.Config.ARGB_8888).apply {
                for (x in 0 until 720) for (y in 0 until 720) {
                    setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
                }
            }
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your SephLoop QR code") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()) {
                bitmap?.let { androidx.compose.foundation.Image(it.asImageBitmap(), "Profile QR code",
                    Modifier.size(220.dp)) }
                Spacer(Modifier.height(10.dp))
                Text("@$username", fontWeight = FontWeight.Bold)
                Text("Scan to find this profile", color = ProfileMuted,
                    style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(Intent.EXTRA_TEXT, payload)
                    }
                    context.startActivity(Intent.createChooser(send, "Share profile QR link"))
                }) { Text("Share QR link") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}