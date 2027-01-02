package com.sephloop.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

class SephLoopApplication : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("sephloop_image_cache"))
                .maxSizePercent(0.02)
                .build()
        }
        .crossfade(180)
        .build()

    override fun onCreate() {
        super.onCreate()
        context = applicationContext
        com.sephloop.app.data.NetworkStatus.start(applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel("sephloop_messages", "Messages and activity", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "Direct messages and social activity" }
            )
            manager.createNotificationChannel(
                NotificationChannel("sephloop_uploads", "Post uploads", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Shows upload progress while your post is publishing" }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    com.sephloop.app.notifications.UploadNotifications.CHANNEL_ID,
                    "Post publishing results",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Confirms when your post is published or needs attention" }
            )
        }
    }
    companion object {
        lateinit var context: Context
            private set
    }
}
