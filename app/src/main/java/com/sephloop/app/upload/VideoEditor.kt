package com.sephloop.app.upload

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

class VideoEditor(private val context: Context) {
    suspend fun export(
        source: Uri,
        startMs: Long,
        endMs: Long,
        removeAudio: Boolean
    ): SelectedVideo = suspendCancellableCoroutine { continuation ->
        require(startMs >= 0 && endMs > startMs) { "Choose a valid trim range." }
        val output = File(context.cacheDir, "sephloop-edit-${System.currentTimeMillis()}.mp4")
        val mediaItem = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
            .build()
        val editedItem = EditedMediaItem.Builder(mediaItem)
            .setRemoveAudio(removeAudio)
            .build()

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (!continuation.isActive) {
                        output.delete()
                        return
                    }
                    val size = output.length()
                    if (size <= 0L) {
                        continuation.resumeWithException(
                            IllegalStateException("The edited video export was empty.")
                        )
                    } else {
                        continuation.resume(
                            SelectedVideo(
                                uri = Uri.fromFile(output),
                                mimeType = "video/mp4",
                                sizeBytes = size,
                                durationMs = endMs - startMs,
                                displayName = output.name
                            )
                        )
                    }
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    output.delete()
                    if (continuation.isActive) {
                        continuation.resumeWithException(exportException)
                    }
                }
            })
            .build()

        continuation.invokeOnCancellation {
            transformer.cancel()
            output.delete()
        }
        try {
            transformer.start(editedItem, output.absolutePath)
        } catch (exception: Exception) {
            output.delete()
            if (continuation.isActive) continuation.resumeWithException(exception)
        }
    }
}
