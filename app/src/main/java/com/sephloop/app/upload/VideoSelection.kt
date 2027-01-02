package com.sephloop.app.upload

import com.sephloop.app.ui.SephLoopColors
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import java.io.IOException

data class SelectedVideo(
    val uri: Uri,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val displayName: String?,
    val coverUri: Uri? = null
)

@Composable
fun VideoSelectionScreen(
    onBack: () -> Unit,
    initialVideo: SelectedVideo? = null,
    onContinue: (SelectedVideo, String) -> Unit,
    selectedSoundTitle: String? = null,
    onBrowseSounds: () -> Unit = {}
) {
    val context = LocalContext.current
    var selected by remember(initialVideo) { mutableStateOf<SelectedVideo?>(initialVideo) }
    var caption by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                selected = inspectVideo(context, uri)
                error = null
            } catch (exception: Exception) {
                selected = null
                error = exception.message ?: "Unable to read this video."
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.SephDark)
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("CREATE", color = SephLoopColors.SephPurple,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text("Make something worth sharing", style = MaterialTheme.typography.headlineMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text(
            "Choose a video from your device. SephLoop supports MP4, MOV and WebM up to 10 minutes.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
            color = SephLoopColors.SephDarkSoft
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your video", style = MaterialTheme.typography.titleMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text("Your original video will be uploaded unchanged.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(),
            color = SephLoopColors.SephDarkSoft,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sound", style = MaterialTheme.typography.titleMedium)
                Text("The original audio will be kept unchanged.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Button(
            onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (selected == null) "Choose video" else "Choose another") }

        selected?.let { video ->
            androidx.compose.material3.Surface(
                modifier = Modifier.fillMaxWidth(),
                color = SephLoopColors.SephDarkSoft,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(video.displayName ?: "Selected video",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Text("${video.mimeType} · ${video.sizeBytes / (1024 * 1024)} MB · ${video.durationMs / 1000}s",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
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
        ) { Text("Review post") }
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
    }
}

internal fun inspectVideo(context: Context, uri: Uri): SelectedVideo {
    val resolver = context.contentResolver
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()
    val mimeFromExtension = when (extension) {
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        else -> null
    }
    val supportedMimes = setOf("video/mp4", "video/quicktime", "video/webm")
    val mime = resolver.getType(uri)?.lowercase()
        ?.takeIf { it in supportedMimes }
        ?: mimeFromExtension
        ?: throw IOException("This file does not have a recognised video type.")
    if (mime !in setOf("video/mp4", "video/quicktime", "video/webm")) {
        throw IOException("Choose an MP4, MOV or WebM video.")
    }

    val descriptorSize = runCatching {
        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }.getOrDefault(-1L)
    val queriedSize = resolver.query(
        uri,
        arrayOf(android.provider.OpenableColumns.SIZE),
        null,
        null,
        null
    )?.use { cursor ->
        val sizeColumn = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
        if (cursor.moveToFirst() && sizeColumn >= 0 && !cursor.isNull(sizeColumn)) {
            cursor.getLong(sizeColumn)
        } else {
            -1L
        }
    } ?: -1L
    val fileSize = if (uri.scheme == "file") {
        uri.path?.let { path -> java.io.File(path).takeIf { it.isFile }?.length() } ?: -1L
    } else {
        -1L
    }
    val size = descriptorSize.takeIf { it > 0L }
        ?: queriedSize.takeIf { it > 0L }
        ?: fileSize
    if (size <= 0L) throw IOException("Unable to determine the video file size.")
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
        } ?: uri.lastPathSegment

    return SelectedVideo(uri, mime, size, duration, name)
}
