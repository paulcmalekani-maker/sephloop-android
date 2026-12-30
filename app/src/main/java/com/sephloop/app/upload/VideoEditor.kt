package com.sephloop.app.upload

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.Effects
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

data class ClipEdit(
    val source: Uri,
    val startMs: Long,
    val endMs: Long,
    val speed: Float = 1f,
    val removeAudio: Boolean = false
) {
    init {
        require(startMs >= 0L && endMs > startMs) { "Choose a valid clip trim range." }
        require(speed in 0.25f..3f) { "Clip speed must be between 0.25x and 3x." }
    }
}

class VideoEditor(private val context: Context) {
    suspend fun export(
        source: Uri,
        startMs: Long,
        endMs: Long,
        removeAudio: Boolean
    ): SelectedVideo = exportSequence(
        listOf(ClipEdit(source, startMs, endMs, 1f, removeAudio)),
        filePrefix = "sephloop-edit"
    )

    /**
     * Transcodes a sequence of individually trimmed and speed-adjusted clips into one MP4.
     * The same sequence is used for camera takes and imported gallery clips.
     */
    suspend fun exportSequence(
        clips: List<ClipEdit>,
        overlayBitmap: android.graphics.Bitmap? = null,
        filePrefix: String = "sephloop-montage"
    ): SelectedVideo = suspendCancellableCoroutine { continuation ->
        require(clips.isNotEmpty()) { "Add at least one clip to your timeline." }
        val output = File(context.cacheDir, "$filePrefix-${System.currentTimeMillis()}.mp4")
        val editedItems = clips.map { clip ->
            val mediaItem = MediaItem.Builder()
                .setUri(clip.source)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.startMs)
                        .setEndPositionMs(clip.endMs)
                        .build()
                )
                .build()
            val speedProvider = object : SpeedProvider {
                override fun getSpeed(presentationTimeUs: Long): Float = clip.speed
                override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
            }
            val builder = EditedMediaItem.Builder(mediaItem)
                .setRemoveAudio(clip.removeAudio)
                .setSpeed(speedProvider)
            if (overlayBitmap != null) {
                val overlay = OverlayEffect(listOf(BitmapOverlay.createStaticBitmapOverlay(overlayBitmap)))
                builder.setEffects(Effects(emptyList(), listOf(overlay)))
            }
            builder.build()
        }
        val sequence = EditedMediaItemSequence.withAudioAndVideoFrom(editedItems)
        val composition = Composition.Builder(sequence).build()

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (!continuation.isActive) {
                        overlayBitmap?.recycle()
                        output.delete()
                        return
                    }
                    overlayBitmap?.recycle()
                    val size = output.length()
                    if (size <= 0L) {
                        continuation.resumeWithException(
                            IllegalStateException("The edited video export was empty.")
                        )
                    } else {
                        val retriever = android.media.MediaMetadataRetriever()
                        val duration = try {
                            retriever.setDataSource(output.absolutePath)
                            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                                ?.toLongOrNull() ?: clips.sumOf { ((it.endMs - it.startMs) / it.speed).toLong() }
                        } finally {
                            retriever.release()
                        }
                        continuation.resume(
                            SelectedVideo(
                                uri = Uri.fromFile(output),
                                mimeType = "video/mp4",
                                sizeBytes = size,
                                durationMs = duration,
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
                    overlayBitmap?.recycle()
                    output.delete()
                    if (continuation.isActive) continuation.resumeWithException(exportException)
                }
            })
            .build()

        continuation.invokeOnCancellation {
            transformer.cancel()
            overlayBitmap?.recycle()
            output.delete()
        }
        try {
            transformer.start(composition, output.absolutePath)
        } catch (exception: Exception) {
            output.delete()
            if (continuation.isActive) continuation.resumeWithException(exception)
        }
    }
}
