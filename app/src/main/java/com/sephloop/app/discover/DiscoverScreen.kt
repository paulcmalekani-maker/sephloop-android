package com.sephloop.app.discover
import io.github.jan.supabase.auth.auth

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.sephloop.app.data.VideoPlaybackRepository
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.FollowRepository
import com.sephloop.app.data.FeedMode
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import com.sephloop.app.data.OfflineCache
import com.sephloop.app.data.OfflineActionQueue
import com.sephloop.app.data.PendingOfflineAction
import com.sephloop.app.data.NetworkStatus
import com.sephloop.app.data.VideoFeedRepository
import com.sephloop.app.profile.CreatorProfileRepository
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale

@Composable
fun DiscoverScreen(onCreatorSelected: (Profile) -> Unit, onOpenLive: () -> Unit = {}, onOpenHashtags: (String?) -> Unit = {}) {
    var query by remember { mutableStateOf("") }
    var recentSearches by remember { mutableStateOf(OfflineCache.readRecentSearches()) }
    var results by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var trendingVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var trendingLoading by remember { mutableStateOf(true) }
    var trendingError by remember { mutableStateOf<String?>(null) }
    var trendingRetry by remember { mutableStateOf(0) }
    var selectedTrendingVideo by remember { mutableStateOf<Video?>(null) }
    val networkOnline by NetworkStatus.online.collectAsState()

    LaunchedEffect(networkOnline, trendingRetry) {
        trendingLoading = true
        trendingError = null
        try {
            trendingVideos = VideoFeedRepository().getFeed(FeedMode.TRENDING, pageSize = 8).videos
        } catch (_: Exception) {
            trendingError = "Trending videos are unavailable."
        } finally {
            trendingLoading = false
        }
    }

    LaunchedEffect(query, networkOnline) {
        val term = query.trim()
        if (term.isBlank()) {
            results = emptyList()
            loading = false
            error = null
        } else {
            kotlinx.coroutines.delay(350)
            results = OfflineCache.readSearchResults(term)
            loading = results.isEmpty()
            error = null
            if (!networkOnline) {
                if (results.isEmpty()) error = "Creator search is unavailable."
                loading = false
                return@LaunchedEffect
            }
            try {
                val fresh = withContext(Dispatchers.IO) {
                    ProfileRepository().searchCreators(term)
                }
                results = fresh
                OfflineCache.saveSearchResults(term, fresh)
                recentSearches = (listOf(term) + recentSearches.filterNot { it.equals(term, true) }).take(12)
                OfflineCache.saveRecentSearches(recentSearches)
            } catch (_: Exception) {
                if (results.isEmpty()) error = "Creator search is unavailable."
            } finally {
                loading = false
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = SephLoopColors.Primary,
            onPrimary = SephLoopColors.SephWhite,
            background = SephLoopColors.Black,
            onBackground = SephLoopColors.SephWhite,
            surface = SephLoopColors.DarkSurface,
            onSurface = SephLoopColors.SephWhite,
            secondary = SephLoopColors.Secondary,
            onSecondary = SephLoopColors.SephWhite
        )
    ) {
    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.Black),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Text("Discover", style = MaterialTheme.typography.headlineSmall, color = SephLoopColors.SephWhite, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            TextButton(onClick = onOpenLive) {
                Text("LIVE", color = SephLoopColors.Primary, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("Search creators and videos", color = SephLoopColors.SephGrey) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = SephLoopColors.SephGrey) },
            singleLine = true,
            shape = RoundedCornerShape(9.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = SephLoopColors.SephDark,
                unfocusedTextColor = SephLoopColors.SephDark,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = SephLoopColors.DarkSurface,
                unfocusedContainerColor = SephLoopColors.DarkSurface,
                cursorColor = SephLoopColors.Primary
            )
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(onClick = { onOpenHashtags(null) }) {
                Text("# Hashtags", color = SephLoopColors.SephPurple, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
            TextButton(onClick = { onOpenHashtags("sephloop") }) {
                Text("#SephLoop", color = SephLoopColors.SephPink, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            }
        }
        when {
            loading && results.isEmpty() -> CircularProgressIndicator()
            error != null && query.isNotBlank() && results.isEmpty() -> {
                if (recentSearches.isNotEmpty()) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text("Recent searches", color = SephLoopColors.SephWhite, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        recentSearches.forEach { term ->
                            TextButton(onClick = { query = term }) {
                                Text(term, color = SephLoopColors.SephGrey)
                            }
                        }
                    }
                }
            }
            query.isBlank() -> {
                if (recentSearches.isNotEmpty()) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text("Recent searches", color = SephLoopColors.SephWhite, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(recentSearches) { term ->
                                TextButton(onClick = { query = term }) {
                                    Text(term, color = SephLoopColors.SephGrey)
                                }
                            }
                        }
                    }
                }
                Text("Trending videos", modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge, color = SephLoopColors.SephDark, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                when {
                    trendingLoading -> CircularProgressIndicator()
                    trendingError != null -> Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        IconButton(
                            onClick = { trendingRetry++ },
                            modifier = Modifier.size(64.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = "Refresh trending videos",
                                tint = SephLoopColors.SephWhite,
                                modifier = Modifier.size(42.dp)
                            )
                        }
                    }
                    trendingVideos.isEmpty() -> Text(
                        "Popular videos will appear here as creators publish.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                        columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 94.dp)
                    ) {
                        gridItems(trendingVideos, key = { it.id }) { video ->
                            Box(
                                modifier = Modifier.fillMaxWidth().aspectRatio(0.62f)
                                    .clip(RoundedCornerShape(2.dp))
                                    .clickable { selectedTrendingVideo = video }
                            ) {
                                if (!video.thumbnailUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = video.thumbnailUrl,
                                        contentDescription = "Trending video",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                        placeholder = ColorPainter(SephLoopColors.SephDarkSoft)
                                    )
                                } else {
                                    Box(
                                        Modifier.fillMaxSize().background(SephLoopColors.SephDarkSoft),
                                        contentAlignment = androidx.compose.ui.Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.PlayArrow, contentDescription = "Play trending video", tint = SephLoopColors.SephWhite, modifier = Modifier.size(34.dp))
                                    }
                                }
                                Box(
                                    Modifier.align(androidx.compose.ui.Alignment.BottomStart)
                                        .fillMaxWidth().height(54.dp)
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Transparent, SephLoopColors.SephDark.copy(alpha = 0.72f))
                                            )
                                        )
                                )
                                Row(
                                    Modifier.align(androidx.compose.ui.Alignment.BottomStart).padding(7.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, tint = SephLoopColors.SephWhite, modifier = Modifier.size(14.dp))
                                    Text(
                                        video.viewCount.toString(),
                                        color = SephLoopColors.SephWhite,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Or search for creators by username.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            results.isEmpty() -> Text(
                "No creators found.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 94.dp)
            ) {
                items(results, key = { it.id }) { profile ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            profile.avatarUrl?.takeIf { it.startsWith("https://") }?.let { avatar ->
                                AsyncImage(
                                    model = avatar,
                                    contentDescription = "Creator profile photo",
                                    modifier = Modifier.height(56.dp).weight(0.7f),
                                    contentScale = ContentScale.Crop
                                )
                            }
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
    selectedTrendingVideo?.let { video ->
        TrendingVideoPreviewDialog(
            video = video,
            onDismiss = { selectedTrendingVideo = null },
            onCreatorSelected = { creator ->
                selectedTrendingVideo = null
                onCreatorSelected(creator)
            }
        )
    }
    }
}

@Composable
private fun TrendingVideoPreviewDialog(
    video: Video,
    onDismiss: () -> Unit,
    onCreatorSelected: (Profile) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var playbackUrl by remember(video.id) { mutableStateOf(video.playbackUrl) }
    var loadingPlayback by remember(video.id) { mutableStateOf(false) }
    var playbackError by remember(video.id) { mutableStateOf<String?>(null) }

    fun refreshPlayback() {
        if (loadingPlayback) return
        loadingPlayback = true
        playbackError = null
        scope.launch {
            runCatching { VideoPlaybackRepository().refreshPlaybackUrl(video.id) }
                .onSuccess { playbackUrl = it }
                .onFailure { playbackError = it.message ?: "This video is temporarily unavailable." }
            loadingPlayback = false
        }
    }

    LaunchedEffect(video.id) {
        if (playbackUrl.isNullOrBlank()) refreshPlayback()
    }
    val player = remember(video.id, playbackUrl) {
        playbackUrl?.takeIf { it.isNotBlank() }?.let { url ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(url))
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = true
                prepare()
            }
        }
    }
    DisposableEffect(player) {
        onDispose { player?.release() }
    }

    Dialog(onDismissRequest = onDismiss) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Trending video", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                if (player != null) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(440.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)),
                        factory = { viewContext ->
                            PlayerView(viewContext).apply {
                                this.player = player
                                useController = true
                                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                        },
                        update = { it.player = player }
                    )
                } else {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxWidth().height(240.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        if (loadingPlayback) CircularProgressIndicator()
                        else Text(playbackError ?: "Preparing secure video playback…")
                    }
                }
                Text(video.caption?.takeIf { it.isNotBlank() } ?: "A new moment on SephLoop",
                    style = MaterialTheme.typography.bodyMedium)
                video.creator?.let { creator ->
                    TextButton(onClick = {
                        onCreatorSelected(Profile(
                            id = creator.id,
                            username = creator.username,
                            displayName = creator.displayName,
                            avatarUrl = creator.avatarUrl
                        ))
                    }) { Text("View @${creator.username}") }
                }
                if (playbackError != null) {
                    Text(playbackError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(enabled = !loadingPlayback, onClick = { refreshPlayback() }) { Text("Retry playback") }
                }
            }
        }
    }
}

@Composable
fun CreatorProfileScreen(
    profile: Profile,
    onBack: () -> Unit,
    onRequireSignIn: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val networkOnline by NetworkStatus.online.collectAsState()
    var currentUserId by remember(profile.id) { mutableStateOf<String?>(null) }
    var followStatus by remember(profile.id) { mutableStateOf(com.sephloop.app.data.FollowStatus.NONE) }
    var creatorIsPrivate by remember(profile.id) { mutableStateOf(profile.isPrivate) }
    var loadingFollow by remember(profile.id) { mutableStateOf(true) }
    var followError by remember(profile.id) { mutableStateOf<String?>(null) }
    var creatorVideos by remember(profile.id) { mutableStateOf<List<Video>>(emptyList()) }
    var videosLoading by remember(profile.id) { mutableStateOf(true) }
    var publicPlaylists by remember(profile.id) { mutableStateOf(emptyList<com.sephloop.app.profile.CreatorPlaylist>()) }
    var publicHighlights by remember(profile.id) { mutableStateOf(emptyList<com.sephloop.app.profile.CreatorHighlight>()) }
    var followerCount by remember(profile.id) { mutableStateOf(0) }
    var followingCount by remember(profile.id) { mutableStateOf(0) }

    LaunchedEffect(profile.id, networkOnline) {
        creatorVideos = OfflineCache.readProfileVideos(profile.id)
        if (creatorVideos.isNotEmpty()) videosLoading = false
        try {
            val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            currentUserId = userId
            if (userId != null && userId != profile.id && networkOnline) {
                runCatching {
                    SupabaseClientProvider.client.from("profile_views").insert(buildJsonObject {
                        put("profile_id", profile.id)
                        put("viewer_id", userId)
                    })
                }
            }
            if (networkOnline) {
                val latestProfile = runCatching { ProfileRepository().getProfile(profile.id) }.getOrNull()
                creatorIsPrivate = latestProfile?.isPrivate ?: profile.isPrivate
                runCatching { CreatorProfileRepository().loadVideos(profile.id) }.onSuccess {
                    creatorVideos = it
                    OfflineCache.saveProfileVideos(profile.id, it)
                }
                val profileData = CreatorProfileRepository()
                runCatching { profileData.loadPlaylists(profile.id, includePrivate = false) }.onSuccess { publicPlaylists = it }
                runCatching { profileData.loadHighlights(profile.id) }.onSuccess { publicHighlights = it }
                runCatching { profileData.loadPeople(profile.id, true).size }.onSuccess { followerCount = it }
                runCatching { profileData.loadPeople(profile.id, false).size }.onSuccess { followingCount = it }
            }
            if (userId != null && userId != profile.id) {
                followStatus = runCatching { FollowRepository().getStatus(userId, profile.id) }
                    .getOrElse {
                        if (OfflineCache.readInteraction("follow", userId, profile.id) == true) {
                            if (creatorIsPrivate) com.sephloop.app.data.FollowStatus.REQUESTED
                            else com.sephloop.app.data.FollowStatus.FOLLOWING
                        } else com.sephloop.app.data.FollowStatus.NONE
                    }
            }
        } catch (_: Exception) {
            // Keep the profile and its saved videos visible if a section is unavailable.
        } finally {
            loadingFollow = false
            videosLoading = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.SephDark)
            .verticalScroll(rememberScrollState())
            .padding(start = 18.dp, top = 14.dp, end = 18.dp, bottom = 94.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, contentDescription = null); Spacer(Modifier.width(5.dp)); Text("Discover") }
            Spacer(Modifier.weight(1f))
            Text("CREATOR", color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium)
        }

        if (!profile.coverUrl.isNullOrBlank()) {
            AsyncImage(model = profile.coverUrl, contentDescription = "Creator cover",
                modifier = Modifier.fillMaxWidth().height(128.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)),
                contentScale = ContentScale.Crop)
        }
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            color = SephLoopColors.SephDark
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val avatar = profile.avatarUrl?.takeIf { it.startsWith("https://") }
                if (avatar != null) {
                    AsyncImage(
                        model = avatar,
                        contentDescription = "Creator profile photo",
                        modifier = Modifier.size(104.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier.size(104.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(SephLoopColors.SephDarkSoft),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        Text(
                            (profile.displayName?.takeIf { it.isNotBlank() }
                                ?: profile.username).take(1).uppercase(),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                    }
                }
                Text(
                    profile.displayName?.takeIf { it.isNotBlank() } ?: "@${profile.username}",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
                Text("@${profile.username}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(followingCount.toString(), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Text("Following", style = MaterialTheme.typography.labelSmall)
                    }
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(followerCount.toString(), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Text("Followers", style = MaterialTheme.typography.labelSmall)
                    }
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(creatorVideos.sumOf { it.likeCount }.toString(), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Text("Likes", style = MaterialTheme.typography.labelSmall)
                    }
                }
                profile.bio?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (creatorIsPrivate) {
                    Text("Private account · approval required",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall)
                }
                if (currentUserId != profile.id) {
                    androidx.compose.material3.Button(
                        enabled = !loadingFollow,
                        onClick = {
                            val userId = currentUserId
                            if (userId == null) {
                                onRequireSignIn()
                                return@Button
                            }
                            val previous = followStatus
                            val next = when (previous) {
                                com.sephloop.app.data.FollowStatus.FOLLOWING,
                                com.sephloop.app.data.FollowStatus.REQUESTED -> com.sephloop.app.data.FollowStatus.NONE
                                com.sephloop.app.data.FollowStatus.NONE ->
                                    if (creatorIsPrivate) com.sephloop.app.data.FollowStatus.REQUESTED
                                    else com.sephloop.app.data.FollowStatus.FOLLOWING
                            }
                            followStatus = next
                            loadingFollow = false
                            followError = null
                            OfflineCache.saveInteraction("follow", userId, profile.id, next != com.sephloop.app.data.FollowStatus.NONE)
                            val action = PendingOfflineAction(
                                type = "follow", userId = userId, targetId = profile.id,
                                desired = next != com.sephloop.app.data.FollowStatus.NONE
                            )
                            if (!NetworkStatus.online.value) {
                                OfflineActionQueue.enqueue(action)
                            } else {
                                scope.launch {
                                    try {
                                        when (previous) {
                                            com.sephloop.app.data.FollowStatus.FOLLOWING ->
                                                FollowRepository().unfollow(userId, profile.id)
                                            com.sephloop.app.data.FollowStatus.REQUESTED ->
                                                FollowRepository().cancelRequest(userId, profile.id)
                                            com.sephloop.app.data.FollowStatus.NONE ->
                                                followStatus = FollowRepository().followOrRequest(userId, profile.id)
                                        }
                                        if (followStatus == com.sephloop.app.data.FollowStatus.FOLLOWING) {
                                            runCatching { CreatorProfileRepository().loadVideos(profile.id) }
                                                .onSuccess { creatorVideos = it; OfflineCache.saveProfileVideos(profile.id, it) }
                                        }
                                    } catch (_: Exception) {
                                        OfflineActionQueue.enqueue(action)
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (loadingFollow) "Please wait…"
                            else if (currentUserId == null) "Sign in to follow"
                            else when (followStatus) {
                                com.sephloop.app.data.FollowStatus.FOLLOWING -> "Following"
                                com.sephloop.app.data.FollowStatus.REQUESTED -> "Requested · Cancel"
                                com.sephloop.app.data.FollowStatus.NONE ->
                                    if (creatorIsPrivate) "Request to follow" else "Follow creator"
                            }
                        )
                    }
                }
            }
        }

        if (!creatorIsPrivate || followStatus == com.sephloop.app.data.FollowStatus.FOLLOWING || currentUserId == profile.id) {
            if (publicHighlights.isNotEmpty()) {
                Text("Story highlights", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    publicHighlights.forEach { item ->
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                            val cover = item.coverUrl ?: item.stories.firstOrNull()?.mediaUrl
                            if (cover != null) AsyncImage(cover, item.title,
                                Modifier.size(60.dp).clip(androidx.compose.foundation.shape.CircleShape),
                                contentScale = ContentScale.Crop)
                            Text(item.title, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if (publicPlaylists.isNotEmpty()) {
                Text("Public playlists", style = MaterialTheme.typography.titleMedium)
                publicPlaylists.forEach { playlist ->
                    Text("▣  ${playlist.title} · ${playlist.videoCount} videos",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        followError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Posts", style = MaterialTheme.typography.titleLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text("${creatorVideos.size} posts", color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        when {
            videosLoading -> androidx.compose.foundation.layout.Box(
                modifier = Modifier.fillMaxWidth().height(150.dp),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) { androidx.compose.material3.CircularProgressIndicator() }
            creatorVideos.isEmpty() -> androidx.compose.material3.Surface(
                modifier = Modifier.fillMaxWidth(),
                color = SephLoopColors.SephDark,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
            ) {
                Text("No public posts yet.", modifier = Modifier.padding(20.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> creatorVideos.take(12).forEach { video ->
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (!video.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = video.thumbnailUrl,
                                contentDescription = if (video.mediaType == "image") "Creator photo" else "Creator video thumbnail",
                                modifier = Modifier.width(92.dp).height(124.dp)
                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            androidx.compose.foundation.layout.Box(
                                modifier = Modifier.width(92.dp).height(124.dp)
                                    .background(SephLoopColors.SephDarkSoft,
                                        androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                                contentAlignment = androidx.compose.ui.Alignment.Center
                            ) { Icon(Icons.Outlined.PlayArrow, contentDescription = "Play video", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp)) }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(video.caption?.takeIf { it.isNotBlank() } ?: if (video.mediaType == "image") "Photo" else "Video",
                                style = MaterialTheme.typography.titleMedium)
                            Text(if (video.mediaType == "image") "Photo post" else "${video.durationSeconds.toInt()} seconds",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                            Text("${video.viewCount} views",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
