package com.microphone.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

object NotificationChannels {
    const val RECORDING = "recording"
    const val EXPORT = "export"
    const val UPDATES = "updates"

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(RECORDING, context.getString(R.string.chan_recording), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(EXPORT, context.getString(R.string.chan_export), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(UPDATES, context.getString(R.string.chan_updates), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
    }
}
