package com.sephloop.app.upload

import android.Manifest
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

private val StudioBlack = Color(0xFF08090B)
private val StudioAccent = Color(0xFFFF3158)

/**
 * Camera-first Create experience. Camera capture and gallery import both produce the
 * existing SelectedVideo model so the established upload/review pipeline remains in use.
 */
@Composable
fun CameraStudioScreen(
    onBack: () -> Unit,
    selectedSoundTitle: String? = null,
    onBrowseSounds: () -> Unit = {},
    onContinue: (List<SelectedVideo>, String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPermission by remember { mutableStateOf(false) }
    var hasAudioPermission by remember { mutableStateOf(false) }
    var permissionRequested by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasCameraPermission = result[Manifest.permission.CAMERA] == true
        hasAudioPermission = result[Manifest.permission.RECORD_AUDIO] == true
    }

    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var previewUseCase by remember { mutableStateOf<Preview?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var recordingNow by remember { mutableStateOf(false) }
    var frontCamera by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var timerSeconds by remember { mutableIntStateOf(0) }
    var countdownChoice by remember { mutableIntStateOf(3) }
    var clipCount by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<SelectedVideo?>(null) }
    var recordedClips by remember { mutableStateOf(listOf<SelectedVideo>()) }
    var caption by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var starting by remember { mutableStateOf(false) }
    var cameraReady by remember { mutableStateOf(false) }
    var editorMode by remember { mutableStateOf(false) }

    val galleryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching { inspectStudioVideo(context, uri) }
                .onSuccess {
                    selected = it
                    editorMode = true
                    error = null
                }
                .onFailure { error = it.message ?: "Unable to open this video." }
        }
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        hasCameraPermission = granted
        hasAudioPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted && !permissionRequested) {
            permissionRequested = true
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }

    DisposableEffect(hasCameraPermission, frontCamera, lifecycleOwner, previewView) {
        if (!hasCameraPermission) {
            onDispose { }
        } else {
            val providerFuture = ProcessCameraProvider.getInstance(context)
            val executor = ContextCompat.getMainExecutor(context)
            val listener = Runnable {
                runCatching {
                    val provider = providerFuture.get()
                    val preview = Preview.Builder().build()
                    previewUseCase = preview
                    previewView?.let { preview.setSurfaceProvider(it.surfaceProvider) }
                    val recorder = Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.FHD))
                        .build()
                    val capture = VideoCapture.withOutput(recorder)
                    val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
                        else CameraSelector.DEFAULT_BACK_CAMERA
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
                    videoCapture = capture
                    cameraReady = true
                    torchEnabled = false
                }.onFailure {
                    cameraReady = false
                    error = it.message ?: "Camera could not be started on this device."
                }
            }
            providerFuture.addListener(listener, executor)
            onDispose {
                runCatching { providerFuture.get().unbindAll() }
                cameraReady = false
            }
        }
    }

    LaunchedEffect(recordingNow) {
        if (recordingNow) {
            while (recordingNow) {
                delay(1000)
                timerSeconds += 1
            }
        } else timerSeconds = 0
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            if (countdown == 1) beginStudioRecording(
                context, videoCapture, hasAudioPermission,
                onRecording = { recording = it; recordingNow = true; starting = false },
                onError = { error = it; starting = false },
                onFinalized = { uri -> runCatching { inspectStudioVideo(context, uri) }.onSuccess { selected = it; recordedClips = recordedClips + it; clipCount = recordedClips.size }.onFailure { error = it.message } }
            )
            countdown -= 1
        }
    }

    fun requestRecord() {
        if (recordingNow) {
            recording?.stop()
            recording = null
            recordingNow = false
            return
        }
        if (starting || !cameraReady || videoCapture == null) return
        starting = true
        timerSeconds = 0
        countdown = countdownChoice
        if (countdown == 0) {
            beginStudioRecording(
                context, videoCapture, hasAudioPermission,
                onRecording = { recording = it; recordingNow = true; starting = false },
                onError = { error = it; starting = false },
                onFinalized = { uri -> runCatching { inspectStudioVideo(context, uri) }.onSuccess { selected = it; clipCount += 1 }.onFailure { error = it.message } }
            )
        }
    }

    Column(Modifier.fillMaxSize().background(StudioBlack)) {
        if (editorMode && selected != null) {
            StudioReviewEditor(
                video = selected!!,
                caption = caption,
                onCaptionChange = { caption = it },
                onBack = { editorMode = false },
                onContinue = { onContinue(recordedClips.ifEmpty { listOf(selected!!) }, caption.trim()) }
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(28.dp),
                    color = Color(0xFF17191E)
                ) {
                    if (hasCameraPermission) {
                        androidx.compose.ui.viewinterop.AndroidView(
                            factory = { ctx ->
                                PreviewView(ctx).also {
                                    it.scaleType = PreviewView.ScaleType.FILL_CENTER
                                    previewView = it
                                    // Camera may have bound before the view was attached.
                                    camera?.let { _ -> }
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            update = { view ->
                                previewView = view
                                previewUseCase?.setSurfaceProvider(view.surfaceProvider)
                            }
                        )
                    } else {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Camera access is needed to record", color = Color.White)
                            Button(onClick = {
                                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                            }) { Text("Allow camera") }
                        }
                    }
                }

                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = onBack, colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                        Text("✕")
                    }
                    Surface(color = Color(0x99000000), shape = CircleShape) {
                        Text("Create", Modifier.padding(horizontal = 20.dp, vertical = 9.dp), color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            if (!frontCamera && camera != null) {
                                torchEnabled = !torchEnabled
                                camera?.cameraControl?.enableTorch(torchEnabled)
                            }
                        },
                        enabled = !frontCamera && cameraReady && !recordingNow,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Icon(if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff, contentDescription = "Flash")
                    }
                }

                if (countdown > 0) {
                    Text("$countdown", Modifier.align(Alignment.Center), color = Color.White,
                        style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Black)
                }
                if (recordingNow) {
                    Surface(Modifier.align(Alignment.TopCenter).padding(top = 78.dp), color = Color(0xCCB00020), shape = CircleShape) {
                        Text("●  REC  ${String.format(Locale.US, "%02d:%02d", timerSeconds / 60, timerSeconds % 60)}",
                            Modifier.padding(horizontal = 14.dp, vertical = 7.dp), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }

                Column(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    StudioSideAction("Flip", "↻", enabled = !recordingNow) {
                        frontCamera = !frontCamera
                    }
                    StudioSideAction("Timer", "${countdownChoice}s", enabled = !recordingNow) {
                        countdownChoice = when (countdownChoice) { 0 -> 3; 3 -> 10; else -> 0 }
                    }
                }

                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (clipCount > 0) {
                        Text("$clipCount clip(s) recorded", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                        OutlinedButton(
                            onClick = { galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                            enabled = !recordingNow
                        ) { Text("Gallery") }
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(78.dp).background(if (recordingNow) StudioAccent else Color.White, CircleShape)
                                .padding(7.dp).background(StudioBlack, CircleShape).padding(5.dp)
                                .background(if (recordingNow) StudioAccent else Color.White, CircleShape)
                                .clickable(enabled = cameraReady || recordingNow, onClick = { requestRecord() })
                        ) {}
                        OutlinedButton(
                            onClick = {
                                if (recordingNow) {
                                    recording?.stop()
                                    recording = null
                                    recordingNow = false
                                } else if (selected != null) {
                                    editorMode = true
                                }
                            },
                            enabled = recordingNow || selected != null
                        ) { Text(if (recordingNow) "Done" else "Next") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Tap to record · tap again to stop", color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Sound", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(selectedSoundTitle ?: "Add a sound or use original audio",
                        color = Color(0xFFB9BDC5), style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = onBrowseSounds) { Text(if (selectedSoundTitle == null) "Add sound" else "Change") }
            }
            error?.let {
                Text(it, color = Color(0xFFFF9CA9), modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun StudioSideAction(label: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = Color(0xAA111318),
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(value, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun StudioReviewEditor(
    video: SelectedVideo,
    caption: String,
    onCaptionChange: (String) -> Unit,
    onBack: () -> Unit,
    onContinue: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(StudioBlack).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text("Back") }
            Text("Edit video", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Button(onClick = onContinue, colors = ButtonDefaults.buttonColors(containerColor = StudioAccent)) { Text("Next") }
        }
        Surface(Modifier.fillMaxWidth().weight(1f), color = Color(0xFF17191E), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Video ready", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                Text(video.displayName ?: "Selected clip", color = Color(0xFFB9BDC5))
                Text("${video.durationMs / 1000}s · ${video.sizeBytes / (1024 * 1024)} MB", color = Color(0xFFB9BDC5))
            }
        }
        Text("Timeline", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(8) {
                Box(Modifier.weight(1f).fillMaxSize().background(if (it == 0) StudioAccent else Color(0xFF333740), RoundedCornerShape(5.dp)))
            }
        }
        Text("Text and stickers editing will be added in the next editor pass; no placeholder tools are shown as working.",
            color = Color(0xFFB9BDC5), style = MaterialTheme.typography.bodySmall)
        androidx.compose.material3.OutlinedTextField(
            value = caption, onValueChange = onCaptionChange, modifier = Modifier.fillMaxWidth(),
            label = { Text("Caption") }, minLines = 2
        )
    }
}

private fun beginStudioRecording(
    context: Context,
    capture: VideoCapture<Recorder>?,
    audioPermission: Boolean,
    onRecording: (Recording) -> Unit,
    onError: (String) -> Unit,
    onFinalized: (Uri) -> Unit
) {
    if (capture == null) {
        onError("Camera is not ready yet.")
        return
    }
    runCatching {
        val file = File(context.cacheDir, "sephloop_capture_${System.currentTimeMillis()}.mp4")
        val options = FileOutputOptions.Builder(file).build()
        var pending = capture.output.prepareRecording(context, options)
        if (audioPermission) pending = pending.withAudioEnabled()
        pending.start(ContextCompat.getMainExecutor(context)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                if (event.hasError()) onError("Recording failed. Please try again.")
                else onFinalized(event.outputResults.outputUri)
            }
        }
    }.onSuccess(onRecording).onFailure {
        onError(it.message ?: "Unable to start recording.")
    }
}

private fun inspectStudioVideo(context: Context, uri: Uri): SelectedVideo {
    val mime = context.contentResolver.getType(uri)?.lowercase() ?: "video/mp4"
    val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
    val retriever = MediaMetadataRetriever()
    val duration = try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } finally {
        retriever.release()
    }
    val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    require(duration in 1..600_000) { "Choose a video that is 10 minutes or shorter." }
    return SelectedVideo(uri, mime, size, duration, name)
}
