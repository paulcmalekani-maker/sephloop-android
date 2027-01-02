package com.sephloop.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver as AndroidBroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.sephloop.app.MainActivity
import com.sephloop.app.upload.PostUploadWorker

object UploadNotifications {
    const val CHANNEL_ID = "sephloop_upload_results"
    private const val SUCCESS_ID = 7402
    private const val FAILURE_ID = 7403
    private const val PREFS = "sephloop_upload_notifications"

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun showPublished(context: Context, videoId: String) {
        if (!canPost(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("last_published_post", null) == videoId) return
        prefs.edit().putString("last_published_video", videoId).apply()

        val openApp = PendingIntent.getActivity(
            context,
            SUCCESS_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("Your post has been published")
            .setContentText("Your post is now live on SephLoop.")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(SUCCESS_ID, notification) }
    }

    fun showFailed(context: Context, workId: String) {
        if (!canPost(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("last_failed_work", null) == workId) return
        prefs.edit().putString("last_failed_work", workId).apply()

        val retryIntent = Intent(context, RetryUploadReceiver::class.java)
            .setAction(RetryUploadReceiver.ACTION_RETRY)
            .putExtra(RetryUploadReceiver.EXTRA_WORK_ID, workId)
        val retryPendingIntent = PendingIntent.getBroadcast(
            context,
            workId.hashCode(),
            retryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openApp = PendingIntent.getActivity(
            context,
            FAILURE_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("Your post could not be published")
            .setContentText("Check your connection and try again.")
            .setContentIntent(openApp)
            .addAction(android.R.drawable.stat_notify_sync, "Retry", retryPendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(FAILURE_ID, notification) }
    }
}

class RetryUploadReceiver : AndroidBroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_RETRY) return
        val workId = intent.getStringExtra(EXTRA_WORK_ID) ?: return
        val retryId = PostUploadWorker.retry(context, workId)
        if (retryId != null) {
            NotificationManagerCompat.from(context).cancel(7403)
        }
    }

    companion object {
        const val ACTION_RETRY = "com.sephloop.app.action.RETRY_UPLOAD"
        const val EXTRA_WORK_ID = "failed_work_id"
    }
}
