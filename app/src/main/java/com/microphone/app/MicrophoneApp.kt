package com.microphone.app

import android.app.Application
import com.microphone.app.updates.UpdateScheduler
import com.microphone.app.updates.Updates

class MicrophoneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensure(this)
        Updates.initialize(this)
        UpdateScheduler.schedule(this)
    }
}
