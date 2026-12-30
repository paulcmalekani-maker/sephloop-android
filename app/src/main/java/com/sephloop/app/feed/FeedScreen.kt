package com.sephloop.app.feed

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

@Composable
fun FeedScreen(
    videos: List<FeedVideo>,
    selectedTab: FeedTab,
    onTabSelected: (FeedTab) -> Unit,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onLike: (FeedVideo) -> Unit = {},
    onComment: (FeedVideo) -> Unit = {},
    onCreator: (FeedVideo) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState(pageCount = { videos.size })
    LaunchedEffect(selectedTab) {
        // Reset to the first video whenever the feed category changes.
        if (pagerState.currentPage != 0) pagerState.scrollToPage(0)
    }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        if (videos.isNotEmpty()) {
            VerticalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { index -> videos[index].id }
            ) { page ->
                VideoPage(
                    video = videos[page],
                    active = pagerState.currentPage == page,
                    onLike = { onLike(videos[page]) },
                    onComment = { onComment(videos[page]) },
                    onCreator = { onCreator(videos[page]) }
                )
            }
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (loading) CircularProgressIndicator(color = Color.White)
                Text(
                    when {
                        loading -> "Loading videos…"
                        error != null -> "We couldn't load this feed."
                        else -> "Your feed is ready for its first videos."
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                if (error != null) {
                    Text(error, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onRefresh) { Text("Refresh", color = Color.White) }
            }
        }

        Row(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .padding(top = 12.dp, start = 12.dp, end = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FeedTab.entries.forEach { tab ->
                TextButton(onClick = { onTabSelected(tab) }) {
                    Text(
                        tab.label,
                        color = if (tab == selectedTab) Color.White else Color.LightGray,
                        fontWeight = if (tab == selectedTab) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoPage(
    video: FeedVideo,
    active: Boolean,
    onLike: () -> Unit,
    onComment: () -> Unit,
    onCreator: () -> Unit
) {
    val context = LocalContext.current
    val player = remember(video.id, video.playbackUrl) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(video.playbackUrl))
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = false
            prepare()
        }
    }

    LaunchedEffect(active) {
        if (active) player.play() else player.pause()
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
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

        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .padding(start = 16.dp, end = 88.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(onClick = onCreator) {
                Text(
                    video.creator?.let { it.displayName ?: it.username ?: it.id } ?: "Creator",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
            if (!video.caption.isNullOrBlank()) {
                Text(video.caption, color = Color.White, style = MaterialTheme.typography.bodyLarge)
            }
            Text("${video.viewCount} views", color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
        }

        Column(
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            TextButton(onClick = onLike) { Text("♥\n${video.likeCount}", color = Color.White) }
            TextButton(onClick = onComment) { Text("Comment", color = Color.White) }
        }
    }
}
