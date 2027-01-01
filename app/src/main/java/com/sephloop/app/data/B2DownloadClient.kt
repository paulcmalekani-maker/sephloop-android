package com.sephloop.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads a short-lived B2 link without loading the video into memory.
 */
class B2DownloadClient {
    suspend fun download(
        signedUrl: String,
        destination: OutputStream,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Long = withContext(Dispatchers.IO) {
        require(signedUrl.startsWith("https://")) {
            "The video download link must use HTTPS."
        }

        val connection = (URL(signedUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 120_000
            useCaches = false
            instanceFollowRedirects = false
        }
        val coroutineContext = currentCoroutineContext()
        coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) connection.disconnect()
        }

        try {
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                val details = runCatching {
                    connection.errorStream?.bufferedReader()?.use { it.readText().take(1000) }
                }.getOrNull().orEmpty()
                throw IOException("The video download failed ($responseCode). $details")
            }

            val contentType = connection.contentType?.substringBefore(";")?.trim()?.lowercase()
            if (contentType != null && contentType != "video/mp4" && contentType != "application/octet-stream") {
                throw IOException("The server returned an unexpected video file type.")
            }

            val expectedBytes = connection.contentLengthLong
            if (expectedBytes > MAX_DOWNLOAD_BYTES) {
                throw IOException("The video is too large to save on this device.")
            }

            var downloadedBytes = 0L
            connection.inputStream.use { source ->
                val buffer = ByteArray(64 * 1024)
                var lastReported = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    downloadedBytes += count
                    if (downloadedBytes > MAX_DOWNLOAD_BYTES) {
                        throw IOException("The downloaded video exceeded the allowed size.")
                    }
                    destination.write(buffer, 0, count)
                    if (downloadedBytes - lastReported >= 1024 * 1024 ||
                        (expectedBytes > 0 && downloadedBytes == expectedBytes)
                    ) {
                        onProgress(downloadedBytes, expectedBytes.coerceAtLeast(0L))
                        lastReported = downloadedBytes
                    }
                }
            }

            if (downloadedBytes <= 0L) throw IOException("The downloaded video was empty.")
            if (expectedBytes > 0 && downloadedBytes != expectedBytes) {
                throw IOException("The video download ended before the full file arrived.")
            }
            destination.flush()
            onProgress(downloadedBytes, expectedBytes.coerceAtLeast(downloadedBytes))
            downloadedBytes
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_DOWNLOAD_BYTES = 750L * 1024L * 1024L
    }
}
