package com.sephloop.app.upload

import com.sephloop.app.ui.SephLoopColors
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.sephloop.app.data.Sound
import com.sephloop.app.data.SoundRepository

@Composable
fun SoundLibraryScreen(
    onBack: () -> Unit,
    onSoundSelected: (Sound) -> Unit,
    initialSoundId: String? = null
) {
    val context = LocalContext.current
    var sounds by remember { mutableStateOf<List<Sound>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var playingSoundId by remember { mutableStateOf<String?>(null) }
    var selectedSoundId by remember(initialSoundId) { mutableStateOf(initialSoundId) }
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) { onDispose { player.release() } }

    LaunchedEffect(Unit) {
        try {
            val loaded = SoundRepository().list()
            sounds = if (initialSoundId.isNullOrBlank()) loaded else {
                loaded.sortedByDescending { it.id == initialSoundId }
            }
        }
        catch (exception: Exception) { error = exception.message ?: "Unable to load sounds." }
        finally { loading = false }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.Black)
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("SOUNDS", color = SephLoopColors.Primary, style = MaterialTheme.typography.labelMedium)
        Text("Choose a sound", style = MaterialTheme.typography.headlineMedium)
        Text("Preview a creator's original sound, then use it in your video.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (loading) CircularProgressIndicator()
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!loading && sounds.isEmpty() && error == null) {
            Text("No reusable sounds are available yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        sounds.forEach { sound ->
            androidx.compose.material3.Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (selectedSoundId == sound.id) SephLoopColors.ElevatedSurface else SephLoopColors.DarkSurface,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable { selectedSoundId = sound.id; onSoundSelected(sound) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(sound.title, style = MaterialTheme.typography.titleMedium)
                        Text(sound.durationSeconds.toInt().toString() + " sec · " + sound.useCount + " uses",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = {
                        if (playingSoundId == sound.id && player.isPlaying) {
                            player.pause()
                            playingSoundId = null
                        } else {
                            player.setMediaItem(MediaItem.fromUri(sound.audioUrl))
                            player.prepare()
                            player.play()
                            playingSoundId = sound.id
                        }
                    }) { Text(if (playingSoundId == sound.id && player.isPlaying) "Pause" else "Preview") }
                    Button(onClick = { selectedSoundId = sound.id; player.pause(); onSoundSelected(sound) }) { Text("Use") }
                }
            }
        }
        Spacer(Modifier.size(4.dp))
        TextButton(onClick = { player.pause(); onBack() }) { Text("Back") }
    }
}
