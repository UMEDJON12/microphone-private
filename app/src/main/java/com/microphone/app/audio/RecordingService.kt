package com.microphone.app.audio

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.microphone.app.MainActivity
import com.microphone.app.NotificationChannels
import com.microphone.app.R
import com.microphone.app.data.localizedBaseContext

/**
 * Keeps microphone capture alive safely even when the screen turns off during long poetry/story recitals.
 */
class RecordingService : Service() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(localizedBaseContext(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        NotificationChannels.ensure(this)
        val open = PendingIntent.getActivity(
            this, 10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, NotificationChannels.RECORDING)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_recording_active))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.onFailure {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        const val ACTION_START = "com.microphone.app.action.REC_START"
        const val ACTION_STOP = "com.microphone.app.action.REC_STOP"
        const val NOTIFICATION_ID = 41
    }
}
