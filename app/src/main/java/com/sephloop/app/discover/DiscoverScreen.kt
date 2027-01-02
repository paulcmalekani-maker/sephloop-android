package com.sephloop.app.discover
import io.github.jan.supabase.auth.auth

import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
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

    MaterialTheme(colorScheme = SephLoopColors.colorScheme()) {
    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush),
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
                focusedTextColor = SephLoopColors.SephWhite,
                unfocusedTextColor = SephLoopColors.SephWhite,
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
                Text("Trending videos", modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge, color = SephLoopColors.SephWhite, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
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
    onRequireSignIn: () -> Unit,
    onMessage: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val networkOnline by NetworkStatus.online.collectAsState()
    var currentUserId by remember(profile.id) { mutableStateOf<String?>(null) }
    var followStatus by remember(profile.id) { mutableStateOf(com.sephloop.app.data.FollowStatus.NONE) }
    var creatorIsPrivate by remember(profile.id) { mutableStateOf(profile.isPrivate) }
    var loadingFollow by remember(profile.id) { mutableStateOf(true) }
    var creatorVideos by remember(profile.id) { mutableStateOf<List<Video>>(emptyList()) }
    var creatorReposts by remember(profile.id) { mutableStateOf<List<Video>>(emptyList()) }
    var videosLoading by remember(profile.id) { mutableStateOf(true) }
    var creatorFollowers by remember(profile.id) { mutableStateOf<List<com.sephloop.app.profile.CreatorPerson>>(emptyList()) }
    var creatorFollowing by remember(profile.id) { mutableStateOf<List<com.sephloop.app.profile.CreatorPerson>>(emptyList()) }
    var peopleDialog by remember { mutableStateOf<String?>(null) }
    var selectedVideo by remember { mutableStateOf<Video?>(null) }
    var showQr by remember { mutableStateOf(false) }
    var followError by remember { mutableStateOf<String?>(null) }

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
                runCatching { CreatorProfileRepository().loadReposted(profile.id) }
                    .onSuccess { creatorReposts = it.filter { video -> video.visibility == "public" } }
                runCatching { CreatorProfileRepository().loadPeople(profile.id, true) }
                    .onSuccess { creatorFollowers = it }
                runCatching { CreatorProfileRepository().loadPeople(profile.id, false) }
                    .onSuccess { creatorFollowing = it }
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
            // Keep cached public profile information visible if a section is unavailable.
        } finally {
            loadingFollow = false
            videosLoading = false
        }
    }

    val canViewCreatorContent = !creatorIsPrivate ||
        followStatus == com.sephloop.app.data.FollowStatus.FOLLOWING ||
        currentUserId == profile.id
    val publicTabs = if (canViewCreatorContent) listOf("Videos", "Reposts") else listOf("Videos")
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(pageCount = { publicTabs.size })
    val tabAccent = if (SephLoopColors.isZambezi) Color(0xFFEF7D00) else SephLoopColors.Primary
    val muted = SephLoopColors.SephGrey
    val mainText = SephLoopColors.SephWhite
    val card = SephLoopColors.DarkSurface
    val divider = SephLoopColors.Divider
    val gradient = if (SephLoopColors.isZambezi) {
        Brush.horizontalGradient(listOf(Color(0xFF0B8A3E), Color(0xFFF57C00)))
    } else SephLoopColors.SephGradient

    fun shareProfile() {
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, "Check out @${profile.username} on SephLoop.")
        }
        context.startActivity(android.content.Intent.createChooser(send, "Share profile"))
    }

    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Outlined.ArrowBack, contentDescription = "Back", tint = mainText)
            }
            Text(
                profile.displayName?.takeIf { it.isNotBlank() } ?: profile.username,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                color = mainText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.width(32.dp))
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.padding(top = 12.dp).size(96.dp)
                    .background(gradient, CircleShape).padding(2.dp)
                    .background(SephLoopColors.BackgroundBrush, CircleShape).padding(2.dp)
                    .clip(CircleShape),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                val avatar = profile.avatarUrl?.takeIf { it.startsWith("https://") }
                if (avatar != null) {
                    AsyncImage(
                        model = avatar,
                        contentDescription = "Creator profile photo",
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        Modifier.fillMaxSize().clip(CircleShape).background(card),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        Text(
                            (profile.displayName?.takeIf { it.isNotBlank() } ?: profile.username)
                                .take(1).uppercase(),
                            color = mainText,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.padding(top = 10.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Text("@${profile.username}", color = mainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                if (profile.isVerified) {
                    Spacer(Modifier.width(4.dp))
                    Text("✓", color = Color(0xFF2E9BFF), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                CreatorPublicStat(creatorFollowing.size.toLong(), "Following", mainText, muted) { peopleDialog = "Following" }
                Box(Modifier.padding(horizontal = 15.dp).width(1.dp).height(24.dp).background(divider))
                CreatorPublicStat(creatorFollowers.size.toLong(), "Followers", mainText, muted) { peopleDialog = "Followers" }
                Box(Modifier.padding(horizontal = 15.dp).width(1.dp).height(24.dp).background(divider))
                CreatorPublicStat(creatorVideos.sumOf { it.likeCount }, "Likes", mainText, muted)
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                if (currentUserId != profile.id) {
                    val following = followStatus == com.sephloop.app.data.FollowStatus.FOLLOWING
                    val requested = followStatus == com.sephloop.app.data.FollowStatus.REQUESTED
                    androidx.compose.material3.Button(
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
                                    } catch (e: Exception) {
                                        followError = e.message ?: "Unable to update follow status."
                                        OfflineActionQueue.enqueue(action)
                                    }
                                }
                            }
                        },
                        enabled = !loadingFollow,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = if (following || requested) {
                            ButtonDefaults.buttonColors(containerColor = card, contentColor = mainText)
                        } else {
                            ButtonDefaults.buttonColors(containerColor = tabAccent, contentColor = Color.White)
                        },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        if (!following && !requested) {
                            Box(Modifier.fillMaxSize().background(gradient), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                Text(if (loadingFollow) "Please wait…" else if (creatorIsPrivate) "Request to follow" else "Follow",
                                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        } else {
                            Text(if (requested) "Requested" else "Following", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            if (currentUserId == null) onRequireSignIn() else onMessage()
                        },
                        modifier = Modifier.size(46.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(0.dp),
                        border = BorderStroke(1.dp, divider)
                    ) {
                        Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "Message", tint = mainText, modifier = Modifier.size(22.dp))
                    }
                } else {
                    androidx.compose.material3.Button(
                        onClick = shareProfile,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = tabAccent),
                    ) { Text("Share profile", color = Color.White, fontWeight = FontWeight.Bold) }
                }
                OutlinedButton(
                    onClick = {
                        if (currentUserId == profile.id) showQr = true else shareProfile()
                    },
                    modifier = Modifier.size(46.dp),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(0.dp),
                    border = BorderStroke(1.dp, divider)
                ) {
                    Icon(
                        if (currentUserId == profile.id) Icons.Outlined.QrCode2 else Icons.Outlined.Share,
                        contentDescription = if (currentUserId == profile.id) "Profile QR code" else "Share profile",
                        tint = mainText,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            profile.bio?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp, start = 8.dp, end = 8.dp),
                    color = mainText,
                    fontSize = 15.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
            profile.profileLink?.takeIf { it.isNotBlank() }?.let { link ->
                Row(
                    modifier = Modifier.padding(top = 6.dp).clickable { shareProfile() },
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = "Profile link", tint = tabAccent, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(link, color = tabAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            followError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        }

        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp).height(48.dp)
        ) {
            val tabWidth = maxWidth / publicTabs.size
            val selectedTabColor = if (SephLoopColors.isZambezi) {
                if (pagerState.currentPage == 0) Color(0xFFEF7D00) else Color(0xFF198A00)
            } else tabAccent
            Row(Modifier.fillMaxSize(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                publicTabs.forEachIndexed { index, label ->
                    val selected = pagerState.currentPage == index
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight().clickable {
                            scope.launch { pagerState.animateScrollToPage(index) }
                        },
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (index == 0) Icons.Outlined.GridOn else Icons.Outlined.Repeat,
                            contentDescription = label,
                            tint = if (selected) selectedTabColor else muted,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
            val pagePosition = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                .coerceIn(0f, (publicTabs.size - 1).coerceAtLeast(0).toFloat())
            Box(
                Modifier.align(androidx.compose.ui.Alignment.BottomStart)
                    .offset(x = tabWidth * pagePosition + (tabWidth - 44.dp) / 2)
                    .width(44.dp).height(2.dp)
                    .background(if (SephLoopColors.isZambezi) Brush.horizontalGradient(listOf(selectedTabColor, selectedTabColor)) else gradient, RoundedCornerShape(2.dp))
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(divider))

        androidx.compose.foundation.pager.HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            beyondViewportPageCount = 1
        ) { page ->
            val pageVideos = if (!canViewCreatorContent) emptyList() else if (page == 0) creatorVideos else creatorReposts
            when {
                videosLoading -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    CircularProgressIndicator(color = tabAccent)
                }
                pageVideos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text(if (page == 0) "No public videos yet." else "No public reposts yet.", color = muted)
                }
                else -> androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(bottom = 94.dp)
                ) {
                    items(pageVideos, key = { it.id }) { video ->
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(0.75f)
                                .clip(RoundedCornerShape(2.dp))
                                .clickable { selectedVideo = video }
                        ) {
                            if (!video.thumbnailUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = video.thumbnailUrl,
                                    contentDescription = "Creator video thumbnail",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Box(Modifier.fillMaxSize().background(card), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    Icon(Icons.Outlined.PlayArrow, contentDescription = "Play", tint = mainText, modifier = Modifier.size(30.dp))
                                }
                            }
                            Row(
                                Modifier.align(androidx.compose.ui.Alignment.BottomStart).padding(start = 6.dp, bottom = 6.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text(video.viewCount.toString(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    selectedVideo?.let { video ->
        TrendingVideoPreviewDialog(
            video = video,
            onDismiss = { selectedVideo = null },
            onCreatorSelected = { selectedVideo = null }
        )
    }

    peopleDialog?.let { section ->
        val people = if (section == "Followers") creatorFollowers else creatorFollowing
        Dialog(onDismissRequest = { peopleDialog = null }) {
            Surface(shape = RoundedCornerShape(20.dp), color = card) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(section, color = mainText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Spacer(Modifier.height(10.dp))
                    if (people.isEmpty()) {
                        Text("No ${section.lowercase()} to show yet.", color = muted)
                    } else {
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            items(people, key = { it.profile.id }) { person ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    AsyncImage(
                                        model = person.profile.avatarUrl,
                                        contentDescription = null,
                                        modifier = Modifier.size(40.dp).clip(CircleShape),
                                        contentScale = ContentScale.Crop
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(person.profile.displayName ?: person.profile.username, color = mainText, fontWeight = FontWeight.SemiBold)
                                        Text("@${person.profile.username}", color = muted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    TextButton(onClick = { peopleDialog = null }, modifier = Modifier.align(androidx.compose.ui.Alignment.End)) { Text("Close") }
                }
            }
        }
    }

    if (showQr) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showQr = false }) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = card
            ) {
                Column(
                    Modifier.padding(22.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("SephLoop profile QR", color = mainText, fontWeight = FontWeight.Bold)
                    val qrBitmap = remember(profile.id) {
                        runCatching {
                            val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(
                                "SephLoop profile: @${profile.username}",
                                com.google.zxing.BarcodeFormat.QR_CODE,
                                640, 640
                            )
                            android.graphics.Bitmap.createBitmap(640, 640, android.graphics.Bitmap.Config.RGB_565).also { bitmap ->
                                for (x in 0 until 640) for (y in 0 until 640) {
                                    bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                                }
                            }
                        }.getOrNull()
                    }
                    if (qrBitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Profile QR code",
                            modifier = Modifier.size(220.dp)
                        )
                    } else {
                        Text("QR code unavailable.", color = muted)
                    }
                    Text("@${profile.username}", color = mainText)
                    TextButton(onClick = { showQr = false }) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun CreatorPublicStat(
    count: Long,
    label: String,
    mainText: Color,
    muted: Color,
    onClick: () -> Unit = {}
) {
    Column(
        modifier = Modifier.clickable(onClick = onClick),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
    ) {
        Text(
            when {
                count < 10_000 -> count.toString()
                count < 1_000_000 -> "${(count / 100.0).toInt() / 10.0}K"
                else -> "${(count / 100_000.0).toInt() / 10.0}M"
            },
            color = mainText,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )
        Text(label, color = muted, fontSize = 13.sp)
    }
}
