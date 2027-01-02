package com.sephloop.app.upload

import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import io.github.jan.supabase.auth.auth
import com.sephloop.app.data.HashtagRepository
import com.sephloop.app.data.Hashtag
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.ui.SephLoopColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CreatePostEntryScreen(
    onBack: () -> Unit,
    onRecordVideo: () -> Unit,
    onMediaSelected: (SelectedPostMedia) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var inspecting by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                inspecting = true
                error = null
                try {
                    val media = withContext(Dispatchers.IO) { inspectPostMedia(context, uri) }
                    onMediaSelected(media)
                } catch (exception: Exception) {
                    error = exception.message ?: "Unable to open this file."
                } finally {
                    inspecting = false
                }
            }
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.Black)
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onBack) {
                Icon(Icons.Outlined.ArrowBack, contentDescription = null)
                Text("Back")
            }
        }
        Spacer(Modifier.height(28.dp))
        Text("Create a post", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Share one original video or one photo. Your file will be uploaded as it is, without editing or a watermark.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
            enabled = !inspecting,
            modifier = Modifier.fillMaxWidth().height(58.dp)
        ) {
            if (inspecting) CircularProgressIndicator(Modifier.size(20.dp), color = SephLoopColors.SephWhite)
            else Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
            Text("  Upload photo or video")
        }
        OutlinedButton(onClick = onRecordVideo, modifier = Modifier.fillMaxWidth().height(54.dp)) {
            Icon(Icons.Outlined.CameraAlt, contentDescription = null)
            Text("  Record a video")
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            "One file per post · JPG, PNG, WebP, MP4, MOV or WebM",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
fun PostMediaReviewScreen(
    media: SelectedPostMedia,
    caption: String,
    visibility: String,
    onCaptionChange: (String) -> Unit,
    onVisibilityChange: (String) -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onPublished: () -> Unit
) {
    val context = LocalContext.current
    var uploading by remember(media.uri) { mutableStateOf(false) }
    var error by remember(media.uri) { mutableStateOf<String?>(null) }
    var hashtagSuggestions by remember { mutableStateOf<List<Hashtag>>(emptyList()) }
    LaunchedEffect(caption) {
        val match = Regex("(?:^|\\\\s)#([A-Za-z0-9_]{0,30})$").find(caption)
        val term = match?.groupValues?.getOrNull(1)
        if (term != null) {
            kotlinx.coroutines.delay(180)
            hashtagSuggestions = runCatching { withContext(Dispatchers.IO) { HashtagRepository().search(term, 8) } }.getOrDefault(emptyList())
        } else hashtagSuggestions = emptyList()
    }
    val player = remember(media.uri, media.mediaType) {
        if (media.mediaType != "video") null else ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(media.uri))
            playWhenReady = false
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player?.release() } }


    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.Black)
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("NEW POST", color = SephLoopColors.Primary, style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold)
        Text("Review your post", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (media.mediaType == "image") {
            AsyncImage(
                model = media.uri, contentDescription = "Selected photo",
                modifier = Modifier.fillMaxWidth().height(300.dp), contentScale = ContentScale.Fit
            )
        } else if (player != null) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(300.dp),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = true
                        this.player = player
                    }
                },
                update = { it.player = player }
            )
        }
        Text(
            media.displayName ?: if (media.mediaType == "image") "Selected photo" else "Selected video",
            fontWeight = FontWeight.SemiBold
        )
        Text(
            "${media.mimeType} · ${media.sizeBytes / (1024 * 1024)} MB" +
                if (media.mediaType == "video") " · ${media.durationMs / 1000}s" else "",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = caption, onValueChange = onCaptionChange, modifier = Modifier.fillMaxWidth(),
            label = { Text("Caption (optional)") }, minLines = 3, enabled = !uploading
        )
        if (hashtagSuggestions.isNotEmpty()) {
            Text("HASHTAG SUGGESTIONS", color = SephLoopColors.SephPurple,
                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                hashtagSuggestions.take(4).forEach { hashtag ->
                    AssistChip(
                        onClick = {
                            val prefix = caption.substringBeforeLast("#")
                            onCaptionChange(prefix + "#" + hashtag.tag + " ")
                            hashtagSuggestions = emptyList()
                        },
                        label = { Text("#${hashtag.tag}") }
                    )
                }
            }
        }
        Text("Who can view this post?", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("public", "followers", "private").forEach { option ->
                FilterChip(
                    selected = visibility == option, onClick = { onVisibilityChange(option) },
                    enabled = !uploading, label = { Text(option.replaceFirstChar { it.uppercase() }) }
                )
            }
        }
        Text(
            "SephLoop stores and publishes your original file. It does not trim, resize, re-encode or add a watermark.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !uploading,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                uploading = true
                error = null
                try {
                    PostUploadWorker.enqueue(context, media, caption, visibility)
                    uploading = false
                    onPublished()
                } catch (exception: Exception) {
                    uploading = false
                    error = "The post could not be added to the upload queue. Please try again."
                }
            }
        ) { Text("Publish post") }
        OutlinedButton(onClick = onBack, enabled = !uploading, modifier = Modifier.fillMaxWidth()) {
            Text("Back")
        }
        OutlinedButton(onClick = onCancel, enabled = !uploading, modifier = Modifier.fillMaxWidth()) {
            Text("Cancel post")
        }
    }
}
