package com.sephloop.app.upload

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import java.io.IOException

data class SelectedVideo(
    val uri: Uri,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val displayName: String?
)

@Composable
fun VideoSelectionScreen(
    onBack: () -> Unit,
    onContinue: (SelectedVideo, String) -> Unit
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf<SelectedVideo?>(null) }
    var caption by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                selected = inspectVideo(context, uri)
                error = null
            } catch (exception: Exception) {
                selected = null
                error = exception.message ?: "Unable to read this video."
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Create a video", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Choose a video from your device. SephLoop supports MP4, MOV and WebM up to 10 minutes.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (selected == null) "Choose video" else "Choose another") }

        selected?.let { video ->
            Text(video.displayName ?: "Selected video")
            Text("Format: ${video.mimeType}")
            Text("Size: ${video.sizeBytes / (1024 * 1024)} MB")
            Text("Duration: ${video.durationMs / 1000} seconds")
        }
        OutlinedTextField(
            value = caption,
            onValueChange = { caption = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Write a caption") },
            minLines = 3
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = { selected?.let { onContinue(it, caption.trim()) } },
            enabled = selected != null && error == null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Continue") }
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
    }
}

private fun inspectVideo(context: Context, uri: Uri): SelectedVideo {
    val resolver = context.contentResolver
    val mime = resolver.getType(uri)?.lowercase()
        ?: throw IOException("This file does not have a recognised video type.")
    if (mime !in setOf("video/mp4", "video/quicktime", "video/webm")) {
        throw IOException("Choose an MP4, MOV or WebM video.")
    }

    val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        ?: throw IOException("Unable to determine the video file size.")
    if (size !in 1..(500L * 1024 * 1024)) {
        throw IOException("Videos must be smaller than 500 MB.")
    }

    val retriever = MediaMetadataRetriever()
    val duration = try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?: throw IOException("Unable to read the video duration.")
    } finally {
        retriever.release()
    }
    if (duration <= 0 || duration > 600_000) {
        throw IOException("Videos must be 10 minutes or shorter.")
    }

    val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    return SelectedVideo(uri, mime, size, duration, name)
}
