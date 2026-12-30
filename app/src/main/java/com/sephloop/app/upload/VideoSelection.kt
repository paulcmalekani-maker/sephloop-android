package com.sephloop.app.upload

import android.content.Context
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import kotlinx.coroutines.launch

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
    var trimStartSeconds by remember { mutableStateOf(0f) }
    var trimEndSeconds by remember { mutableStateOf(initialVideo?.durationMs?.div(1000f) ?: 0f) }
    var muteOriginalAudio by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                selected = inspectVideo(context, uri)
                trimStartSeconds = 0f
                trimEndSeconds = selected!!.durationMs / 1000f
                muteOriginalAudio = false
                error = null
            } catch (exception: Exception) {
                selected = null
                error = exception.message ?: "Unable to read this video."
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF080A09))
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("CREATE", color = Color(0xFFB65CFF),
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
            color = Color(0xFF171A18)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your video", style = MaterialTheme.typography.titleMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text("Select a clip to trim, adjust and publish.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Color(0xFF171A18),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sound", style = MaterialTheme.typography.titleMedium)
                Text(selectedSoundTitle ?: "Use the video's original audio or choose a creator sound.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onBrowseSounds, modifier = Modifier.fillMaxWidth()) {
                    Text(if (selectedSoundTitle == null) "Browse sounds" else "Change sound")
                }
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
                color = Color(0xFF21182A),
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
        selected?.let { video ->
            val durationSeconds = (video.durationMs / 1000f).coerceAtLeast(0.1f)
            Text("Edit your clip", style = MaterialTheme.typography.titleMedium)
            if (durationSeconds > 1f) {
                Text("Start · " + trimStartSeconds.toInt() + "s")
                Slider(
                    value = trimStartSeconds.coerceIn(0f, durationSeconds - 1f),
                    onValueChange = { trimStartSeconds = it.coerceAtMost(trimEndSeconds - 1f) },
                    valueRange = 0f..(durationSeconds - 1f),
                    enabled = !editing
                )
                Text("End · " + trimEndSeconds.toInt() + "s")
                Slider(
                    value = trimEndSeconds.coerceIn(trimStartSeconds + 1f, durationSeconds),
                    onValueChange = { trimEndSeconds = it.coerceAtLeast(trimStartSeconds + 1f) },
                    valueRange = 1f..durationSeconds,
                    enabled = !editing
                )
            } else {
                Text("This clip is too short to trim, but you can still mute its original audio.")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Mute original audio")
                Switch(checked = muteOriginalAudio, onCheckedChange = { muteOriginalAudio = it }, enabled = !editing)
            }
            Button(
                enabled = !editing && (
                    trimStartSeconds > 0f ||
                    trimEndSeconds < durationSeconds - 0.5f ||
                    muteOriginalAudio
                ),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    editing = true
                    error = null
                    scope.launch {
                        try {
                            val edited = VideoEditor(context).export(
                                source = video.uri,
                                startMs = (trimStartSeconds * 1000).toLong(),
                                endMs = (trimEndSeconds * 1000).toLong(),
                                removeAudio = muteOriginalAudio
                            )
                            selected = edited
                            trimStartSeconds = 0f
                            trimEndSeconds = edited.durationMs / 1000f
                            muteOriginalAudio = false
                        } catch (exception: Exception) {
                            error = exception.message ?: "Unable to export the edited video."
                        } finally {
                            editing = false
                        }
                    }
                }
            ) {
                Text(if (editing) "Exporting edit…" else "Apply trim / audio edit")
            }
            if (editing) androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
            enabled = selected != null && error == null && !editing,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Continue") }
        Button(onClick = onBack, enabled = !editing, modifier = Modifier.fillMaxWidth()) { Text("Back") }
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
