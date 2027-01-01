package com.sephloop.app.feed
import io.github.jan.supabase.auth.auth

import android.net.Uri
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Build
import android.view.ViewGroup
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Forward
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.PersonAddAlt1
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.Icons
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.FollowRepository
import com.sephloop.app.data.FeedMode
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoComment
import com.sephloop.app.data.VideoFeedRepository
import com.sephloop.app.data.VideoInteractionRepository
import com.sephloop.app.data.VideoPlaybackRepository
import com.sephloop.app.data.VideoDownloadRepository
import com.sephloop.app.profile.CreatorProfileRepository
import com.sephloop.app.ui.SephLoopColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoFeedScreen(
    onCreatorSelected: (Profile) -> Unit,
    onUseSound: (String) -> Unit = {},
    onOpenDiscover: () -> Unit = {},
    onOpenLive: () -> Unit = {},
    onRequireSignIn: () -> Unit
) {
    var videos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var selectedMode by remember { mutableStateOf(FeedMode.FOR_YOU) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadMoreError by remember { mutableStateOf<String?>(null) }
    var loadMoreRetryKey by remember { mutableStateOf(0) }
    var refreshKey by remember { mutableStateOf(0) }

    LaunchedEffect(refreshKey, selectedMode) {
        loading = true
        error = null
        loadMoreError = null
        videos = emptyList()
        nextCursor = null
        hasMore = false
        try {
            val result = withContext(Dispatchers.IO) {
                val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
                val loadedProfile = runCatching {
                    userId?.let { ProfileRepository().getProfile(it) }
                }.getOrNull()
                val page = VideoFeedRepository().getFeed(selectedMode)
                Pair(loadedProfile, page)
            }
            profile = result.first
            videos = result.second.videos
            nextCursor = result.second.nextCursor
            hasMore = result.second.hasMore
        } catch (exception: Exception) {
            error = exception.message?.takeIf { it.isNotBlank() }
                ?: "Unable to load this feed."
        } finally {
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        when {
            loading -> CenterFeedMessage {
                CircularProgressIndicator(color = Color.White)
                Text("Finding videos for you…", color = Color.White)
            }
            error != null -> CenterFeedMessage {
                Text("We couldn't load the feed", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text(error ?: "Unknown error", color = Color.LightGray)
                Button(onClick = { refreshKey++ }) { Text("Try again") }
            }
            videos.isEmpty() -> CenterFeedMessage {
                val emptyMessage = when (selectedMode) {
                    FeedMode.FOLLOWING -> "Videos from creators you follow will appear here."
                    FeedMode.FRIENDS -> "When you and another creator follow each other, their videos will appear here."
                    FeedMode.TRENDING -> "Popular videos from the last seven days will appear here."
                    else -> "New public videos from the community will appear here."
                }
                Text(
                    when (selectedMode) {
                        FeedMode.FOLLOWING -> "Your Following feed is empty"
                        FeedMode.FRIENDS -> "Your Friends feed is empty"
                        FeedMode.TRENDING -> "Nothing is trending yet"
                        else -> "Your For You feed is getting ready"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Text(emptyMessage, color = Color.LightGray)
                Button(onClick = { refreshKey++ }) { Text("Refresh feed") }
            }
            else -> {
                val pagerState = rememberPagerState(pageCount = { videos.size + if (!hasMore && videos.isNotEmpty()) 1 else 0 })
                LaunchedEffect(
                    pagerState.currentPage,
                    videos.size,
                    nextCursor,
                    hasMore,
                    selectedMode,
                    loadMoreRetryKey
                ) {
                    val cursor = nextCursor
                    if (
                        hasMore &&
                        cursor != null &&
                        !loadingMore &&
                        pagerState.currentPage >= videos.size - 4
                    ) {
                        loadingMore = true
                        loadMoreError = null
                        try {
                            val nextPage = withContext(Dispatchers.IO) {
                                VideoFeedRepository().getFeed(selectedMode, cursor, pageSize = 10)
                            }
                            val existingIds = videos.asSequence().map { it.id }.toHashSet()
                            val newVideos = nextPage.videos.filter { it.id !in existingIds }
                            videos = videos + newVideos
                            nextCursor = nextPage.nextCursor
                            hasMore = nextPage.hasMore && nextPage.nextCursor != null
                            if (newVideos.isEmpty() && nextPage.hasMore && nextPage.nextCursor == cursor) {
                                loadMoreError = "No new videos were returned. Please retry."
                            }
                        } catch (exception: Exception) {
                            loadMoreError = exception.message ?: "Unable to load more videos."
                        } finally {
                            loadingMore = false
                        }
                    }
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        key = { page -> videos.getOrNull(page)?.id ?: "sephloop-feed-loop-end" }
                    ) { page ->
                        if (page >= videos.size) {
                            LaunchedEffect(pagerState.currentPage, videos.size, hasMore) {
                                if (pagerState.currentPage == page && !hasMore && videos.isNotEmpty()) {
                                    pagerState.animateScrollToPage(0)
                                }
                            }
                            Box(Modifier.fillMaxSize().background(Color.Black))
                        } else {
                            VideoFeedItem(
                                video = videos[page],
                                active = pagerState.currentPage == page,
                                onCreatorSelected = onCreatorSelected,
                                onUseSound = onUseSound,
                                onRequireSignIn = onRequireSignIn
                            )
                        }
                    }
                    Box(
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .height(118.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.48f), Color.Transparent)
                                )
                            )
                    )
                    Row(
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .padding(start = 8.dp, end = 8.dp, top = 9.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onOpenLive, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Outlined.LiveTv, contentDescription = "Open LIVE", tint = Color.White, modifier = Modifier.size(25.dp))
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FeedMode.entries.filter { it != FeedMode.PROFILE && it != FeedMode.SAVED }.forEach { mode ->
                                Column(
                                    modifier = Modifier.clickable {
                                        if (selectedMode != mode) {
                                            val signedIn = SupabaseClientProvider.client.auth.currentSessionOrNull() != null
                                            if (!signedIn && mode != FeedMode.FOR_YOU && mode != FeedMode.TRENDING) {
                                                onRequireSignIn()
                                            } else {
                                                selectedMode = mode
                                            }
                                        }
                                    }.padding(horizontal = 7.dp, vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        mode.label,
                                        color = if (selectedMode == mode) Color.White else Color.White.copy(alpha = 0.72f),
                                        fontWeight = if (selectedMode == mode) FontWeight.Bold else FontWeight.Medium,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Box(
                                        Modifier.width(if (selectedMode == mode) 22.dp else 0.dp)
                                            .height(2.dp)
                                            .background(Color.White, CircleShape)
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = onOpenDiscover,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = "Search videos", tint = Color.White, modifier = Modifier.size(25.dp))
                        }
                    }
                    if (loadingMore) {
                        Text(
                            "Loading more videos…",
                            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                            color = Color.White
                        )
                    }
                    loadMoreError?.let { message ->
                        TextButton(
                            onClick = { loadMoreRetryKey++ },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                        ) { Text("$message · Retry", color = Color.White) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenterFeedMessage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoFeedItem(
    video: Video,
    active: Boolean,
    onCreatorSelected: (Profile) -> Unit,
    onUseSound: (String) -> Unit,
    onRequireSignIn: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repository = remember { VideoInteractionRepository() }
    var playbackUrl by remember(video.id) { mutableStateOf(video.playbackUrl) }
    var playbackRefreshInProgress by remember(video.id) { mutableStateOf(false) }
    var playbackRefreshAttempted by remember(video.id) { mutableStateOf(false) }
    var playbackError by remember(video.id) { mutableStateOf<String?>(null) }

    fun refreshPlaybackUrl() {
        if (playbackRefreshInProgress) return
        playbackRefreshInProgress = true
        playbackRefreshAttempted = true
        scope.launch {
            try {
                playbackUrl = withContext(Dispatchers.IO) {
                    VideoPlaybackRepository().refreshPlaybackUrl(video.id)
                }
                playbackError = null
            } catch (_: Exception) {
                playbackError = "Secure playback is unavailable. Try refreshing the feed."
            } finally {
                playbackRefreshInProgress = false
            }
        }
    }

    val player = remember(video.id, playbackUrl) {
        playbackUrl?.let {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(it))
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
                prepare()
            }
        }
    }

    var currentUserId by remember(video.id) { mutableStateOf<String?>(null) }
    var liked by remember(video.id) { mutableStateOf(false) }
    var followingCreator by remember(video.id) { mutableStateOf(false) }
    var followBusy by remember(video.id) { mutableStateOf(false) }
    var bookmarked by remember(video.id) { mutableStateOf(false) }
    var reposted by remember(video.id) { mutableStateOf(false) }
    var likeCount by remember(video.id) { mutableStateOf(video.likeCount) }
    var commentCount by remember(video.id) { mutableStateOf(video.commentCount) }
    var actionBusy by remember(video.id) { mutableStateOf(false) }
    var downloadBusy by remember(video.id) { mutableStateOf(false) }
    var downloadStage by remember(video.id) { mutableStateOf<String?>(null) }
    var downloadMessage by remember(video.id) { mutableStateOf<String?>(null) }
    var viewRecorded by remember(video.id) { mutableStateOf(false) }
    var showComments by remember(video.id) { mutableStateOf(false) }
    var showShareSheet by remember(video.id) { mutableStateOf(false) }
    var comments by remember(video.id) { mutableStateOf<List<VideoComment>>(emptyList()) }
    var commentsLoading by remember(video.id) { mutableStateOf(false) }
    var commentText by remember(video.id) { mutableStateOf("") }
    var replyToComment by remember(video.id) { mutableStateOf<VideoComment?>(null) }
    var commentError by remember(video.id) { mutableStateOf<String?>(null) }
    var commentingProfile by remember(video.id) { mutableStateOf<Profile?>(null) }
    var commentAuthors by remember(video.id) { mutableStateOf<Map<String, Profile>>(emptyMap()) }

    LaunchedEffect(comments) {
        val missingIds = comments.map { it.userId }.distinct().filterNot { commentAuthors.containsKey(it) }
        if (missingIds.isNotEmpty()) {
            val loaded = withContext(Dispatchers.IO) {
                missingIds.mapNotNull { id ->
                    runCatching { ProfileRepository().getProfile(id) }.getOrNull()?.let { id to it }
                }.toMap()
            }
            commentAuthors = commentAuthors + loaded
        }
    }

    LaunchedEffect(video.id) {
        try {
            val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            currentUserId = userId
            if (userId != null) {
                commentingProfile = runCatching { ProfileRepository().getProfile(userId) }.getOrNull()
                liked = repository.isLiked(video.id, userId)
                bookmarked = repository.isBookmarked(video.id, userId)
                reposted = CreatorProfileRepository().isReposted(userId, video.id)
                video.creator?.let { creator ->
                    if (creator.id != userId) followingCreator = FollowRepository().isFollowing(userId, creator.id)
                }
            }
        } catch (_: Exception) {
            // The feed remains viewable if interaction state cannot be loaded.
        }
    }

    LaunchedEffect(active, currentUserId, player, video.id) {
        if (active) player?.play() else player?.pause()
        if (!active || player == null || currentUserId == null) return@LaunchedEffect

        if (!viewRecorded) {
            viewRecorded = true
            try {
                repository.recordView(video.id)
            } catch (_: Exception) {
                viewRecorded = false
            }
        }

        var lastPositionMs = player.currentPosition.coerceAtLeast(0L)
        var lastObservedPositionMs = lastPositionMs
        var unreportedWatchMs = 0L

        while (isActive) {
            if (player.isPlaying) {
                val positionMs = player.currentPosition.coerceAtLeast(0L)
                val durationMs = player.duration.takeIf { it > 0L }
                    ?: (video.durationSeconds * 1000.0).toLong()

                // Media3 restarts the clip when repeat-one reaches the end.
                // A position reset therefore records a completed viewing cycle.
                if (lastObservedPositionMs > positionMs + 1500L) {
                    val finalSegmentMs = (durationMs - lastObservedPositionMs).coerceAtLeast(0L)
                    val watchedMs = unreportedWatchMs + finalSegmentMs
                    if (watchedMs > 0L) {
                        runCatching {
                            repository.recordWatch(video.id, watchedMs / 1000.0, completed = true)
                        }
                    }
                    unreportedWatchMs = 0L
                    lastPositionMs = positionMs
                } else {
                    unreportedWatchMs += (positionMs - lastPositionMs).coerceAtLeast(0L)
                    lastPositionMs = positionMs
                    if (unreportedWatchMs >= 5000L) {
                        runCatching {
                            repository.recordWatch(video.id, unreportedWatchMs / 1000.0)
                        }
                        unreportedWatchMs = 0L
                    }
                }
                lastObservedPositionMs = positionMs
            }
            delay(1000L)
        }
    }

    LaunchedEffect(video.id) {
        if (playbackUrl.isNullOrBlank()) refreshPlaybackUrl()
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (!playbackRefreshAttempted) {
                    refreshPlaybackUrl()
                } else {
                    playbackError = "This video could not be played."
                }
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
            player?.release()
        }
    }
    DisposableEffect(lifecycleOwner, player, active) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (active) player?.play()
                Lifecycle.Event.ON_STOP -> player?.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showPausedIndicator by remember(video.id) { mutableStateOf(false) }
    LaunchedEffect(showPausedIndicator) {
        if (showPausedIndicator) {
            delay(850)
            showPausedIndicator = false
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(SephLoopColors.VideoBackground)) {
        if (player != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize().pointerInput(player) {
                    detectTapGestures(
                        onTap = {
                            if (player.isPlaying) {
                                player.pause()
                                showPausedIndicator = true
                            } else {
                                player.play()
                                showPausedIndicator = false
                            }
                        },
                        onDoubleTap = {
                            val userId = currentUserId
                            if (userId == null) {
                                onRequireSignIn()
                            } else if (!liked) {
                                scope.launch {
                                    runCatching {
                                        liked = repository.toggleLike(video.id, userId)
                                        likeCount = (likeCount + 1).coerceAtLeast(0)
                                    }
                                }
                            }
                        }
                    )
                },
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        this.player = player
                    }
                },
                update = { it.player = player }
            )
        } else if (video.thumbnailUrl != null) {
            AsyncImage(
                model = video.thumbnailUrl,
                contentDescription = "Video thumbnail",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                "Video preview will appear when the secure playback URL is available.",
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                color = Color.White
            )
        }

        Box(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .height(228.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.34f),
                            Color.Black.copy(alpha = 0.78f)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier.align(Alignment.BottomStart)
                .fillMaxWidth(0.76f)
                .padding(start = 16.dp, end = 8.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            video.creator?.let { creator ->
                Text(
                    "@${creator.username}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Text(
                video.caption?.takeIf { it.isNotBlank() } ?: "A new moment on SephLoop",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = 3
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                Text(
                    video.soundId?.let { "Original sound · SephLoop" } ?: "Original sound",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White
                )
            }
            Text(
                "${video.viewCount} views · ${video.durationSeconds.toInt()} sec",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.82f)
            )
            if (playbackRefreshInProgress) {
                Text("Preparing video…", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            playbackError?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, modifier = Modifier.weight(1f), color = Color(0xFFFFB4AB), style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = {
                        playbackError = null
                        playbackRefreshAttempted = false
                        refreshPlaybackUrl()
                    }) { Text("Retry", color = Color.White) }
                }
            }
            downloadStage?.let { stage ->
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (stage == "saved") {
                            Icon(Icons.Outlined.Check, contentDescription = null, tint = Color(0xFF8EF0AD))
                        } else if (stage == "error") {
                            Icon(Icons.Outlined.Close, contentDescription = null, tint = Color(0xFFFFB4AB))
                        } else {
                            CircularProgressIndicator(modifier = Modifier.size(19.dp), color = SephLoopColors.Primary, strokeWidth = 2.dp)
                        }
                        Text(
                            when (stage) {
                                "preparing" -> "Preparing your video"
                                "saving" -> "Saving to your gallery"
                                "saved" -> "Video saved successfully"
                                else -> "Download couldn't be completed"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    if (stage == "preparing") {
                        Text("Adding the SephLoop watermark. Please wait…", color = Color(0xFFB8A9C9), style = MaterialTheme.typography.labelSmall)
                        androidx.compose.material3.LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = SephLoopColors.Primary,
                            trackColor = Color.White.copy(alpha = 0.18f)
                        )
                    } else if (stage == "saving") {
                        Text("Your watermarked video is being saved.", color = Color(0xFFB8A9C9), style = MaterialTheme.typography.labelSmall)
                        androidx.compose.material3.LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = SephLoopColors.Primary,
                            trackColor = Color.White.copy(alpha = 0.18f)
                        )
                    }
                    downloadMessage?.takeIf { stage == "error" }?.let {
                        Text(it, color = Color(0xFFFFB4AB), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (showPausedIndicator) {
            Box(
                modifier = Modifier.align(Alignment.Center).size(64.dp)
                    .background(Color.Black.copy(alpha = 0.38f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = "Paused", tint = Color.White, modifier = Modifier.size(42.dp))
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            video.creator?.let { creator ->
                Box(
                    modifier = Modifier.size(56.dp)
                        .border(
                            width = 2.dp,
                            brush = Brush.sweepGradient(
                                listOf(SephLoopColors.Primary, SephLoopColors.Secondary, SephLoopColors.Primary)
                            ),
                            shape = CircleShape
                        )
                        .padding(3.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF242424))
                        .clickable {
                            onCreatorSelected(Profile(
                                id = creator.id,
                                username = creator.username,
                                displayName = creator.displayName,
                                avatarUrl = creator.avatarUrl
                            ))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (!creator.avatarUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = creator.avatarUrl,
                            contentDescription = "Open creator profile",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text(creator.username.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    if (currentUserId != creator.id) {
                        Box(
                            modifier = Modifier.align(Alignment.BottomCenter).offset(y = 10.dp).size(25.dp)
                                .clip(CircleShape).background(SephLoopColors.Primary)
                                .clickable(enabled = !followBusy) {
                                    val userId = currentUserId
                                    if (userId == null) onRequireSignIn()
                                    else {
                                        followBusy = true
                                        scope.launch {
                                            try { followingCreator = FollowRepository().toggleFollow(userId, creator.id) }
                                            catch (_: Exception) { }
                                            finally { followBusy = false }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (followingCreator) Icons.Outlined.Check else Icons.Filled.Add,
                                contentDescription = if (followingCreator) "Following" else "Follow",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                IconButton(
                    enabled = !actionBusy,
                    modifier = Modifier.size(46.dp),
                    onClick = {
                        val userId = currentUserId
                        if (userId == null) {
                            onRequireSignIn()
                            return@IconButton
                        }
                        actionBusy = true
                        scope.launch {
                            try {
                                liked = repository.toggleLike(video.id, userId)
                                likeCount = (likeCount + if (liked) 1 else -1).coerceAtLeast(0)
                            } catch (_: Exception) { } finally { actionBusy = false }
                        }
                    }
                ) {
                    Icon(
                        Icons.Filled.Favorite,
                        contentDescription = "Like",
                        tint = if (liked) SephLoopColors.Primary else Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Text(likeCount.toString(), color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                IconButton(
                    modifier = Modifier.size(46.dp),
                    onClick = {
                        showComments = true
                        commentsLoading = true
                        scope.launch {
                            try { comments = repository.getComments(video.id) }
                            catch (exception: Exception) { commentError = exception.message ?: "Unable to load comments." }
                            finally { commentsLoading = false }
                        }
                    }
                ) {
                    Icon(Icons.Filled.Chat, "Comments", tint = Color.White, modifier = Modifier.size(35.dp))
                }
                Text(commentCount.toString(), color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
            IconButton(
                enabled = !actionBusy,
                modifier = Modifier.size(46.dp),
                onClick = {
                    val userId = currentUserId
                    if (userId == null) onRequireSignIn()
                    else {
                        actionBusy = true
                        scope.launch {
                            try { bookmarked = repository.toggleBookmark(video.id, userId) }
                            catch (_: Exception) { } finally { actionBusy = false }
                        }
                    }
                }
            ) {
                Icon(Icons.Filled.Bookmark, "Save", tint = Color.White, modifier = Modifier.size(35.dp))
            }
            IconButton(
                modifier = Modifier.size(46.dp),
                onClick = { showShareSheet = true }
            ) {
                Icon(Icons.Filled.Forward, "Share", tint = Color.White, modifier = Modifier.size(35.dp))
            }
            Box(
                modifier = Modifier.size(52.dp).clip(CircleShape)
                    .background(Color(0xFF292929))
                    .clickable(enabled = video.soundId != null) {
                        video.soundId?.let(onUseSound)
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.MusicNote, contentDescription = "Original sound", tint = Color.White, modifier = Modifier.size(28.dp))
            }
        }
    }

    if (showComments) {
        val commentsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet(
            onDismissRequest = { showComments = false },
            sheetState = commentsSheetState,
            containerColor = SephLoopColors.DarkSurface,
            contentColor = Color(0xFFF7F4FA),
            dragHandle = {
                androidx.compose.material3.BottomSheetDefaults.DragHandle(
                    color = SephLoopColors.Border,
                    width = 36.dp,
                    height = 4.dp
                )
            }
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = 420.dp, max = 680.dp)
                    .padding(horizontal = 18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(Modifier.width(44.dp))
                    Text(
                        "Comments · $commentCount",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        color = Color(0xFFF7F4FA)
                    )
                    IconButton(onClick = { showComments = false }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close comments", tint = Color(0xFF161823))
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier.weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (commentsLoading && comments.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) { CircularProgressIndicator() }
                    }
                    if (!commentsLoading && comments.isEmpty() && commentError == null) {
                        Text(
                            "Be the first to comment.",
                            color = Color(0xFFB8A9C9),
                            modifier = Modifier.padding(vertical = 18.dp)
                        )
                    }
                    comments.forEach { comment ->
                        val author = commentAuthors[comment.userId]
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(start = if (comment.parentId != null) 42.dp else 0.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier.size(if (comment.parentId == null) 36.dp else 29.dp)
                                    .clip(CircleShape).background(SephLoopColors.ElevatedSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!author?.avatarUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = author?.avatarUrl,
                                        contentDescription = "Comment author",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Text(
                                        (author?.username?.firstOrNull() ?: comment.userId.firstOrNull() ?: '?').uppercase(),
                                        color = Color(0xFFF7F4FA),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        author?.displayName?.takeIf { it.isNotBlank() }
                                            ?: author?.username?.let { "@$it" }
                                            ?: comment.userId.take(8),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFFB8A9C9)
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        comment.createdAt.toCommentAge(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF8E879B)
                                    )
                                }
                                Text(
                                    comment.body,
                                    style = if (comment.parentId == null) MaterialTheme.typography.bodyMedium
                                        else MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFF7F4FA)
                                )
                                TextButton(
                                    onClick = {
                                        if (currentUserId == null) onRequireSignIn()
                                        else replyToComment = comment
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                                ) {
                                    Text("Reply", color = Color(0xFFB8A9C9), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    commentError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                    replyToComment?.let { target ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Replying to " + (commentAuthors[target.userId]?.username?.let { "@$it" } ?: target.userId.take(8)),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFB8A9C9)
                            )
                            TextButton(onClick = { replyToComment = null }) { Text("Cancel") }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(34.dp).clip(CircleShape).background(SephLoopColors.ElevatedSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!commentingProfile?.avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = commentingProfile?.avatarUrl,
                                contentDescription = "Your profile photo",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Text(
                                (commentingProfile?.username?.firstOrNull() ?: 'U').uppercase(),
                                color = Color(0xFFF7F4FA),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    OutlinedTextField(
                        value = commentText,
                        onValueChange = { commentText = it; commentError = null },
                        modifier = Modifier.weight(1f),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF161823),
                            unfocusedTextColor = Color(0xFF161823),
                            focusedBorderColor = SephLoopColors.Border,
                            unfocusedBorderColor = SephLoopColors.Border,
                            focusedContainerColor = SephLoopColors.ElevatedSurface,
                            unfocusedContainerColor = SephLoopColors.ElevatedSurface,
                            focusedLabelColor = SephLoopColors.OnMediaMuted,
                            unfocusedLabelColor = SephLoopColors.OnMediaMuted
                        ),
                        placeholder = { Text(if (currentUserId == null) "Sign in to comment" else "Add a comment…") },
                        trailingIcon = {
                            IconButton(
                                enabled = !commentsLoading && currentUserId != null && commentText.isNotBlank(),
                                onClick = {
                                    val userId = currentUserId ?: return@IconButton
                                    commentsLoading = true
                                    commentError = null
                                    scope.launch {
                                        try {
                                            repository.addComment(video.id, userId, commentText, replyToComment?.id)
                                            comments = repository.getComments(video.id)
                                            commentText = ""
                                            replyToComment = null
                                            commentCount += 1
                                        } catch (exception: Exception) {
                                            commentError = exception.message ?: "Unable to post your comment."
                                        } finally {
                                            commentsLoading = false
                                        }
                                    }
                                }
                            ) {
                                if (commentsLoading) CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = SephLoopColors.Primary
                                ) else Icon(
                                    Icons.Outlined.Send,
                                    contentDescription = "Post comment",
                                    tint = if (commentText.isNotBlank() && currentUserId != null) SephLoopColors.Primary else Color(0xFFAAAAAA)
                                )
                            }
                        },
                        enabled = currentUserId != null,
                        minLines = 1,
                        maxLines = 2
                    )
                }
            }
        }
    }

    if (showShareSheet) {
        ModalBottomSheet(
            onDismissRequest = { showShareSheet = false },
            containerColor = Color.White,
            contentColor = Color(0xFFF7F4FA),
            dragHandle = {
                androidx.compose.material3.BottomSheetDefaults.DragHandle(
                    color = SephLoopColors.Border,
                    width = 36.dp,
                    height = 4.dp
                )
            }
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Share video", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFFF7F4FA))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(onClick = {
                            showShareSheet = false
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Watch this on SephLoop: " + (video.caption ?: ""))
                            }
                            runCatching { context.startActivity(Intent.createChooser(shareIntent, "Share video")) }
                        }) {
                            Icon(Icons.Outlined.Share, "Share", tint = Color(0xFF161823), modifier = Modifier.size(28.dp))
                        }
                        Text("Share", color = Color(0xFFF7F4FA), style = MaterialTheme.typography.labelSmall)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(onClick = {
                            val userId = currentUserId
                            if (userId == null) onRequireSignIn()
                            else scope.launch {
                                runCatching {
                                    CreatorProfileRepository().toggleRepost(userId, video.id, reposted)
                                    reposted = !reposted
                                }.onFailure {
                                    downloadStage = "error"
                                    downloadMessage = it.message ?: "Could not repost this video."
                                }
                                showShareSheet = false
                            }
                        }) {
                            Icon(Icons.Outlined.Repeat, "Repost", tint = if (reposted) SephLoopColors.Primary else Color(0xFF161823), modifier = Modifier.size(28.dp))
                        }
                        Text(if (reposted) "Reposted" else "Repost", color = Color(0xFFF7F4FA), style = MaterialTheme.typography.labelSmall)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(enabled = !downloadBusy, onClick = {
                            if (currentUserId == null) {
                                showShareSheet = false
                                onRequireSignIn()
                                return@IconButton
                            }
                            downloadBusy = true
                            showShareSheet = false
                            downloadStage = "preparing"
                            downloadMessage = null
                            scope.launch {
                                try {
                                    val repository = VideoDownloadRepository()
                                    var downloadUrl: String? = null
                                    for (attempt in 0 until 90) {
                                        downloadUrl = withContext(Dispatchers.IO) {
                                            repository.getDownloadUrl(video.id)
                                        }
                                        if (downloadUrl != null) break
                                        delay(3000)
                                    }
                                    val readyUrl = downloadUrl
                                        ?: throw IllegalStateException("Your video is taking longer than expected to prepare. Please try again.")
                                    downloadStage = "saving"
                                    withContext(Dispatchers.IO) {
                                        val resolver = context.contentResolver
                                        val values = ContentValues().apply {
                                            put(MediaStore.Video.Media.DISPLAY_NAME, "SephLoop-${video.id}.mp4")
                                            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SephLoop")
                                                put(MediaStore.Video.Media.IS_PENDING, 1)
                                            }
                                        }
                                        val savedUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                                            ?: throw IllegalStateException("Unable to create a gallery video entry.")
                                        try {
                                            val output = resolver.openOutputStream(savedUri, "w")
                                                ?: throw IllegalStateException("Unable to open the gallery video file.")
                                            output.use { destination ->
                                                URL(readyUrl).openStream().use { source -> source.copyTo(destination) }
                                            }
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                                val completed = ContentValues().apply {
                                                    put(MediaStore.Video.Media.IS_PENDING, 0)
                                                }
                                                resolver.update(savedUri, completed, null, null)
                                            }
                                        } catch (exception: Exception) {
                                            resolver.delete(savedUri, null, null)
                                            throw exception
                                        }
                                    }
                                    downloadStage = "saved"
                                    downloadMessage = null
                                } catch (exception: Exception) {
                                    downloadStage = "error"
                                    downloadMessage = exception.message?.takeIf { it.isNotBlank() }
                                        ?: "The watermarked download could not be saved."
                                } finally {
                                    downloadBusy = false
                                    showShareSheet = false
                                }
                            }
                        }) {
                            if (downloadBusy) CircularProgressIndicator(modifier = Modifier.size(19.dp), color = SephLoopColors.Primary, strokeWidth = 2.dp)
                            else Icon(Icons.Outlined.Download, "Download", tint = Color(0xFF161823), modifier = Modifier.size(28.dp))
                        }
                        Text("Download", color = Color(0xFFF7F4FA), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

}


private fun String.toCommentAge(): String {
    return runCatching {
        val created = java.time.Instant.parse(this)
        val seconds = java.time.Duration.between(created, java.time.Instant.now()).seconds.coerceAtLeast(0)
        when {
            seconds < 60 -> "now"
            seconds < 3600 -> "${seconds / 60}m"
            seconds < 86400 -> "${seconds / 3600}h"
            seconds < 604800 -> "${seconds / 86400}d"
            else -> java.time.format.DateTimeFormatter.ofPattern("MMM d")
                .withZone(java.time.ZoneId.systemDefault()).format(created)
        }
    }.getOrDefault("")
}
