package com.sephloop.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

class SephLoopApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        com.sephloop.app.data.NetworkStatus.start(applicationContext)
        context = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel("sephloop_messages", "Messages and activity", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "Direct messages and social activity" }
            )
        }
    }
    companion object {
        lateinit var context: Context
            private set
    }
}
