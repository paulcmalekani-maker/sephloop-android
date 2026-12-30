package com.sephloop.app.feed

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoFeedRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun VideoFeedScreen(onSignOut: () -> Unit) {
    var videos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableStateOf(0) }

    LaunchedEffect(refreshKey) {
        loading = true
        error = null
        try {
            val result = withContext(Dispatchers.IO) {
                val userId = SupabaseClientProvider.client.auth.currentSessionOrNull()
                    ?.user?.id
                val loadedProfile = userId?.let { ProfileRepository().getProfile(it) }
                val loadedVideos = VideoFeedRepository().getPublicFeed()
                loadedProfile to loadedVideos
            }
            profile = result.first
            videos = result.second
        } catch (exception: Exception) {
            error = exception.message?.takeIf { it.isNotBlank() }
                ?: "Unable to load the video feed."
        } finally {
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("SephLoop", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    profile?.displayName?.takeIf { it.isNotBlank() }?.let { "Hi, " + it }
                        ?: profile?.username?.let { "@" + it }
                        ?: "Your video community",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { refreshKey++ }) { Text("Refresh", color = Color.White) }
                TextButton(onClick = onSignOut) { Text("Sign out", color = Color.White) }
            }
        }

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
                Text("Your feed is getting ready", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text(
                    "New public videos will appear here as creators publish them.",
                    color = Color.LightGray
                )
                Button(onClick = { refreshKey++ }) { Text("Refresh feed") }
            }
            else -> {
                val pagerState = rememberPagerState(pageCount = { videos.size })
                VerticalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    key = { page -> videos[page].id }
                ) { page ->
                    VideoFeedItem(video = videos[page], active = pagerState.currentPage == page)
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

@Composable
private fun VideoFeedItem(video: Video, active: Boolean) {
    val context = LocalContext.current
    val playbackUrl = video.playbackUrl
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

    LaunchedEffect(active, player) {
        if (active) player?.play() else player?.pause()
    }
    DisposableEffect(player) {
        onDispose { player?.release() }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (player != null) {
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
        } else {
            Text(
                "Video preview will appear when the secure playback URL is available.",
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                color = Color.White
            )
        }

        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.35f)).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                video.caption?.takeIf { it.isNotBlank() } ?: "A new moment on SephLoop",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            Text(
                "Video • ${video.durationSeconds.toInt()} sec",
                style = MaterialTheme.typography.bodySmall,
                color = Color.LightGray
            )
            Text(
                "♥ ${video.likeCount}     Comments ${video.commentCount}     Views ${video.viewCount}",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White
            )
        }
    }
}
