package com.sephloop.app.upload

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException

data class SelectedPostMedia(
    val uri: Uri,
    val mediaType: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val displayName: String?
)

fun SelectedVideo.asPostMedia(): SelectedPostMedia = SelectedPostMedia(
    uri = uri,
    mediaType = "video",
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    durationMs = durationMs,
    displayName = displayName
)

fun inspectPostMedia(context: Context, uri: Uri): SelectedPostMedia {
    val resolver = context.contentResolver
    runCatching {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        ?: uri.lastPathSegment
    val extension = name?.substringAfterLast('.', "")?.lowercase()
    val rawMime = resolver.getType(uri)?.lowercase()
    val extensionMime = when (extension) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        else -> null
    }
    val supported = setOf("image/jpeg", "image/png", "image/webp", "video/mp4", "video/quicktime", "video/webm")
    val mime = rawMime?.takeIf { it in supported } ?: extensionMime
        ?: throw IOException("Choose one JPG, PNG, WebP, MP4, MOV or WebM file.")

    if (mime.startsWith("video/")) return inspectVideo(context, uri).asPostMedia()

    val descriptorSize = runCatching {
        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }.getOrDefault(-1L)
    val queriedSize = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
        ?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst() && index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else -1L
        } ?: -1L
    val fileSize = if (uri.scheme == "file") {
        uri.path?.let { path -> java.io.File(path).takeIf { it.isFile }?.length() } ?: -1L
    } else -1L
    val actualSize = descriptorSize.takeIf { it > 0L }
        ?: queriedSize.takeIf { it > 0L }
        ?: fileSize
    if (actualSize <= 0L) throw IOException("Unable to determine the selected file size.")
    if (actualSize > 50L * 1024 * 1024) throw IOException("Photos must be 50 MB or smaller.")
    return SelectedPostMedia(uri, "image", mime, actualSize, 0L, name)
}
