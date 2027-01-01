package com.sephloop.app.upload

import com.sephloop.app.ui.SephLoopColors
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
import androidx.compose.material.icons.filled.Close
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

private val StudioBlack = SephLoopColors.Black
private val StudioAccent = SephLoopColors.Primary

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
    var error by remember { mutableStateOf<String?>(null) }
    var starting by remember { mutableStateOf(false) }
    var cameraReady by remember { mutableStateOf(false) }

    val galleryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching { inspectStudioVideo(context, uri) }
                .onSuccess {
                    selected = it
                    recordedClips = listOf(it)
                    clipCount = 1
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
                onFinalized = { uri -> runCatching { inspectStudioVideo(context, uri) }.onSuccess { clip -> selected = clip; recordedClips = recordedClips + clip; clipCount = recordedClips.size }.onFailure { error = it.message } }
            )
        }
    }

    Column(Modifier.fillMaxSize().background(StudioBlack)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color.Black
            ) {
                if (hasCameraPermission) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { ctx ->
                            PreviewView(ctx).also {
                                it.scaleType = PreviewView.ScaleType.FILL_CENTER
                                previewView = it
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
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.18f))
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onBack,
                    shape = CircleShape,
                    color = Color(0x66000000),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, contentDescription = "Close camera", tint = Color.White)
                    }
                }
                Surface(
                    onClick = onBrowseSounds,
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0x99000000)
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("♫", color = Color.White, fontWeight = FontWeight.Bold)
                        Text(selectedSoundTitle ?: "Add sound", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
                Surface(
                    onClick = {
                        if (!frontCamera && camera != null) {
                            torchEnabled = !torchEnabled
                            camera?.cameraControl?.enableTorch(torchEnabled)
                        }
                    },
                    enabled = !frontCamera && cameraReady && !recordingNow,
                    shape = CircleShape,
                    color = Color(0x66000000),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff, contentDescription = "Flash", tint = Color.White)
                    }
                }
            }

            if (countdown > 0) {
                Text(
                    "$countdown",
                    Modifier.align(Alignment.Center),
                    color = Color.White,
                    style = MaterialTheme.typography.displayLarge,
                    fontWeight = FontWeight.Black
                )
            }
            if (recordingNow) {
                Surface(
                    Modifier.align(Alignment.TopCenter).padding(top = 76.dp),
                    color = SephLoopColors.Primary.copy(alpha = 0.88f),
                    shape = CircleShape
                ) {
                    Text(
                        "●  REC  ${String.format(Locale.US, "%02d:%02d", timerSeconds / 60, timerSeconds % 60)}",
                        Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 12.dp, top = 54.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                StudioSideAction("Flip", "", enabled = !recordingNow) {
                    frontCamera = !frontCamera
                }
                StudioSideAction("Timer", "${countdownChoice}s", enabled = !recordingNow) {
                    countdownChoice = when (countdownChoice) { 0 -> 3; 3 -> 10; else -> 0 }
                }
            }

            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.76f))
                        )
                    )
                    .padding(start = 18.dp, end = 18.dp, top = 42.dp, bottom = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (clipCount > 0) {
                    Text("$clipCount clip(s) recorded", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    OutlinedButton(
                        onClick = { galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                        enabled = !recordingNow,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) { Text("Upload") }
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(78.dp)
                            .background(if (recordingNow) SephLoopColors.Primary else Color.White, CircleShape)
                            .padding(7.dp).background(StudioBlack, CircleShape).padding(5.dp)
                            .background(if (recordingNow) SephLoopColors.Primary else Color.White, CircleShape)
                            .clickable(enabled = cameraReady || recordingNow, onClick = { requestRecord() })
                    ) {}
                    OutlinedButton(
                        onClick = {
                            if (recordingNow) {
                                recording?.stop()
                                recording = null
                                recordingNow = false
                            } else if (selected != null) {
                                onContinue(recordedClips.ifEmpty { listOf(selected!!) }, "")
                            }
                        },
                        enabled = recordingNow || selected != null,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) { Text(if (recordingNow) "Done" else "Next") }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text("Camera", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Templates", color = Color.White.copy(alpha = 0.68f))
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    "Tap to record · tap again to stop",
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            error?.let {
                Text(
                    it,
                    Modifier.align(Alignment.BottomCenter).padding(horizontal = 18.dp, vertical = 8.dp),
                    color = Color(0xFFFF9CA9),
                    style = MaterialTheme.typography.bodySmall
                )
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
                if (label == "Flip") {
                    Icon(Icons.Filled.FlipCameraAndroid, contentDescription = "Switch camera", tint = Color.White)
                } else {
                    Text(value, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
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
