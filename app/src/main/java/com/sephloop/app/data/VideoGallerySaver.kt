package com.sephloop.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.IOException

/**
 * Saves the branded download asset returned by the video download function
 * into the device gallery without buffering the complete media in memory.
 */
class VideoGallerySaver {
    suspend fun save(
        context: Context,
        video: Video,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Uri {
        val repository = VideoDownloadRepository()
        var readyUrl: String? = null
        var waitMs = 1_500L
        for (attempt in 0 until 8) {
            readyUrl = withContext(Dispatchers.IO) { repository.getDownloadUrl(video.id) }
            if (readyUrl != null) break
            if (attempt < 7) {
                delay(waitMs)
                waitMs = (waitMs * 2).coerceAtMost(15_000L)
            }
        }
        val firstUrl = readyUrl
            ?: throw IOException("The branded download is still being prepared. Please try again shortly.")

        val isImage = video.mediaType == "image"
        val mime = video.mimeType ?: if (isImage) "image/jpeg" else "video/mp4"
        val extension = when (mime.lowercase()) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/jpeg" -> "jpg"
            "video/quicktime" -> "mov"
            "video/webm" -> "webm"
            else -> "mp4"
        }
        val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

        var lastError: Exception? = null
        for (attempt in 0 until 3) {
            val signedUrl = if (attempt == 0) firstUrl else {
                withContext(Dispatchers.IO) { repository.getDownloadUrl(video.id) }
                    ?: throw IOException("A fresh branded download link is not ready yet.")
            }
            var savedUri: Uri? = null
            try {
                savedUri = withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "SephLoop-${video.id}.$extension")
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(
                                MediaStore.MediaColumns.RELATIVE_PATH,
                                if (isImage) "Pictures/SephLoop" else "Movies/SephLoop"
                            )
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }
                    val uri = resolver.insert(collection, values)
                        ?: throw IOException("Unable to create a gallery media entry.")
                    try {
                        val output = resolver.openOutputStream(uri, "w")
                            ?: throw IOException("Unable to open the gallery media file.")
                        output.use { destination ->
                            B2DownloadClient().download(
                                signedUrl = signedUrl,
                                destination = destination,
                                expectedMimeType = mime,
                                onProgress = onProgress
                            )
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val completed = ContentValues().apply {
                                put(MediaStore.MediaColumns.IS_PENDING, 0)
                            }
                            if (resolver.update(uri, completed, null, null) != 1) {
                                throw IOException("The media could not be saved to your gallery.")
                            }
                        }
                        uri
                    } catch (exception: Exception) {
                        resolver.delete(uri, null, null)
                        throw exception
                    }
                }
                return savedUri
            } catch (exception: Exception) {
                if (exception is kotlinx.coroutines.CancellationException) throw exception
                lastError = exception
                val retryable = when (exception) {
                    is PermanentDownloadException -> false
                    is DownloadHttpException -> exception.retryable
                    is IOException -> true
                    else -> false
                }
                if (!retryable || attempt == 2) throw exception
                delay(1_000L * (1L shl attempt))
            }
        }
        throw lastError ?: IOException("The branded media could not be saved.")
    }
}
