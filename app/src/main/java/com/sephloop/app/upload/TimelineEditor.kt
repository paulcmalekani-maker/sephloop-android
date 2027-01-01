@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sephloop.app.upload

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.times
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private data class TimelineClip(
    val video: SelectedVideo,
    val start: Float = 0f,
    val end: Float = video.durationMs / 1000f,
    val speed: Float = 1f,
    val muted: Boolean = false
)

private data class DrawStroke(val points: List<Pair<Float, Float>>, val color: Color, val width: Float, val start: Float, val end: Float)
private data class TextOverlay(val id: Int, val text: String, val font: Int = 0, val size: Float = 42f, val x: Float = 0f, val y: Float = 0f, val scale: Float = 1f, val rotation: Float = 0f, val start: Float, val end: Float)
private data class StickerOverlay(val id: Int, val sticker: String, val motion: Int = 0, val x: Float = 0f, val y: Float = 0f, val scale: Float = 1f, val rotation: Float = 0f, val start: Float, val end: Float)

/** TikTok-inspired multi-track editor. All timeline edits are exported into the final MP4. */
@Composable
fun TimelineEditorScreen(
    initialVideos: List<SelectedVideo>,
    onBack: () -> Unit,
    onContinue: (SelectedVideo, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clips by remember(initialVideos.map { it.uri }) { mutableStateOf(initialVideos.map { TimelineClip(it) }) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var caption by remember { mutableStateOf("") }
    var textOverlays by remember { mutableStateOf(listOf<TextOverlay>()) }
    var selectedTextId by remember { mutableStateOf<Int?>(null) }
    var stickerOverlays by remember { mutableStateOf(listOf<StickerOverlay>()) }
    var selectedStickerId by remember { mutableStateOf<Int?>(null) }
    var nextOverlayId by remember { mutableIntStateOf(1) }
    var drawStart by remember { mutableFloatStateOf(0f) }
    var drawEnd by remember { mutableFloatStateOf(600f) }
    var previewSecond by remember { mutableFloatStateOf(0f) }
    var drawingEnabled by remember { mutableStateOf(false) }
    var eraseMode by remember { mutableStateOf(false) }
    var strokes by remember { mutableStateOf(listOf<DrawStroke>()) }
    var currentPoints by remember { mutableStateOf(listOf<Pair<Float, Float>>()) }
    var coverSecond by remember { mutableFloatStateOf(0f) }
    var exporting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var toolTab by remember { mutableStateOf("Clips") }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        scope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri -> runCatching { inspectTimelineVideo(context, uri) }.getOrNull() }
            }
            if (added.isNotEmpty()) {
                clips = clips + added.map { TimelineClip(it) }
                selectedIndex = clips.size - added.size
            }
        }
    }
    if (clips.isEmpty()) return
    val active = clips.getOrNull(selectedIndex.coerceIn(0, clips.lastIndex)) ?: clips.first()
    val selectedText = textOverlays.firstOrNull { it.id == selectedTextId }
    val selectedSticker = stickerOverlays.firstOrNull { it.id == selectedStickerId }
    val timelineDurationSeconds = clips.sumOf { ((it.end - it.start).coerceAtLeast(0f) / it.speed).toDouble() }.toFloat().coerceAtLeast(0.1f)
    val activeTimelineStartSeconds = timelineClipStartSeconds(clips, selectedIndex)
    val player = remember(active.video.uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(active.video.uri))
            repeatMode = ExoPlayer.REPEAT_MODE_ONE
            prepare()
            playWhenReady = false
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, active.speed, active.start, active.end, activeTimelineStartSeconds, previewSecond) {
        player.playbackParameters = PlaybackParameters(active.speed)
        val clipDurationOnTimeline = ((active.end - active.start).coerceAtLeast(0f) / active.speed)
        val localTimelinePosition = (previewSecond - activeTimelineStartSeconds).coerceIn(0f, clipDurationOnTimeline)
        val sourcePositionMs = ((active.start + localTimelinePosition * active.speed) * 1000f).toLong()
        player.seekTo(sourcePositionMs.coerceAtLeast(0L))
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF08090B)).padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Cancel", color = Color.White) }
            Spacer(Modifier.weight(1f))
            Text("Edit video", color = Color.White, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !exporting, onClick = {
                exporting = true
                error = null
                scope.launch {
                    try {
                        require(timelineDurationSeconds <= 600f) { "Combined video must be 10 minutes or shorter." }
                        val overlay = withContext(Dispatchers.IO) {
                            createTimelineOverlay(textOverlays, stickerOverlays, strokes)
                        }
                        val edits = clips.map { c ->
                            ClipEdit(c.video.uri, (c.start * 1000).toLong(), (c.end * 1000).toLong(), c.speed, c.muted)
                        }
                        val result = VideoEditor(context).exportSequence(edits, overlay)
                        val cover = withContext(Dispatchers.IO) { saveCoverFrame(context, result.uri, coverSecond) }
                        onContinue(result.copy(coverUri = cover), caption)
                    } catch (e: Exception) {
                        error = e.message ?: "Unable to export this edit."
                    } finally { exporting = false }
                }
            }) { Text(if (exporting) "Exporting…" else "Next", color = Color(0xFFFF3158)) }
        }

        Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> PlayerView(ctx).apply { useController = true; this.player = player } },
                update = { it.player = player }
            )
            BoxWithConstraints(Modifier.fillMaxSize()) {
                stickerOverlays.filter { previewSecond in it.start..it.end }.forEach { item ->
                    Text(item.sticker, modifier = Modifier.align(Alignment.Center)
                        .offset(x = maxWidth * item.x, y = maxHeight * item.y)
                        .graphicsLayer(scaleX = item.scale, scaleY = item.scale, rotationZ = item.rotation),
                        style = MaterialTheme.typography.displayMedium)
                }
                textOverlays.filter { it.text.isNotBlank() && previewSecond in it.start..it.end }.forEach { item ->
                    Text(item.text, modifier = Modifier.align(Alignment.Center)
                        .offset(x = maxWidth * item.x, y = maxHeight * item.y)
                        .graphicsLayer(scaleX = item.scale, scaleY = item.scale, rotationZ = item.rotation),
                        color = Color.White,
                        style = MaterialTheme.typography.headlineMedium.copy(fontSize = item.size.sp),
                        fontFamily = when(item.font) { 1 -> FontFamily.Serif; 2 -> FontFamily.Monospace; else -> FontFamily.SansSerif })
                }
            }
            Canvas(Modifier.fillMaxSize().pointerInput(drawingEnabled, eraseMode) {
                if (drawingEnabled) detectDragGestures(
                    onDragStart = { currentPoints = listOf(it.x / size.width to it.y / size.height) },
                    onDrag = { change, _ ->
                        val point = change.position.x / size.width to change.position.y / size.height
                        if (eraseMode) strokes = strokes.filterNot { stroke -> stroke.points.any { p -> val dx = p.first - point.first; val dy = p.second - point.second; dx * dx + dy * dy < 0.0064f } }
                        else currentPoints = currentPoints + point
                    },
                    onDragEnd = {
                        if (!eraseMode && currentPoints.size > 1) {
                            strokes = strokes + DrawStroke(currentPoints, Color(0xFFFF3158), 7f, drawStart, drawEnd)
                        }
                        currentPoints = emptyList()
                    },
                    onDragCancel = { currentPoints = emptyList() }
                )
            }) {
                (strokes.filter { previewSecond in it.start..it.end } + listOfNotNull(if (currentPoints.size > 1 && !eraseMode) DrawStroke(currentPoints, Color(0xFFFF3158), 7f, drawStart, drawEnd) else null)).forEach { stroke ->
                    val p = Path()
                    stroke.points.forEachIndexed { i, point ->
                        val x = point.first * size.width
                        val y = point.second * size.height
                        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                    }
                    drawPath(p, stroke.color, style = Stroke(stroke.width, cap = StrokeCap.Round))
                }
            }
        }

        Text("Preview position · ${previewSecond.toInt()}s", color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
        Slider(
            value = previewSecond.coerceIn(0f, timelineDurationSeconds),
            onValueChange = { position ->
                previewSecond = position
                selectedIndex = timelineClipIndexAtPosition(clips, position)
            },
            valueRange = 0f..timelineDurationSeconds
        )
        Text("TIMELINE · ${clips.size} clips", color = Color.White, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            itemsIndexed(clips) { index, clip ->
                Surface(
                    color = if (selectedIndex == index) Color(0xFF46202B) else Color(0xFF1B1D22),
                    shape = RoundedCornerShape(10.dp),
                    onClick = {
                        selectedIndex = index
                        previewSecond = timelineClipStartSeconds(clips, index)
                    }
                ) {
                    Column(Modifier.width(104.dp).padding(9.dp)) {
                        Text("Clip ${index + 1}", color = Color.White)
                        Text("${clip.start.toInt()}–${clip.end.toInt()}s · ${clip.speed}x",
                            color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            item {
                OutlinedButton(onClick = { gallery.launch("video/*") }) { Text("+ Add clips") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            listOf("Clips", "Text", "Stickers", "Draw", "Cover").forEach { tab ->
                FilterChip(selected = toolTab == tab, onClick = { toolTab = tab }, label = { Text(tab) })
            }
        }
        when (toolTab) {
            "Clips" -> Column(Modifier.fillMaxWidth().heightIn(max = 190.dp).verticalScroll(rememberScrollState())) {
                Text("Trim start · ${active.start.toInt()}s", color = Color.White)
                Slider(value = active.start.coerceIn(0f, (active.end - 0.2f).coerceAtLeast(0f)),
                    onValueChange = { v -> clips = clips.toMutableList().also { it[selectedIndex] = active.copy(start = v) } },
                    valueRange = 0f..(active.video.durationMs / 1000f).coerceAtLeast(0.2f))
                Text("Trim end · ${active.end.toInt()}s", color = Color.White)
                Slider(value = active.end.coerceIn((active.start + 0.2f), active.video.durationMs / 1000f),
                    onValueChange = { v -> clips = clips.toMutableList().also { it[selectedIndex] = active.copy(end = v) } },
                    valueRange = 0f..(active.video.durationMs / 1000f).coerceAtLeast(0.2f))
                Text("Playback speed · ${active.speed}x", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.5f, 0.75f, 1f, 1.5f, 2f, 3f).forEach { speed ->
                        FilterChip(selected = active.speed == speed, onClick = {
                            clips = clips.toMutableList().also { it[selectedIndex] = active.copy(speed = speed) }
                        }, label = { Text("${speed}x") })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mute clip audio", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(active.muted, onCheckedChange = { v ->
                        clips = clips.toMutableList().also { it[selectedIndex] = active.copy(muted = v) }
                    })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { if (clips.size > 1) { clips = clips.filterIndexed { i, _ -> i != selectedIndex }; selectedIndex = (selectedIndex - 1).coerceAtLeast(0) } }) { Text("Remove clip") }
                    OutlinedButton(onClick = { if (selectedIndex > 0) { val list = clips.toMutableList(); val a = list[selectedIndex - 1]; list[selectedIndex - 1] = list[selectedIndex]; list[selectedIndex] = a; clips = list; selectedIndex-- } }) { Text("Move left") }
                    OutlinedButton(onClick = { if (selectedIndex < clips.lastIndex) { val list = clips.toMutableList(); val a = list[selectedIndex + 1]; list[selectedIndex + 1] = list[selectedIndex]; list[selectedIndex] = a; clips = list; selectedIndex++ } }) { Text("Move right") }
                }
            }
            "Text" -> Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Text layers · ${textOverlays.size}", color = Color.White, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        val id = nextOverlayId++
                        textOverlays = textOverlays + TextOverlay(id, "Your text", start = 0f, end = timelineDurationSeconds)
                        selectedTextId = id
                    }) { Text("+ Add text") }
                }
                if (textOverlays.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(textOverlays, key = { _, item -> item.id }) { _, item ->
                        FilterChip(selected = selectedTextId == item.id, onClick = { selectedTextId = item.id }, label = { Text(item.text.take(12).ifBlank { "Text layer" }) })
                    }
                }
                if (selectedText != null) {
                    OutlinedTextField(selectedText.text, { value -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(text = value) else it } }, label = { Text("Selected text") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Sans", "Serif", "Mono").forEachIndexed { i, name ->
                            FilterChip(selectedText.font == i, { textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(font = i) else it } }, { Text(name) })
                        }
                    }
                    Text("Text size · ${selectedText.size.toInt()}", color = Color.White)
                    Slider(selectedText.size, { v -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(size = v) else it } }, valueRange = 22f..76f)
                    Text("Timing · ${selectedText.start.toInt()}s – ${selectedText.end.toInt()}s", color = Color.LightGray)
                    Slider(selectedText.start.coerceIn(0f, timelineDurationSeconds), { v -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(start = v.coerceAtMost(it.end)) else it } }, valueRange = 0f..timelineDurationSeconds)
                    Slider(selectedText.end.coerceIn(selectedText.start, timelineDurationSeconds), { v -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(end = v.coerceAtLeast(it.start)) else it } }, valueRange = 0f..timelineDurationSeconds)
                    Text("Position X · ${selectedText.x}", color = Color.LightGray)
                    Slider(selectedText.x, { v -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(x = v) else it } }, valueRange = -0.4f..0.4f)
                    Text("Position Y · ${selectedText.y}", color = Color.LightGray)
                    Slider(selectedText.y, { v -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(y = v) else it } }, valueRange = -0.4f..0.4f)
                    Text("Scale · ${selectedText.scale}", color = Color.LightGray)
                    Slider(selectedText.scale, { v -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(scale = v) else it } }, valueRange = 0.5f..2.5f)
                    Text("Rotation · ${selectedText.rotation.toInt()}°", color = Color.LightGray)
                    Slider(selectedText.rotation, { v -> textOverlays = textOverlays.map { if (it.id == selectedText.id) it.copy(rotation = v) else it } }, valueRange = -180f..180f)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { val id = nextOverlayId++; textOverlays = textOverlays + selectedText.copy(id = id); selectedTextId = id }) { Text("Duplicate") }
                        TextButton(onClick = { textOverlays = textOverlays.filterNot { it.id == selectedText.id }; selectedTextId = textOverlays.lastOrNull()?.id }) { Text("Delete layer") }
                    }
                } else Text("Add a text layer to begin.", color = Color.LightGray)
                OutlinedTextField(caption, { caption = it }, label = { Text("Post caption") }, modifier = Modifier.fillMaxWidth())
            }
            "Stickers" -> Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sticker layers · ${stickerOverlays.size}", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("❤️", "😂", "🔥", "✨", "🌍", "🇿🇲", "💯", "🎉", "👑", "🙌").forEach { item ->
                        Surface(onClick = {
                            val id = nextOverlayId++
                            stickerOverlays = stickerOverlays + StickerOverlay(id, item, start = 0f, end = timelineDurationSeconds)
                            selectedStickerId = id
                        }, color = Color(0xFF24262B), shape = RoundedCornerShape(12.dp)) {
                            Text(item, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
                if (stickerOverlays.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(stickerOverlays, key = { _, item -> item.id }) { _, item ->
                        FilterChip(selected = selectedStickerId == item.id, onClick = { selectedStickerId = item.id }, label = { Text(item.sticker) })
                    }
                }
                if (selectedSticker != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Pulse", "Bounce", "Spin").forEachIndexed { i, name ->
                            FilterChip(selectedSticker.motion == i, { stickerOverlays = stickerOverlays.map { if (it.id == selectedSticker.id) it.copy(motion = i) else it } }, { Text(name) })
                        }
                    }
                    Text("Timing · ${selectedSticker.start.toInt()}s – ${selectedSticker.end.toInt()}s", color = Color.LightGray)
                    Slider(selectedSticker.start.coerceIn(0f, timelineDurationSeconds), { v -> stickerOverlays = stickerOverlays.map { if (it.id == selectedSticker.id) it.copy(start = v.coerceAtMost(it.end)) else it } }, valueRange = 0f..timelineDurationSeconds)
                    Slider(selectedSticker.end.coerceIn(selectedSticker.start, timelineDurationSeconds), { v -> stickerOverlays = stickerOverlays.map { if (it.id == selectedSticker.id) it.copy(end = v.coerceAtLeast(it.start)) else it } }, valueRange = 0f..timelineDurationSeconds)
                    Text("Position X · ${selectedSticker.x}", color = Color.LightGray)
                    Slider(selectedSticker.x, { v -> stickerOverlays = stickerOverlays.map { if (it.id == selectedSticker.id) it.copy(x = v) else it } }, valueRange = -0.4f..0.4f)
                    Text("Position Y · ${selectedSticker.y}", color = Color.LightGray)
                    Slider(selectedSticker.y, { v -> stickerOverlays = stickerOverlays.map { if (it.id == selectedSticker.id) it.copy(y = v) else it } }, valueRange = -0.4f..0.4f)
                    Text("Scale · ${selectedSticker.scale}", color = Color.LightGray)
                    Slider(selectedSticker.scale, { v -> stickerOverlays = stickerOverlays.map { if (it.id == selectedSticker.id) it.copy(scale = v) else it } }, valueRange = 0.5f..3f)
                    Text("Rotation · ${selectedSticker.rotation.toInt()}°", color = Color.LightGray)
                    Slider(selectedSticker.rotation, { v -> stickerOverlays = stickerOverlays.map { if (it.id == selectedSticker.id) it.copy(rotation = v) else it } }, valueRange = -180f..180f)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { val id = nextOverlayId++; stickerOverlays = stickerOverlays + selectedSticker.copy(id = id); selectedStickerId = id }) { Text("Duplicate") }
                        TextButton(onClick = { stickerOverlays = stickerOverlays.filterNot { it.id == selectedSticker.id }; selectedStickerId = stickerOverlays.lastOrNull()?.id }) { Text("Delete layer") }
                    }
                } else Text("Choose a sticker above to add a new independent layer.", color = Color.LightGray)
                Text("Each sticker has its own timeline and animation.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            }
            "Draw" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Draw on preview", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(drawingEnabled, { drawingEnabled = it })
                }
                Text("Drawing timing · ${drawStart.toInt()}s–${drawEnd.coerceAtMost(timelineDurationSeconds).toInt()}s", color = Color.LightGray)
                Slider(drawStart.coerceIn(0f, timelineDurationSeconds), { drawStart = it.coerceAtMost(drawEnd) }, valueRange = 0f..timelineDurationSeconds)
                Slider(drawEnd.coerceIn(drawStart, timelineDurationSeconds), { drawEnd = it.coerceAtLeast(drawStart) }, valueRange = 0f..timelineDurationSeconds)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!eraseMode, { eraseMode = false }, { Text("Pen") })
                    FilterChip(eraseMode, { eraseMode = true }, { Text("Eraser (drag over stroke)") })
                    TextButton(onClick = { strokes = emptyList() }) { Text("Clear all") }
                }
            }
            "Cover" -> Column {
                Text("Choose cover frame · ${coverSecond.toInt()}s", color = Color.White)
                Slider(coverSecond.coerceIn(0f, timelineDurationSeconds),
                    { coverSecond = it }, valueRange = 0f..timelineDurationSeconds)
                Text("The selected frame is saved as the video's cover image.", color = Color.LightGray)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (exporting) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFFFF3158))
        Spacer(Modifier.height(8.dp))
    }
}


private fun timelineClipStartSeconds(clips: List<TimelineClip>, index: Int): Float =
    clips.take(index.coerceAtLeast(0)).sumOf { clip ->
        ((clip.end - clip.start).coerceAtLeast(0f) / clip.speed).toDouble()
    }.toFloat()

private fun timelineClipIndexAtPosition(clips: List<TimelineClip>, position: Float): Int {
    var cursor = 0f
    clips.forEachIndexed { index, clip ->
        val duration = ((clip.end - clip.start).coerceAtLeast(0f) / clip.speed)
        if (position < cursor + duration || index == clips.lastIndex) return index
        cursor += duration
    }
    return 0
}

private fun inspectTimelineVideo(context: Context, uri: Uri): SelectedVideo? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
        val resolver = context.contentResolver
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
        val size = descriptorSize.takeIf { it > 0L } ?: queriedSize
        val mime = resolver.getType(uri)?.lowercase() ?: return null
        if (mime !in setOf("video/mp4", "video/quicktime", "video/webm") ||
            duration <= 0 || duration > 600_000 || size !in 1..(500L * 1024 * 1024)) return null
        SelectedVideo(uri, mime, size, duration,
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null })
    } finally { retriever.release() }
}

private fun createTimelineOverlay(
    textOverlays: List<TextOverlay>,
    stickerOverlays: List<StickerOverlay>,
    strokes: List<DrawStroke>
): androidx.media3.effect.CanvasOverlay? {
    if (textOverlays.none { it.text.isNotBlank() } && stickerOverlays.isEmpty() && strokes.isEmpty()) return null
    return object : androidx.media3.effect.CanvasOverlay(true) {
        override fun onDraw(canvas: android.graphics.Canvas, presentationTimeUs: Long) {
            val w = canvas.width.toFloat()
            val h = canvas.height.toFloat()
            val seconds = presentationTimeUs / 1_000_000f
            stickerOverlays.filter { seconds >= it.start && seconds <= it.end }.forEachIndexed { index, item ->
                val phase = seconds * 2.0 * Math.PI
                val scale = when (item.motion) {
                    1 -> (1.0 + 0.10 * kotlin.math.abs(kotlin.math.sin(phase))).toFloat()
                    2 -> 1f
                    else -> (1.0 + 0.14 * kotlin.math.sin(phase)).toFloat()
                }
                val centerX = w * (0.5f + item.x)
                val centerY = h * (0.5f + item.y)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE; textSize = 150f * (w / 1080f)
                    textAlign = android.graphics.Paint.Align.CENTER
                    setShadowLayer(5f, 2f, 2f, android.graphics.Color.BLACK)
                }
                canvas.save()
                canvas.scale(scale * item.scale, scale * item.scale, centerX, centerY)
                canvas.rotate(item.rotation, centerX, centerY)
                if (item.motion == 1) canvas.translate(0f, (-kotlin.math.abs(kotlin.math.sin(phase)) * h * 0.025f).toFloat())
                if (item.motion == 2) canvas.rotate((seconds * 45f) % 360f, centerX, centerY)
                canvas.drawText(item.sticker, centerX, centerY, paint)
                canvas.restore()
            }
            textOverlays.filter { it.text.isNotBlank() && seconds >= it.start && seconds <= it.end }.forEachIndexed { index, item ->
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE; textSize = item.size * (w / 1080f) * 1.7f
                    typeface = when (item.font) { 1 -> android.graphics.Typeface.SERIF; 2 -> android.graphics.Typeface.MONOSPACE; else -> android.graphics.Typeface.DEFAULT_BOLD }
                    textAlign = android.graphics.Paint.Align.CENTER
                    setShadowLayer(5f, 2f, 2f, android.graphics.Color.BLACK)
                }
                item.text.chunked(24).forEachIndexed { lineIndex, line ->
                    canvas.save()
                    val centerX = w * (0.5f + item.x)
                    val centerY = h * (0.52f + item.y + index * 0.10f)
                    canvas.rotate(item.rotation, centerX, centerY)
                    canvas.scale(item.scale, item.scale, centerX, centerY)
                    canvas.drawText(line, centerX, centerY + lineIndex * (item.size * 2f * w / 1080f), paint)
                    canvas.restore()
                }
            }
            strokes.filter { seconds >= it.start && seconds <= it.end }.forEach { stroke ->
                val path = android.graphics.Path()
                stroke.points.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.first * w, pt.second * h) else path.lineTo(pt.first * w, pt.second * h) }
                val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.rgb(255,49,88); style = android.graphics.Paint.Style.STROKE
                    strokeWidth = stroke.width * w / 540f; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
                }
                canvas.drawPath(path, pen)
            }
        }
    }
}
private fun saveCoverFrame(context: Context, uri: Uri, second: Float): Uri {
    val retriever = MediaMetadataRetriever()
    val bitmap = try {
        retriever.setDataSource(context, uri)
        retriever.getFrameAtTime((second * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: throw IllegalStateException("Could not capture the selected cover frame.")
    } finally { retriever.release() }
    val scaled = if (bitmap.width > 720) {
        val targetHeight = (bitmap.height * (720f / bitmap.width)).toInt().coerceAtLeast(1)
        android.graphics.Bitmap.createScaledBitmap(bitmap, 720, targetHeight, true)
    } else bitmap
    val file = File(context.cacheDir, "sephloop-cover-${System.currentTimeMillis()}.jpg")
    FileOutputStream(file).use { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
    if (scaled !== bitmap) scaled.recycle()
    bitmap.recycle()
    return Uri.fromFile(file)
}
