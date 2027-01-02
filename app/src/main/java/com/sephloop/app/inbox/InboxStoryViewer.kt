package com.sephloop.app.inbox

import android.view.ViewGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import com.sephloop.app.data.InboxStory

@Composable
fun InboxStoryViewer(story: InboxStory, onDismiss: () -> Unit, onCreatorSelected: () -> Unit, onViewed: (String) -> Unit = {}) {
    val context = LocalContext.current
    val isVideo = story.mediaType.startsWith("video")
    LaunchedEffect(story.id) { if (!story.isSeen) onViewed(story.id) }
    val player = remember(story.id) {
        if (isVideo) ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(story.mediaUrl))
            playWhenReady = true
            prepare()
        } else null
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    Dialog(onDismissRequest = onDismiss) {
        Surface(modifier = Modifier.fillMaxWidth().heightIn(max = 680.dp),
            shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("@${story.creator.username}", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                if (isVideo && player != null) {
                    AndroidView(modifier = Modifier.fillMaxWidth().height(500.dp),
                        factory = { viewContext -> PlayerView(viewContext).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            useController = true
                            this.player = player
                        } }, update = { it.player = player })
                } else {
                    AsyncImage(model = story.mediaUrl, contentDescription = "Creator story",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).clip(RoundedCornerShape(14.dp)),
                        contentScale = ContentScale.Fit)
                }
                story.caption?.takeIf { it.isNotBlank() }?.let { Text(it) }
                TextButton(onClick = onCreatorSelected) { Text("View profile") }
            }
        }
    }
}
