package com.sephloop.app.upload

import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.net.Uri
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sephloop.app.MainActivity
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private class ProcessingFailedException(message: String) : Exception(message)

class PostUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val uriText = inputData.getString(KEY_URI) ?: return@withContext Result.failure()
        val uri = Uri.parse(uriText)
        val caption = inputData.getString(KEY_CAPTION).orEmpty()
        val visibility = inputData.getString(KEY_VISIBILITY) ?: "public"
        val workKey = inputData.getString(KEY_WORK_KEY) ?: id.toString()
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ticketKey = "ticket_$workKey"

        try {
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
                    showPostStatus(savedVideoId, "Your video is ready!", "Your video has finished processing and is now available on SephLoop.")
                    prefs.edit().remove(ticketKey).apply()
                    applicationContext.getSystemService(Context.NOTIFICATION_SERVICE).let { (it as NotificationManager).cancel(UPLOAD_NOTIFICATION_ID) }
                    setProgress(Data.Builder().putInt(KEY_PROGRESS, 100).build())
                    return@withContext Result.success()
                }
                if (status.status == "failed") {
                    prefs.edit().remove(ticketKey).apply()
                    applicationContext.getSystemService(Context.NOTIFICATION_SERVICE).let { (it as NotificationManager).cancel(UPLOAD_NOTIFICATION_ID) }
                    return@withContext Result.failure()
                }
                if (status.uploadComplete) {
                    repository.completeUpload(savedVideoId)
                    showPostStatus(savedVideoId, "Your video is being prepared", "The upload is complete. SephLoop is preparing your video and branded download.")
                    if (waitForProcessing(repository, savedVideoId)) {
                        showPostStatus(savedVideoId, "Your video is ready!", "Your video has finished processing and is now available on SephLoop.")
                        prefs.edit().remove(ticketKey).apply()
                        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE).let { (it as NotificationManager).cancel(UPLOAD_NOTIFICATION_ID) }
                        setProgress(Data.Builder().putInt(KEY_PROGRESS, 100).build())
                        return@withContext Result.success()
                    }
                    if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
                        prefs.edit().remove(ticketKey).apply()
                        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE).let { (it as NotificationManager).cancel(UPLOAD_NOTIFICATION_ID) }
                        return@withContext Result.failure()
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

            var lastReportedPercent = -1
            B2PresignedUploadClient().upload(
                context = applicationContext,
                uri = uri,
                signedPutUrl = ticket.uploadUrl,
                contentType = ticket.contentType,
                expectedSizeBytes = media.sizeBytes
            ) { sent, total ->
                val percent = ((sent.toDouble() / total.coerceAtLeast(1L)) * 100).toInt().coerceIn(0, 100)
                if (percent == 100 || percent >= lastReportedPercent + 2) {
                    setProgressAsync(Data.Builder().putInt(KEY_PROGRESS, percent).build())
                    setForegroundAsync(createForegroundInfo(percent))
                    lastReportedPercent = percent
                }
            }
            repository.completeUpload(ticket.videoId)
            showPostStatus(ticket.videoId, "Your video is being prepared", "The upload is complete. SephLoop is preparing your video and branded download.")
            if (waitForProcessing(repository, ticket.videoId)) {
                showPostStatus(ticket.videoId, "Your video is ready!", "Your video has finished processing and is now available on SephLoop.")
                prefs.edit().remove(ticketKey).apply()
                applicationContext.getSystemService(Context.NOTIFICATION_SERVICE).let { (it as NotificationManager).cancel(UPLOAD_NOTIFICATION_ID) }
                setProgress(Data.Builder().putInt(KEY_PROGRESS, 100).build())
                Result.success()
            } else if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
                prefs.edit().remove(ticketKey).apply()
                applicationContext.getSystemService(Context.NOTIFICATION_SERVICE).let { (it as NotificationManager).cancel(UPLOAD_NOTIFICATION_ID) }
                Result.failure()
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
                applicationContext.getSystemService(Context.NOTIFICATION_SERVICE).let {
                    (it as NotificationManager).cancel(UPLOAD_NOTIFICATION_ID)
                }
                Result.failure()
            } else {
                Result.retry()
            }
        }
    }

    private fun showPostStatus(videoId: String, title: String, message: String) {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            data = Uri.parse("sephloop://video/$videoId")
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            videoId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, "sephloop_messages")
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setOngoing(false)
            .build()
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(videoId.hashCode(), notification)
    }

    private suspend fun waitForProcessing(repository: VideoUploadRepository, videoId: String): Boolean {
        setForeground(createForegroundInfo(100, preparing = true))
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
        if (runAttemptCount >= MAX_RETRY_ATTEMPTS) Result.failure() else Result.retry()

    private fun createForegroundInfo(progress: Int = 0, preparing: Boolean = false): ForegroundInfo {
        val notification: Notification = NotificationCompat.Builder(applicationContext, "sephloop_uploads")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(if (preparing) "Preparing your video" else "Uploading your post")
            .setContentText(
                if (preparing) "Creating playback versions and your branded download."
                else if (progress > 0) "$progress% uploaded"
                else "SephLoop will keep uploading in the background."
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(if (preparing) 0 else 100, if (preparing) 0 else progress, preparing || progress <= 0)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(UPLOAD_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(UPLOAD_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val UPLOAD_NOTIFICATION_ID = 7401
        const val TAG = "sephloop_post_upload"
        const val KEY_PROGRESS = "progress"
        private const val KEY_URI = "media_uri"
        private const val KEY_CAPTION = "caption"
        private const val KEY_VISIBILITY = "visibility"
        private const val KEY_WORK_KEY = "work_key"
        private const val PREFS = "sephloop_upload_resume"
        private const val MAX_RETRY_ATTEMPTS = 7

        fun enqueue(context: Context, media: SelectedPostMedia, caption: String, visibility: String): java.util.UUID {
            val workId = java.util.UUID.randomUUID()
            val input = Data.Builder()
                .putString(KEY_URI, media.uri.toString())
                .putString(KEY_CAPTION, caption)
                .putString(KEY_VISIBILITY, visibility)
                .putString(KEY_WORK_KEY, workId.toString())
                .build()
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
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("post_upload_$workId", ExistingWorkPolicy.KEEP, request)
            return workId
        }
    }
}
