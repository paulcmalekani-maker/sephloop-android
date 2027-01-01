package com.sephloop.app.upload

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Streams a selected original media file directly to a short-lived B2 S3 presigned PUT URL.
 * The Supabase bearer token is intentionally not sent to the storage host.
 */
class B2PresignedUploadClient {
    suspend fun upload(
        context: Context,
        uri: Uri,
        signedPutUrl: String,
        contentType: String,
        expectedSizeBytes: Long,
        onProgress: (sentBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ) = withContext(Dispatchers.IO) {
        require(signedPutUrl.startsWith("https://")) {
            "The storage upload URL must use HTTPS."
        }
        require(expectedSizeBytes in 1..(if (contentType.startsWith("image/")) 50L * 1024 * 1024 else 500L * 1024 * 1024)) {
            "The upload file exceeds its permitted size."
        }
        require(contentType in setOf("video/mp4", "video/quicktime", "video/webm", "image/jpeg", "image/png", "image/webp")) {
            "Unsupported upload content type."
        }

        val connection = (URL(signedPutUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
            useCaches = false
            instanceFollowRedirects = false
            setFixedLengthStreamingMode(expectedSizeBytes)
            setRequestProperty("Content-Type", contentType)
        }
        val coroutineContext = currentCoroutineContext()
        coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) connection.disconnect()
        }

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Unable to open the selected media file.")
            input.use { source ->
                connection.outputStream.use { destination ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 16)
                    var sent = 0L
                    var lastReported = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        destination.write(buffer, 0, count)
                        sent += count
                        if (sent - lastReported >= 1024 * 1024 || sent == expectedSizeBytes) {
                            onProgress(sent, expectedSizeBytes)
                            lastReported = sent
                        }
                    }
                    if (sent != expectedSizeBytes) {
                        throw IOException("File size changed while it was being uploaded.")
                    }
                }
            }

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                val details = runCatching {
                    connection.errorStream?.bufferedReader()?.use { it.readText().take(2000) }
                }.getOrNull().orEmpty()
                throw IOException("Backblaze upload failed ($responseCode). $details")
            }
            onProgress(expectedSizeBytes, expectedSizeBytes)
        } finally {
            connection.disconnect()
        }
    }
}
