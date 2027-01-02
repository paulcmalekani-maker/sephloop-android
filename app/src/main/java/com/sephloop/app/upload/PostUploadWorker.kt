package com.sephloop.app.upload

import android.content.Context
import android.net.Uri
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.notifications.UploadNotifications
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.TimeUnit

private class ProcessingFailedException(message: String) : Exception(message)

class PostUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val uriText = inputData.getString(KEY_URI) ?: return@withContext terminalFailure()
        val uri = Uri.parse(uriText)
        val caption = inputData.getString(KEY_CAPTION).orEmpty()
        val visibility = inputData.getString(KEY_VISIBILITY) ?: "public"
        val workKey = inputData.getString(KEY_WORK_KEY) ?: id.toString()
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ticketKey = "ticket_$workKey"

        try {
            setProgress(
                Data.Builder()
                    .putString(KEY_STAGE, STAGE_PREPARING)
                    .putInt(KEY_PROGRESS, 0)
                    .build()
            )
            // Keep WorkManager's long-running foreground execution. The app also
            // observes the same worker progress to show its in-app status banner.
            setForeground(createForegroundInfo())

            val userId = SupabaseClientProvider.client.auth.currentUserOrNull()?.id
                ?: return@withContext retryOrFail()
            ProfileRepository().getProfile(userId) ?: return@withContext retryOrFail()

            val media = inspectPostMedia(applicationContext, uri)
            val repository = VideoUploadRepository()
            val savedVideoId = prefs.getString(ticketKey, null)

            if (savedVideoId != null) {
                val status = repository.getUploadStatus(savedVideoId)
                if (status.status == "published") {
                    prefs.edit().remove(ticketKey).apply()
                    clearSavedUploadInput(applicationContext, workKey)
                    cancelUploadNotification()
                    setProgress(
                        Data.Builder()
                            .putString(KEY_STAGE, STAGE_COMPLETE)
                            .putInt(KEY_PROGRESS, 100)
                            .build()
                    )
                    return@withContext publishedResult(savedVideoId)
                }
                if (status.status == "failed") {
                    prefs.edit().remove(ticketKey).apply()
                    return@withContext terminalFailure()
                }
                if (status.uploadComplete) {
                    repository.completeUpload(savedVideoId)
                    setProgress(
                        Data.Builder()
                            .putString(KEY_STAGE, STAGE_PREPARING)
                            .putInt(KEY_PROGRESS, 100)
                            .build()
                    )
                    if (waitForProcessing(repository, savedVideoId)) {
                        prefs.edit().remove(ticketKey).apply()
                        clearSavedUploadInput(applicationContext, workKey)
                        cancelUploadNotification()
                        setProgress(
                            Data.Builder()
                                .putString(KEY_STAGE, STAGE_COMPLETE)
                                .putInt(KEY_PROGRESS, 100)
                                .build()
                        )
                        return@withContext publishedResult(savedVideoId)
                    }
                    if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
                        prefs.edit().remove(ticketKey).apply()
                        return@withContext terminalFailure()
                    }
                    return@withContext Result.retry()
                }
            }

            val ticket = if (savedVideoId == null) {
                repository.createPost(media, caption, visibility).also {
                    prefs.edit().putString(ticketKey, it.videoId).apply()
                }
            } else {
                repository.refreshUpload(savedVideoId, media.mimeType)
                    ?: return@withContext retryOrFail()
            }

            setProgress(
                Data.Builder()
                    .putString(KEY_STAGE, STAGE_UPLOADING)
                    .putInt(KEY_PROGRESS, 0)
                    .build()
            )

            var lastReportedPercent = -1
            B2PresignedUploadClient().upload(
                context = applicationContext,
                uri = uri,
                signedPutUrl = ticket.uploadUrl,
                contentType = ticket.contentType,
                expectedSizeBytes = media.sizeBytes
            ) { sent, total ->
                val percent = (
                    (sent.toDouble() / total.coerceAtLeast(1L)) * 100
                ).toInt().coerceIn(0, 100)

                if (percent != lastReportedPercent) {
                    setProgressAsync(
                        Data.Builder()
                            .putString(KEY_STAGE, STAGE_UPLOADING)
                            .putInt(KEY_PROGRESS, percent)
                            .build()
                    )
                    setForegroundAsync(createForegroundInfo(percent))
                    lastReportedPercent = percent
                }
            }

            repository.completeUpload(ticket.videoId)
            setProgress(
                Data.Builder()
                    .putString(KEY_STAGE, STAGE_PREPARING)
                    .putInt(KEY_PROGRESS, 100)
                    .build()
            )

            if (waitForProcessing(repository, ticket.videoId)) {
                prefs.edit().remove(ticketKey).apply()
                clearSavedUploadInput(applicationContext, workKey)
                cancelUploadNotification()
                setProgress(
                    Data.Builder()
                        .putString(KEY_STAGE, STAGE_COMPLETE)
                        .putInt(KEY_PROGRESS, 100)
                        .build()
                )
                publishedResult(ticket.videoId)
            } else if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
                prefs.edit().remove(ticketKey).apply()
                cancelUploadNotification()
                terminalFailure()
            } else {
                Result.retry()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            val permanentFailure = exception is ProcessingFailedException ||
                exception is SecurityException ||
                exception is java.io.FileNotFoundException ||
                exception is IllegalArgumentException

            if (permanentFailure || runAttemptCount >= MAX_RETRY_ATTEMPTS) {
                prefs.edit().remove(ticketKey).apply()
                terminalFailure()
            } else {
                Result.retry()
            }
        }
    }

    private fun publishedResult(videoId: String): Result {
        UploadNotifications.showPublished(applicationContext, videoId)
        return Result.success(Data.Builder().putString(KEY_VIDEO_ID, videoId).build())
    }

    private fun terminalFailure(): Result {
        UploadNotifications.showFailed(applicationContext, id.toString())
        return Result.failure()
    }

    private suspend fun waitForProcessing(
        repository: VideoUploadRepository,
        videoId: String
    ): Boolean {
        repeat(12) { attempt ->
            val status = repository.getUploadStatus(videoId)
            when (status.status) {
                "published" -> return true
                "failed" -> throw ProcessingFailedException(
                    status.processingError ?: "SephLoop could not prepare this video."
                )
            }
            if (attempt < 11) delay(5_000)
        }
        return false
    }

    private fun retryOrFail(): Result =
        if (runAttemptCount >= MAX_RETRY_ATTEMPTS) terminalFailure() else Result.retry()

    private fun createForegroundInfo(progress: Int = 0): ForegroundInfo {
        val notification: Notification = NotificationCompat.Builder(applicationContext, "sephloop_uploads")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Uploading your post")
            .setContentText(
                if (progress > 0) "$progress% uploaded"
                else "SephLoop will keep uploading in the background."
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, progress <= 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                UPLOAD_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(UPLOAD_NOTIFICATION_ID, notification)
        }
    }

    private fun cancelUploadNotification() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(UPLOAD_NOTIFICATION_ID)
    }

    companion object {
        private const val UPLOAD_NOTIFICATION_ID = 7401
        const val TAG = "sephloop_post_upload"
        const val KEY_PROGRESS = "progress"
        const val KEY_STAGE = "stage"
        const val KEY_VIDEO_ID = "video_id"
        const val STAGE_PREPARING = "preparing"
        const val STAGE_UPLOADING = "uploading"
        const val STAGE_COMPLETE = "complete"

        private const val KEY_ACTIVE_WORK_ID = "active_work_id"
        private const val KEY_URI = "media_uri"
        private const val KEY_CAPTION = "caption"
        private const val KEY_VISIBILITY = "visibility"
        private const val KEY_WORK_KEY = "work_key"
        private const val PREFS = "sephloop_upload_resume"
        private const val INPUT_PREFIX = "retry_input_"
        private const val MAX_RETRY_ATTEMPTS = 7

        fun enqueue(
            context: Context,
            media: SelectedPostMedia,
            caption: String,
            visibility: String
        ): UUID {
            val workId = UUID.randomUUID()
            val input = Data.Builder()
                .putString(KEY_URI, media.uri.toString())
                .putString(KEY_CAPTION, caption)
                .putString(KEY_VISIBILITY, visibility)
                .putString(KEY_WORK_KEY, workId.toString())
                .build()
            enqueueWork(context, workId, input)
            return workId
        }

        fun activeWorkId(context: Context): String? =
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE_WORK_ID, null)

        fun clearActiveWork(context: Context, workId: String) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getString(KEY_ACTIVE_WORK_ID, null) == workId) {
                prefs.edit().remove(KEY_ACTIVE_WORK_ID).apply()
            }
        }

        fun retry(context: Context, failedWorkId: String): UUID? {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val oldKey = "${INPUT_PREFIX}$failedWorkId"
            val uri = prefs.getString("${oldKey}_uri", null) ?: return null
            val caption = prefs.getString("${oldKey}_caption", "").orEmpty()
            val visibility = prefs.getString("${oldKey}_visibility", "public") ?: "public"
            val workId = UUID.randomUUID()
            val input = Data.Builder()
                .putString(KEY_URI, uri)
                .putString(KEY_CAPTION, caption)
                .putString(KEY_VISIBILITY, visibility)
                .putString(KEY_WORK_KEY, workId.toString())
                .build()
            enqueueWork(appContext, workId, input)
            prefs.edit().remove("${oldKey}_uri").remove("${oldKey}_caption")
                .remove("${oldKey}_visibility").apply()
            return workId
        }

        private fun saveUploadInput(context: Context, workId: UUID, input: Data) {
            val key = "${INPUT_PREFIX}$workId"
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("${key}_uri", input.getString(KEY_URI))
                .putString("${key}_caption", input.getString(KEY_CAPTION).orEmpty())
                .putString("${key}_visibility", input.getString(KEY_VISIBILITY) ?: "public")
                .apply()
        }

        private fun clearSavedUploadInput(context: Context, workKey: String) {
            val key = "${INPUT_PREFIX}$workKey"
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove("${key}_uri").remove("${key}_caption")
                .remove("${key}_visibility").apply()
        }

        private fun enqueueWork(context: Context, workId: UUID, input: Data) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = OneTimeWorkRequestBuilder<PostUploadWorker>()
                .setId(workId)
                .setInputData(input)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()

            saveUploadInput(context, workId, input)
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ACTIVE_WORK_ID, workId.toString()).apply()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("post_upload_$workId", ExistingWorkPolicy.KEEP, request)
        }
    }
}
