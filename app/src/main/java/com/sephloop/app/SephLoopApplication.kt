package com.sephloop.app

import android.app.Application
import android.content.Context

class SephLoopApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        context = applicationContext
    }
    companion object { lateinit var context: Context; private set }
}
