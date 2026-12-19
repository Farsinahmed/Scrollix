package com.scrollix.app.service

import android.app.Service
import android.content.Intent
import android.os.IBinder

class TrackingForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
