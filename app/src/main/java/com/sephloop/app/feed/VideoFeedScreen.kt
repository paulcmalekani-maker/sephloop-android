package com.sephloop.app.feed

import android.Manifest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import android.content.pm.PackageManager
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
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.Icons
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.FollowRepository
import com.sephloop.app.data.FeedMode
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoFeedRepository
import com.sephloop.app.data.VideoInteractionRepository
import com.sephloop.app.data.VideoPlaybackRepository
import com.sephloop.app.data.VideoMediaCache
import com.sephloop.app.data.OfflineCache
import com.sephloop.app.data.NetworkStatus
import com.sephloop.app.data.VideoDownloadRepository
import com.sephloop.app.data.B2DownloadClient
import com.sephloop.app.data.DownloadHttpException
import com.sephloop.app.data.PermanentDownloadException
import com.sephloop.app.profile.CreatorProfileRepository
import com.sephloop.app.ui.SephLoopColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun VideoFeedScreen(
    onCreatorSelected: (Profile) -> Unit,
    onOpenHashtag: (String) -> Unit = {},
    onUseSound: (String) -> Unit = {},
    onOpenDiscover: () -> Unit = {},
    onOpenLive: () -> Unit = {},
    onRequireSignIn: () -> Unit,
    postedVideoId: String? = null,
    showPostedSuccess: Boolean = false,
    postedBannerAlreadyShown: Boolean = false,
    onPostedSuccessShown: () -> Unit = {},
    onPostedSuccessDismissed: () -> Unit = {}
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
    var postedBannerVisible by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val settingsPrefs = remember(context) {
        context.getSharedPreferences("sephloop_settings", android.content.Context.MODE_PRIVATE)
    }
    var dataSaverEnabled by remember(settingsPrefs) {
        mutableStateOf(settingsPrefs.getBoolean("data_saver", false))
    }
    DisposableEffect(settingsPrefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "data_saver") {
                dataSaverEnabled = prefs.getBoolean("data_saver", false)
            }
        }
        settingsPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { settingsPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val networkOnline by NetworkStatus.online.collectAsState()
    val prefetchedPlaybackUrls = remember { mutableStateMapOf<String, String>() }
    var publicMediaDataSourceFactory by remember { mutableStateOf<DataSource.Factory?>(null) }

    // SimpleCache opens and indexes files. Build it away from the UI thread.
    LaunchedEffect(context) {
        publicMediaDataSourceFactory = withContext(Dispatchers.IO) {
            runCatching { VideoMediaCache.dataSourceFactory(context) }
                .getOrElse {
                    DefaultDataSource.Factory(
                        context.applicationContext,
                        DefaultHttpDataSource.Factory()
                            .setConnectTimeoutMs(15_000)
                            .setReadTimeoutMs(30_000)
                            .setAllowCrossProtocolRedirects(false)
                    )
                }
        }
    }

    LaunchedEffect(postedVideoId, showPostedSuccess, videos.firstOrNull()?.id) {
        if (showPostedSuccess && !postedBannerAlreadyShown && !postedVideoId.isNullOrBlank() && videos.firstOrNull()?.id == postedVideoId) {
            postedBannerVisible = true
            onPostedSuccessShown()
            delay(4_000)
            if (postedBannerVisible) {
                postedBannerVisible = false
                onPostedSuccessDismissed()
            }
        } else {
            postedBannerVisible = false
        }
    }

    LaunchedEffect(refreshKey, selectedMode, networkOnline, postedVideoId) {
        videos = if (postedVideoId.isNullOrBlank()) OfflineCache.readFeed(selectedMode) else emptyList()
        loading = true
        error = null
        loadMoreError = null
        if (!networkOnline) {
            if (videos.isEmpty()) error = "offline"
            loading = false
            return@LaunchedEffect
        }
        nextCursor = null
        hasMore = false
        try {
            val result = withContext(Dispatchers.IO) {
                val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
                val loadedProfile = runCatching {
                    userId?.let { ProfileRepository().getProfile(it) }
                }.getOrNull()
                val repository = VideoFeedRepository()
                val postedVideo = if (selectedMode == FeedMode.FOR_YOU && !postedVideoId.isNullOrBlank()) {
                    repository.getVideoById(postedVideoId)
                } else null
                if (selectedMode == FeedMode.FOR_YOU && !postedVideoId.isNullOrBlank() && postedVideo == null) {
                    throw IllegalStateException("Your newly posted video is not available yet.")
                }
                val page = if (postedVideo != null) {
                    runCatching { repository.getFeed(selectedMode) }.getOrNull()
                } else {
                    repository.getFeed(selectedMode)
                }
                val orderedVideos = if (postedVideo != null) {
                    listOf(postedVideo) + page?.videos.orEmpty().filterNot { it.id == postedVideo.id }
                } else {
                    page?.videos ?: emptyList()
                }
                Triple(loadedProfile, page, orderedVideos)
            }
            result.first?.let { profile = it }
            if (result.third.isNotEmpty() || videos.isEmpty()) {
                videos = result.third
            }
            nextCursor = result.second?.nextCursor
            hasMore = result.second?.hasMore ?: false
        } catch (_: Exception) {
            // Keep the last feed visible. Only an empty feed needs a retry affordance.
            if (videos.isEmpty()) error = "offline"
        } finally {
            loading = false
        }
    }

    PullToRefreshBox(
        isRefreshing = loading && videos.isNotEmpty(),
        onRefresh = { refreshKey++ },
        modifier = Modifier.fillMaxSize()
    ) {
    Column(modifier = Modifier.fillMaxSize().background(SephLoopColors.SephDark)) {
        when {
            videos.isEmpty() && loading -> CenterFeedMessage {
                CircularProgressIndicator(color = SephLoopColors.SephWhite)
            }
            videos.isEmpty() && error != null -> CenterFeedMessage {
                IconButton(onClick = { refreshKey++ }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Retry loading feed",
                        tint = SephLoopColors.SephWhite, modifier = Modifier.size(34.dp))
                }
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
                    color = SephLoopColors.SephWhite
                )
                Text(emptyMessage, color = SephLoopColors.SephGrey)
                Button(onClick = { refreshKey++ }) { Text("Refresh feed") }
            }
            else -> {
                val pagerState = rememberPagerState(pageCount = { videos.size + if (!hasMore && videos.isNotEmpty()) 1 else 0 })

                // Fetch only the next video's short-lived URL. Do not create a
                // second player or download video bytes until that page is visible.
                LaunchedEffect(pagerState.currentPage, videos) {
                    val currentVideo = videos.getOrNull(pagerState.currentPage)
                    val nextVideo = videos.getOrNull(pagerState.currentPage + 1)
                    val keepIds = listOfNotNull(currentVideo?.id, nextVideo?.id).toSet()
                    prefetchedPlaybackUrls.keys.retainAll(keepIds)
                    if (nextVideo != null &&
                        nextVideo.mediaType == "video" &&
                        nextVideo.playbackUrl.isNullOrBlank()
                    ) {
                        try {
                            val url = withContext(Dispatchers.IO) {
                                VideoPlaybackRepository().refreshPlaybackUrl(nextVideo.id)
                            }
                            prefetchedPlaybackUrls[nextVideo.id] = url
                        } catch (_: Exception) {
                            // The next page can request its own URL when it becomes active.
                        }
                    }
                }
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
                            loadMoreError = "Unable to load more videos. Tap to retry."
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
                            Box(Modifier.fillMaxSize().background(SephLoopColors.SephDark))
                        } else {
                            VideoFeedItem(
                                video = videos[page],
                                active = pagerState.currentPage == page,
                                prefetchedPlaybackUrl = prefetchedPlaybackUrls[videos[page].id],
                                dataSaverEnabled = dataSaverEnabled,
                                publicMediaDataSourceFactory = publicMediaDataSourceFactory,
                                onCreatorSelected = onCreatorSelected,
                                onOpenHashtag = onOpenHashtag,
                                onUseSound = onUseSound,
                                onRequireSignIn = onRequireSignIn
                            )
                        }
                    }
                    Box(
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .height(132.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(SephLoopColors.SephDark.copy(alpha = 0.48f), Color.Transparent)
                                )
                            )
                    )
                    Row(
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onOpenLive, modifier = Modifier.size(42.dp)) {
                            Icon(Icons.Outlined.LiveTv, contentDescription = "Open LIVE", tint = SephLoopColors.SephWhite, modifier = Modifier.size(24.dp).graphicsLayer { shadowElevation = 4.dp.toPx(); ambientShadowColor = SephLoopColors.SephDark; spotShadowColor = SephLoopColors.SephDark })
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
                                    }.padding(horizontal = 9.dp, vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        mode.label,
                                        color = if (selectedMode == mode) SephLoopColors.SephWhite else SephLoopColors.SephGrey,
                                        fontWeight = if (selectedMode == mode) FontWeight.Bold else FontWeight.Medium,
                                        style = MaterialTheme.typography.titleMedium.copy(shadow = Shadow(SephLoopColors.SephDark.copy(alpha = 0.9f), Offset(0f, 2f), 4f))
                                    )
                                    Box(
                                        Modifier.width(if (selectedMode == mode) 22.dp else 0.dp)
                                            .height(2.dp)
                                            .background(SephLoopColors.SephWhite, CircleShape)
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = onOpenDiscover,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = "Search videos", tint = SephLoopColors.SephWhite, modifier = Modifier.size(24.dp).graphicsLayer { shadowElevation = 4.dp.toPx(); ambientShadowColor = SephLoopColors.SephDark; spotShadowColor = SephLoopColors.SephDark })
                        }
                    }
                    if (loadingMore) {
                        Text(
                            "Loading more videos…",
                            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                            color = SephLoopColors.SephWhite
                        )
                    }
                    loadMoreError?.let { message ->
                        TextButton(
                            onClick = { loadMoreRetryKey++ },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                        ) { Text("$message · Retry", color = SephLoopColors.SephWhite) }
                    }
                    Column(
                        modifier = Modifier.align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp)
                    ) {
                    AnimatedVisibility(
                        visible = postedBannerVisible,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut()
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().height(52.dp)
                                .shadow(7.dp, RoundedCornerShape(14.dp))
                                .pointerInput(postedVideoId) {
                                    var dragDistance = 0f
                                    detectVerticalDragGestures(
                                        onVerticalDrag = { _, amount -> dragDistance += amount },
                                        onDragEnd = {
                                            if (dragDistance < -20f && postedBannerVisible) {
                                                postedBannerVisible = false
                                                onPostedSuccessDismissed()
                                            }
                                            dragDistance = 0f
                                        }
                                    )
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            tonalElevation = 0.dp
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Video posted",
                                    color = Color.Black,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    }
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

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
private fun VideoFeedItem(
    video: Video,
    active: Boolean,
    prefetchedPlaybackUrl: String? = null,
    dataSaverEnabled: Boolean = false,
    publicMediaDataSourceFactory: DataSource.Factory? = null,
    onCreatorSelected: (Profile) -> Unit,
    onOpenHashtag: (String) -> Unit,
    onUseSound: (String) -> Unit,
    onRequireSignIn: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repository = remember { VideoInteractionRepository() }
    var playbackUrl by remember(video.id) { mutableStateOf(if (dataSaverEnabled) null else prefetchedPlaybackUrl ?: video.playbackUrl) }
    var thumbnailUrl by remember(video.id) { mutableStateOf(video.thumbnailUrl) }
    var playbackRefreshInProgress by remember(video.id) { mutableStateOf(false) }
    var playbackRefreshAttempted by remember(video.id) { mutableStateOf(false) }
    var appliedDataSaver by remember(video.id) { mutableStateOf(dataSaverEnabled) }
    var playbackError by remember(video.id) { mutableStateOf<String?>(null) }

    fun refreshPlaybackUrl() {
        if (playbackRefreshInProgress) return
        playbackRefreshInProgress = true
        playbackRefreshAttempted = true
        scope.launch {
            try {
                playbackUrl = withContext(Dispatchers.IO) {
                    VideoPlaybackRepository().refreshPlaybackUrl(video.id, dataSaverEnabled)
                }
                playbackError = null
                appliedDataSaver = dataSaverEnabled
            } catch (_: Exception) {
                playbackError = "Secure playback is unavailable. Try refreshing the feed."
            } finally {
                playbackRefreshInProgress = false
            }
        }
    }

    LaunchedEffect(prefetchedPlaybackUrl, dataSaverEnabled) {
        if (!dataSaverEnabled && playbackUrl.isNullOrBlank() && !prefetchedPlaybackUrl.isNullOrBlank()) {
            playbackUrl = prefetchedPlaybackUrl
        }
    }

    // Only the visible feed item owns a player. Pager neighbours must not
    // create ExoPlayers or start preparing network video streams in advance.
    val player = remember(
        video.id, playbackUrl, video.mediaType, video.visibility, active,
        publicMediaDataSourceFactory
    ) {
        val mediaSourceFactory = if (video.visibility == "public") {
            publicMediaDataSourceFactory?.let { DefaultMediaSourceFactory(it) }
        } else {
            DefaultMediaSourceFactory(
                DefaultDataSource.Factory(
                        context.applicationContext,
                        DefaultHttpDataSource.Factory()
                            .setConnectTimeoutMs(15_000)
                            .setReadTimeoutMs(30_000)
                            .setAllowCrossProtocolRedirects(false)
                    )
            )
        }
        if (!active || video.mediaType != "video" || mediaSourceFactory == null) {
            null
        } else {
            playbackUrl?.let {
                ExoPlayer.Builder(context)
                    .setMediaSourceFactory(mediaSourceFactory)
                    .build().apply {
                        setMediaItem(
                            MediaItem.Builder()
                                .setUri(it)
                                .setCustomCacheKey(
                                    "${video.id}:${if (dataSaverEnabled) "data-saver" else "normal"}"
                                )
                                .build()
                        )
                        repeatMode = Player.REPEAT_MODE_ONE
                        playWhenReady = false
                        prepare()
                    }
            }
        }
    }

    var currentUserId by remember(video.id) { mutableStateOf<String?>(null) }
    var liked by remember(video.id) { mutableStateOf(false) }
    var likePopped by remember(video.id) { mutableStateOf(false) }
    var savePopped by remember(video.id) { mutableStateOf(false) }
    var followingCreator by remember(video.id) { mutableStateOf(false) }
    var showFollowCheck by remember(video.id) { mutableStateOf(false) }
    var showFollowButton by remember(video.id) { mutableStateOf(true) }
    var discPlaying by remember(video.id) { mutableStateOf(active) }
    var followBusy by remember(video.id) { mutableStateOf(false) }
    var bookmarked by remember(video.id) { mutableStateOf(false) }
    var reposted by remember(video.id) { mutableStateOf(false) }
    var likeCount by remember(video.id) { mutableStateOf(video.likeCount) }
    var commentCount by remember(video.id) { mutableStateOf(video.commentCount) }
    var bookmarkCount by remember(video.id) { mutableStateOf(video.bookmarkCount) }
    val likeScale by animateFloatAsState(if (likePopped) 1.18f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "like-pop")
    val saveScale by animateFloatAsState(if (savePopped) 1.15f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "save-pop")
    val followScale by animateFloatAsState(if (showFollowButton) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "follow-disappear")
    LaunchedEffect(likePopped) { if (likePopped) { delay(140L); likePopped = false } }
    LaunchedEffect(savePopped) { if (savePopped) { delay(140L); savePopped = false } }
    var actionBusy by remember(video.id) { mutableStateOf(false) }
    var downloadBusy by remember(video.id) { mutableStateOf(false) }
    var downloadStage by remember(video.id) { mutableStateOf<String?>(null) }
    var downloadProgress by remember(video.id) { mutableStateOf(0f) }
    var downloadMessage by remember(video.id) { mutableStateOf<String?>(null) }
    var showComments by remember(video.id) { mutableStateOf(false) }
    var showShareSheet by remember(video.id) { mutableStateOf(false) }
    var commentingProfile by remember(video.id) { mutableStateOf<Profile?>(null) }

    fun startVideoDownload() {
        if (downloadBusy) return
        downloadBusy = true
        showShareSheet = false
        downloadStage = "preparing"
        downloadProgress = 0f
        downloadMessage = null
        scope.launch {
            try {
                val repository = VideoDownloadRepository()
                var downloadUrl: String? = null
                var waitBeforeRetryMs = 1_500L
                for (attempt in 0 until 8) {
                    downloadUrl = withContext(Dispatchers.IO) {
                        repository.getDownloadUrl(video.id)
                    }
                    if (downloadUrl != null) break
                    if (attempt < 7) {
                        delay(waitBeforeRetryMs)
                        waitBeforeRetryMs = (waitBeforeRetryMs * 2).coerceAtMost(15_000L)
                    }
                }
                val readyUrl = downloadUrl
                    ?: throw IllegalStateException("The branded video download is still being prepared. Please try again shortly.")

                downloadStage = "saving"
                val isImage = video.mediaType == "image"
                val mime = if (isImage) video.mimeType ?: "image/jpeg" else "video/mp4"
                val extension = when (mime) {
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    "image/jpeg" -> "jpg"
                    "video/quicktime" -> "mov"
                    "video/webm" -> "webm"
                    else -> "mp4"
                }
                val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

                var savedSuccessfully = false
                var lastDownloadError: Exception? = null
                for (attempt in 0 until 3) {
                    try {
                        val attemptUrl = if (attempt == 0) readyUrl else {
                            withContext(Dispatchers.IO) {
                                repository.getDownloadUrl(video.id)
                            } ?: throw java.io.IOException("A fresh download link is not ready yet.")
                        }
                        withContext(Dispatchers.IO) {
                            val resolver = context.contentResolver
                            val values = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, "SephLoop-" + video.id + "." + extension)
                                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    put(MediaStore.MediaColumns.RELATIVE_PATH, if (isImage) "Pictures/SephLoop" else "Movies/SephLoop")
                                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                                }
                            }
                            val savedUri = resolver.insert(collection, values)
                                ?: throw IllegalStateException("Unable to create a gallery media entry.")
                            try {
                                val output = resolver.openOutputStream(savedUri, "w")
                                    ?: throw IllegalStateException("Unable to open the gallery media file.")
                                output.use { destination ->
                                    B2DownloadClient().download(
                                        signedUrl = attemptUrl,
                                        destination = destination,
                                        expectedMimeType = mime
                                    ) { downloaded, total ->
                                        if (total > 0L) {
                                            scope.launch(Dispatchers.Main) {
                                                downloadProgress = (downloaded.toFloat() / total.toFloat())
                                                    .coerceIn(0f, 1f)
                                            }
                                        }
                                    }
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    val completed = ContentValues().apply {
                                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                                    }
                                    val rowsUpdated = resolver.update(savedUri, completed, null, null)
                                    if (rowsUpdated != 1) {
                                        throw IllegalStateException("The media could not be saved to your gallery.")
                                    }
                                }
                            } catch (exception: Exception) {
                                resolver.delete(savedUri, null, null)
                                throw exception
                            }
                        }
                        savedSuccessfully = true
                        break
                    } catch (exception: Exception) {
                        if (exception is kotlinx.coroutines.CancellationException) throw exception
                        lastDownloadError = exception
                        val retryable = when (exception) {
                            is PermanentDownloadException -> false
                            is DownloadHttpException -> exception.retryable
                            is java.io.IOException -> true
                            else -> false
                        }
                        if (!retryable || attempt == 2) throw exception
                        delay(1_000L * (1L shl attempt))
                    }
                }
                if (!savedSuccessfully) {
                    throw lastDownloadError
                        ?: java.io.IOException("The media could not be downloaded.")
                }
                downloadProgress = 1f
                downloadStage = "saved"
                downloadMessage = null
            } catch (exception: kotlinx.coroutines.CancellationException) {
                throw exception
            } catch (exception: Exception) {
                downloadStage = "error"
                downloadMessage = exception.message?.takeIf { it.isNotBlank() }
                    ?: "The original media could not be saved to your gallery."
            } finally {
                downloadBusy = false
                showShareSheet = false
            }
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVideoDownload()
        } else {
            downloadStage = "error"
            downloadMessage = "Allow storage access to save media on this Android version."
        }
    }

    LaunchedEffect(video.id, active) {
        if (!active) return@LaunchedEffect
        try {
            val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            currentUserId = userId
            if (userId != null) {
                commentingProfile = runCatching { ProfileRepository().getProfile(userId) }.getOrNull()
                liked = repository.isLiked(video.id, userId)
                bookmarked = repository.isBookmarked(video.id, userId)
                reposted = CreatorProfileRepository().isReposted(userId, video.id)
                video.creator?.let { creator ->
                    if (creator.id != userId) {
                        followingCreator = FollowRepository().isFollowing(userId, creator.id)
                        showFollowButton = !followingCreator
                    }
                }
            }
        } catch (_: Exception) {
            // The feed remains viewable if interaction state cannot be loaded.
        }
    }

    LaunchedEffect(active, video.id, lifecycleOwner) {
        if (!active) return@LaunchedEffect

        var visibleMs = 0L
        while (isActive && visibleMs < 3000L) {
            delay(100L)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                visibleMs += 100L
            }
        }

        if (isActive && visibleMs >= 3000L) {
            runCatching {
                repository.recordView(
                    video.id,
                    java.util.UUID.randomUUID().toString()
                )
            }
        }
    }

    LaunchedEffect(active, currentUserId, player, video.id) {
        if (active) { player?.play(); discPlaying = true } else { player?.pause(); discPlaying = false }
        if (!active || player == null || currentUserId == null) return@LaunchedEffect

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
                    if (unreportedWatchMs >= 10_000L) {
                        runCatching {
                            repository.recordWatch(video.id, unreportedWatchMs / 1000.0)
                        }
                        unreportedWatchMs = 0L
                    }
                }
                lastObservedPositionMs = positionMs
            }
            delay(2000L)
        }
    }

    LaunchedEffect(video.id, active, dataSaverEnabled) {
        if (
            active &&
            video.mediaType == "video" &&
            (playbackUrl.isNullOrBlank() || appliedDataSaver != dataSaverEnabled)
        ) {
            // Refresh only when needed or when the quality preference changes.
            refreshPlaybackUrl()
        }
    }
    LaunchedEffect(active, video.id, video.mediaType) {
        if (!active || video.mediaType != "image") return@LaunchedEffect
        while (isActive) {
            runCatching {
                thumbnailUrl = withContext(Dispatchers.IO) {
                    VideoPlaybackRepository().refreshThumbnailUrl(video.id)
                }
            }
            delay(10 * 60 * 1000L)
        }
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
    Box(modifier = Modifier.fillMaxSize().background(SephLoopColors.SephDark)) {
        if (player != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize().pointerInput(player) {
                    detectTapGestures(
                        onTap = {
                            if (player.isPlaying) {
                                player.pause()
                                discPlaying = false
                                showPausedIndicator = true
                            } else {
                                player.play()
                                discPlaying = true
                                showPausedIndicator = false
                            }
                        },
                        onDoubleTap = {
                            val userId = currentUserId
                            if (userId == null) {
                                onRequireSignIn()
                            } else if (!liked) {
                                likePopped = true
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
        } else if (thumbnailUrl != null) {
            AsyncImage(
                model = thumbnailUrl,
                contentDescription = if (video.mediaType == "image") "Photo post" else "Video thumbnail",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                if (video.mediaType == "image") "Photo preview is unavailable." else "Video preview will appear when the secure playback URL is available.",
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                color = SephLoopColors.SephWhite
            )
        }

        Box(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .height(228.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            SephLoopColors.SephDark.copy(alpha = 0.34f),
                            SephLoopColors.SephDark.copy(alpha = 0.78f)
                        )
                    )
                )
        )
        var captionExpanded by remember(video.id) { mutableStateOf(false) }
        val captionText = video.caption?.trim().orEmpty()
        val soundScrollState = rememberScrollState()
        LaunchedEffect(video.id, soundScrollState.maxValue) {
            while (soundScrollState.maxValue > 0) {
                delay(1200L)
                soundScrollState.animateScrollTo(soundScrollState.maxValue, tween(9000, easing = LinearEasing))
                delay(500L)
                soundScrollState.scrollTo(0)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart)
                .fillMaxWidth(0.70f)
                .padding(start = 12.dp, end = 8.dp, bottom = 132.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            video.creator?.let { creator ->
                Row(
                    modifier = Modifier.clickable {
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "@${creator.username}",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            shadow = Shadow(SephLoopColors.SephDark.copy(alpha = 0.9f), Offset(0f, 2f), 4f)
                        ),
                        fontWeight = FontWeight.Bold,
                        color = SephLoopColors.SephWhite
                    )
                    if (creator.isVerified) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = "Verified creator",
                            tint = SephLoopColors.SephWhite,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            if (captionText.isNotBlank()) {
                val captionAnnotated = remember(video.id, captionText, captionExpanded) {
                    val builder = androidx.compose.ui.text.buildAnnotatedString {
                        val visibleText = if (!captionExpanded && captionText.length > 85) {
                            captionText.take(82).trimEnd() + "… more"
                        } else captionText
                        append(visibleText)
                        Regex("#[A-Za-z0-9_]{1,30}").findAll(visibleText).forEach { match ->
                            addStringAnnotation("hashtag", match.value.removePrefix("#"), match.range.first, match.range.last + 1)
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
                    builder
                }
                androidx.compose.foundation.text.ClickableText(
                    text = captionAnnotated,
                    style = MaterialTheme.typography.bodyMedium.copy(color = SephLoopColors.SephWhite),
                    maxLines = if (captionExpanded) Int.MAX_VALUE else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    onClick = { offset ->
                        val hashtag = captionAnnotated.getStringAnnotations("hashtag", offset, offset).firstOrNull()
                        if (hashtag != null) onOpenHashtag(hashtag.item)
                        else captionExpanded = !captionExpanded
                    }
                )
            }
            if (video.mediaType == "video") {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(soundScrollState).clickable { onUseSound(video.soundId ?: "") },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = SephLoopColors.SephWhite, modifier = Modifier.size(15.dp))
                    Text(video.soundId?.let { "Original sound · SephLoop" } ?: "Original sound - SephLoop", style = MaterialTheme.typography.labelMedium.copy(shadow = Shadow(SephLoopColors.SephDark.copy(alpha = 0.9f), Offset(0f, 2f), 4f)), color = SephLoopColors.SephWhite, maxLines = 1)
                }
            }
            Text(
                if (video.mediaType == "image") "${formatFeedCount(video.viewCount.toLong())} views · Photo" else "${formatFeedCount(video.viewCount.toLong())} views · ${video.durationSeconds.toInt()} sec",
                style = MaterialTheme.typography.labelSmall,
                color = SephLoopColors.SephGrey
            )
            if (video.mediaType == "video" && playbackRefreshInProgress) Text("Preparing video…", color = SephLoopColors.SephWhite, style = MaterialTheme.typography.labelSmall)
            if (video.mediaType == "video") playbackError?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, modifier = Modifier.weight(1f), color = SephLoopColors.SephPink, style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = { playbackError = null; playbackRefreshAttempted = false; refreshPlaybackUrl() }) { Text("Retry", color = SephLoopColors.SephWhite) }
                }
            }
            downloadStage?.let { stage ->
                Column(
                    modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                        .background(SephLoopColors.SephDarkSoft.copy(alpha = 0.92f)).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (stage == "saved") Icon(Icons.Outlined.Check, contentDescription = null, tint = SephLoopColors.SephWhite)
                        else if (stage == "error") Icon(Icons.Outlined.Close, contentDescription = null, tint = SephLoopColors.SephPink)
                        else CircularProgressIndicator(modifier = Modifier.size(19.dp), color = SephLoopColors.SephPurple, strokeWidth = 2.dp)
                        Text(when (stage) { "preparing" -> "Preparing original media"; "saving" -> "Saving to your gallery"; "saved" -> "Original media saved"; else -> "Download couldn't be completed" }, color = SephLoopColors.SephWhite, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                    }
                    if (stage == "preparing" || stage == "saving") {
                        Text(if (stage == "preparing") "Preparing your original file…" else "Your original file is being saved.", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
                        androidx.compose.material3.LinearProgressIndicator(progress = { if (stage == "saving") downloadProgress else 0.35f }, modifier = Modifier.fillMaxWidth(), color = SephLoopColors.SephPurple, trackColor = SephLoopColors.SephGrey.copy(alpha = 0.25f))
                    }
                    downloadMessage?.takeIf { stage == "error" }?.let { Text(it, color = SephLoopColors.SephPink, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
        if (showPausedIndicator) {
            Icon(
                Icons.Outlined.PlayArrow,
                contentDescription = "Paused",
                tint = SephLoopColors.SephWhite.copy(alpha = 0.78f),
                modifier = Modifier.align(Alignment.Center).size(60.dp)
            )
        }
        Column(
            modifier = Modifier.align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 100.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            video.creator?.let { creator ->
                Box(
                    modifier = Modifier.size(48.dp)
                        .border(
                            width = 2.dp,
                            brush = SephLoopColors.SephGradient,
                            shape = CircleShape
                        )
                        .padding(2.dp)
                        .background(SephLoopColors.SephDarkSoft, CircleShape)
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
                            modifier = Modifier.fillMaxSize().clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text(creator.username.take(1).uppercase(), color = SephLoopColors.SephWhite, fontWeight = FontWeight.Bold)
                    }
                    if (currentUserId != creator.id && (showFollowButton || followingCreator)) {
                        Box(
                            modifier = Modifier.align(Alignment.BottomCenter).offset(y = 8.dp).size(19.dp * followScale)
                                .shadow(8.dp, CircleShape)
                                .border(1.dp, SephLoopColors.SephWhite, CircleShape)
                                .clip(CircleShape)
                                .then(if (followingCreator) Modifier.background(SephLoopColors.SephWhite) else Modifier.background(SephLoopColors.SephGradient))
                                .graphicsLayer { scaleX = followScale; scaleY = followScale }
                                .clickable(enabled = !followBusy) {
                                    val userId = currentUserId
                                    if (userId == null) onRequireSignIn()
                                    else {
                                        followBusy = true
                                        scope.launch {
                                            try {
                                                followingCreator = FollowRepository().toggleFollow(userId, creator.id)
                                                if (followingCreator) {
                                                    showFollowButton = true
                                                    showFollowCheck = true
                                                    delay(1000L)
                                                    showFollowCheck = false
                                                    delay(150L)
                                                    showFollowButton = false
                                                } else {
                                                    showFollowButton = true
                                                    showFollowCheck = false
                                                }
                                            } catch (_: Exception) { } finally { followBusy = false }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (followingCreator) Icons.Outlined.Check else Icons.Filled.Add,
                                contentDescription = if (followingCreator) "Following" else "Follow",
                                tint = if (followingCreator) SephLoopColors.SephPurple else SephLoopColors.SephWhite,
                                modifier = Modifier.size(13.dp)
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
                                likePopped = true
                                likeCount = (likeCount + if (liked) 1 else -1).coerceAtLeast(0)
                            } catch (_: Exception) { } finally { actionBusy = false }
                        }
                    }
                ) {
                    Icon(
                        Icons.Filled.Favorite,
                        contentDescription = "Like",
                        tint = if (liked) SephLoopColors.SephPurple else SephLoopColors.SephWhite,
                        modifier = Modifier.size(37.dp).graphicsLayer { scaleX = likeScale; scaleY = likeScale }
                    )
                }
                Text(formatFeedCount(likeCount), color = SephLoopColors.SephWhite, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, shadow = Shadow(SephLoopColors.SephDark.copy(alpha = 0.9f), Offset(0f, 2f), 4f)), fontWeight = FontWeight.Bold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                IconButton(
                    modifier = Modifier.size(46.dp),
                    onClick = { showComments = true }
                ) {
                    FeedCommentIcon()
                }
                Text(formatFeedCount(commentCount), color = SephLoopColors.SephWhite, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, shadow = Shadow(SephLoopColors.SephDark.copy(alpha = 0.9f), Offset(0f, 2f), 4f)), fontWeight = FontWeight.Bold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                IconButton(
                    enabled = !actionBusy,
                    modifier = Modifier.size(46.dp),
                    onClick = {
                        val userId = currentUserId
                        if (userId == null) onRequireSignIn()
                        else {
                            actionBusy = true
                            scope.launch {
                                try {
                                    bookmarked = repository.toggleBookmark(video.id, userId)
                                    bookmarkCount = (bookmarkCount + if (bookmarked) 1 else -1).coerceAtLeast(0)
                                    savePopped = true
                                } catch (_: Exception) {
                                } finally {
                                    actionBusy = false
                                }
                            }
                        }
                    }
                ) {
                    Icon(
                        Icons.Filled.Bookmark,
                        contentDescription = "Save",
                        tint = if (bookmarked) SephLoopColors.SephPurple else SephLoopColors.SephWhite,
                        modifier = Modifier.size(32.dp).graphicsLayer { scaleX = saveScale; scaleY = saveScale }
                    )
                }
                Text(
                    formatFeedCount(bookmarkCount),
                    color = SephLoopColors.SephWhite,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 12.sp,
                        shadow = Shadow(SephLoopColors.SephDark.copy(alpha = 0.9f), Offset(0f, 2f), 4f)
                    ),
                    fontWeight = FontWeight.Bold
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                IconButton(
                    enabled = !downloadBusy,
                    modifier = Modifier.size(46.dp),
                    onClick = {
                        if (currentUserId == null) {
                            onRequireSignIn()
                        } else if (
                            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            startVideoDownload()
                        }
                    }
                ) {
                    if (downloadBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(23.dp),
                            color = SephLoopColors.SephWhite,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Outlined.Download,
                            contentDescription = "Download video",
                            tint = SephLoopColors.SephWhite,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            }
            if (video.mediaType == "video") {
                val discTransition = rememberInfiniteTransition(label = "sound-disc")
                val discRotation by discTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(7000, easing = LinearEasing)),
                    label = "sound-disc-rotation"
                )
                val noteRise by discTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
                    label = "sound-note-rise"
                )
                val secondNoteRise by discTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(1400, delayMillis = 650, easing = LinearEasing)),
                    label = "sound-second-note-rise"
                )
                Box(
                    modifier = Modifier.size(42.dp)
                        .border(1.dp, SephLoopColors.SephGradient, CircleShape)
                        .clip(CircleShape)
                        .background(SephLoopColors.SephDark)
                        .graphicsLayer { rotationZ = if (discPlaying) discRotation else 0f }
                        .clickable { onUseSound(video.soundId ?: "") },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(color = SephLoopColors.SephGrey.copy(alpha = 0.55f), radius = size.minDimension * 0.39f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                        drawCircle(color = SephLoopColors.SephGrey.copy(alpha = 0.35f), radius = size.minDimension * 0.31f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                    }
                    if (!video.creator?.avatarUrl.isNullOrBlank()) {
                        AsyncImage(model = video.creator?.avatarUrl, contentDescription = "Open sound", modifier = Modifier.size(21.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    } else {
                        Icon(Icons.Outlined.MusicNote, contentDescription = "Original sound", tint = SephLoopColors.SephWhite, modifier = Modifier.size(20.dp))
                    }
                    Text("♪", color = SephLoopColors.SephWhite, modifier = Modifier.align(Alignment.CenterStart)
                        .offset(x = (-13).dp, y = (-10f * noteRise).dp)
                        .graphicsLayer { alpha = if (discPlaying) 1f - noteRise else 0f })
                    Text("♫", color = SephLoopColors.SephWhite, modifier = Modifier.align(Alignment.CenterStart)
                        .offset(x = (-8).dp, y = (-8f * secondNoteRise).dp)
                        .graphicsLayer { alpha = if (discPlaying) 1f - secondNoteRise else 0f })
                }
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
            onRequireSignIn = onRequireSignIn,
            onCountChanged = { delta ->
                commentCount = (commentCount + delta).coerceAtLeast(0)
            }
        )
    }

    if (showShareSheet) {
        ModalBottomSheet(
            onDismissRequest = { showShareSheet = false },
            containerColor = SephLoopColors.SephWhite,
            contentColor = SephLoopColors.SephDark,
            dragHandle = {
                androidx.compose.material3.BottomSheetDefaults.DragHandle(
                    color = SephLoopColors.SephGrey,
                    width = 36.dp,
                    height = 4.dp
                )
            }
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Share video", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = SephLoopColors.SephDark)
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
                            Icon(Icons.Outlined.Share, "Share", tint = SephLoopColors.SephDark, modifier = Modifier.size(28.dp))
                        }
                        Text("Share", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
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
                            Icon(Icons.Outlined.Repeat, "Repost", tint = if (reposted) SephLoopColors.SephPurple else SephLoopColors.SephDark, modifier = Modifier.size(28.dp))
                        }
                        Text(if (reposted) "Reposted" else "Repost", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(enabled = !downloadBusy, onClick = {
                            if (currentUserId == null) {
                                showShareSheet = false
                                onRequireSignIn()
                                return@IconButton
                            }
                            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            } else {
                                startVideoDownload()
                            }
                        }) {
                            if (downloadBusy) CircularProgressIndicator(modifier = Modifier.size(19.dp), color = SephLoopColors.SephPurple, strokeWidth = 2.dp)
                            else Icon(Icons.Outlined.Download, "Download", tint = SephLoopColors.SephDark, modifier = Modifier.size(28.dp))
                        }
                        Text("Download", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

}


private fun formatFeedCount(value: Long): String = when {
    value >= 1_000_000 -> "${value / 1_000_000}M"
    value >= 1_000 -> "${value / 1_000}K"
    else -> value.toString()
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


@Composable
private fun FeedCommentIcon() {
    Canvas(Modifier.size(width = 35.dp, height = 34.dp)) {
        val bubble = Path().apply {
            moveTo(size.width * 0.08f, size.height * 0.08f)
            quadraticTo(size.width * 0.08f, 0f, size.width * 0.24f, 0f)
            lineTo(size.width * 0.84f, 0f)
            quadraticTo(size.width, 0f, size.width, size.height * 0.18f)
            lineTo(size.width, size.height * 0.68f)
            quadraticTo(size.width, size.height * 0.84f, size.width * 0.82f, size.height * 0.84f)
            lineTo(size.width * 0.34f, size.height * 0.84f)
            lineTo(size.width * 0.08f, size.height)
            lineTo(size.width * 0.12f, size.height * 0.78f)
            quadraticTo(0f, size.height * 0.72f, 0f, size.height * 0.58f)
            lineTo(0f, size.height * 0.18f)
            quadraticTo(0f, size.height * 0.08f, size.width * 0.08f, size.height * 0.08f)
            close()
        }
        drawPath(bubble, SephLoopColors.SephWhite)
        val dotY = size.height * 0.42f
        listOf(0.34f, 0.52f, 0.70f).forEach { x ->
            drawCircle(SephLoopColors.SephDark, radius = size.minDimension * 0.055f, center = androidx.compose.ui.geometry.Offset(size.width * x, dotY))
        }
    }
}

@Composable
private fun FeedShareIcon() {
    Canvas(Modifier.size(width = 35.dp, height = 35.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.82f)
            cubicTo(size.width * 0.12f, size.height * 0.35f, size.width * 0.42f, size.height * 0.18f, size.width * 0.76f, size.height * 0.25f)
        }
        drawPath(path, SephLoopColors.SephWhite, style = androidx.compose.ui.graphics.drawscope.Stroke(width = size.minDimension * 0.16f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val head = Path().apply {
            moveTo(size.width * 0.58f, size.height * 0.04f)
            lineTo(size.width * 0.94f, size.height * 0.26f)
            lineTo(size.width * 0.61f, size.height * 0.48f)
            close()
        }
        drawPath(head, SephLoopColors.SephWhite)
    }
}
