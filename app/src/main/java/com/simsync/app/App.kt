package com.simsync.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.simsync.app.core.Store

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SimSync", NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        const val CHANNEL_ID = "simsync_sync"
    }
}
