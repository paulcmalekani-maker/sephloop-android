package com.sephloop.app.upload

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Creates the two immutable video assets required by SephLoop:
 * - playback.mp4: clean video for in-app playback
 * - download-watermarked.mp4: a separate export with embedded moving attribution
 *
 * This class deliberately does not upload or publish files. The upload pipeline must
 * verify and register every output before the video can become visible.
 */
@UnstableApi
class OnDeviceVideoProcessor(private val context: Context) {

    data class ProcessedVideo(
        val playbackFile: File,
        val watermarkedDownloadFile: File,
        val thumbnailFile: File,
        val durationMs: Long
    )

    suspend fun process(
        sourceUri: Uri,
        creatorUsername: String,
        outputDirectory: File = File(context.cacheDir, "sephloop-exports")
    ): ProcessedVideo {
        require(creatorUsername.matches(Regex("[A-Za-z0-9._-]{1,30}"))) {
            "Your username contains characters that cannot be used in video attribution."
        }
        require(sourceUri != Uri.EMPTY) { "The selected video could not be opened." }
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            throw IllegalStateException("Unable to prepare temporary video storage.")
        }

        val playback = File(outputDirectory, "playback-${System.currentTimeMillis()}.mp4")
        val watermarked = File(outputDirectory, "download-${System.currentTimeMillis()}.mp4")
        val thumbnail = File(outputDirectory, "thumbnail-${System.currentTimeMillis()}.jpg")

        val durationMs = readDuration(sourceUri)
        try {
            export(sourceUri, playback, null)
            export(sourceUri, watermarked, movingWatermark(creatorUsername, durationMs))
            createThumbnail(sourceUri, thumbnail)
            check(playback.isFile && playback.length() > 0L) {
                "The clean playback video could not be exported."
            }
            check(watermarked.isFile && watermarked.length() > 0L) {
                "The watermarked download video could not be exported."
            }
            check(thumbnail.isFile && thumbnail.length() > 0L) {
                "The video thumbnail could not be created."
            }
            return ProcessedVideo(playback, watermarked, thumbnail, durationMs)
        } catch (error: Exception) {
            playback.delete()
            watermarked.delete()
            thumbnail.delete()
            throw error
        }
    }

    private fun readDuration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: throw IllegalArgumentException("Unable to read the selected video's duration.")
        } finally {
            retriever.release()
        }
    }

    private suspend fun export(
        sourceUri: Uri,
        destination: File,
        overlay: BitmapOverlay?
    ) = suspendCancellableCoroutine<Unit> { continuation ->
        val videoEffects = if (overlay == null) {
            emptyList()
        } else {
            listOf(OverlayEffect(listOf(overlay)))
        }
        val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(sourceUri))
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult
                ) {
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    if (continuation.isActive) continuation.resumeWithException(exportException)
                }
            })
            .build()

        continuation.invokeOnCancellation {
            runCatching { transformer.cancel() }
            destination.delete()
        }
        try {
            transformer.start(editedItem, destination.absolutePath)
        } catch (error: Exception) {
            destination.delete()
            if (continuation.isActive) continuation.resumeWithException(error)
        }
    }

    private fun movingWatermark(username: String, durationMs: Long): BitmapOverlay {
        val bitmap = createWatermarkBitmap(username)
        val cycleUs = (durationMs.coerceAtLeast(1L) * 1_000L).coerceAtLeast(1_000_000L)
        return object : BitmapOverlay() {
            override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmap

            override fun getOverlaySettings(presentationTimeUs: Long): androidx.media3.common.OverlaySettings {
                val phase = (presentationTimeUs.toDouble() / cycleUs.toDouble()) * 2.0 * PI
                val x = (cos(phase) * 0.68).toFloat()
                val y = (sin(phase * 0.73) * 0.72).toFloat()
                return StaticOverlaySettings.Builder()
                    .setScale(0.48f, 0.48f)
                    .setAlphaScale(0.82f)
                    .setOverlayFrameAnchor(0f, 0f)
                    .setBackgroundFrameAnchor(x, y)
                    .build()
            }
        }
    }

    private fun createWatermarkBitmap(username: String): Bitmap {
        val density = context.resources.displayMetrics.density
        val width = (520 * density).toInt().coerceAtLeast(520)
        val height = (92 * density).toInt().coerceAtLeast(92)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val padding = 12f * density
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 5, 3, 8)
        }
        canvas.drawRoundRect(
            RectF(1f, 1f, width - 1f, height - 1f),
            height / 2f,
            height / 2f,
            background
        )
        val brand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize =  thirtyTwo(density)
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
        }
        val attribution = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = 235
            textSize = 22f * density
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        val centerY = height / 2f
        canvas.drawText("SephLoop", padding, centerY - 2f * density, brand)
        canvas.drawText("@$username", padding, centerY + 27f * density, attribution)
        return bitmap
    }

    private fun thirtyTwo(density: Float) = 30f * density

    private fun createThumbnail(sourceUri: Uri, destination: File) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, sourceUri)
            val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: throw IllegalStateException("Unable to create a thumbnail from this video.")
            FileOutputStream(destination).use { output ->
                if (!frame.compress(Bitmap.CompressFormat.JPEG, 88, output)) {
                    throw IllegalStateException("Unable to save the video thumbnail.")
                }
            }
            frame.recycle()
        } finally {
            retriever.release()
        }
    }
}
