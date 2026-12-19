package com.scrollix.app.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.core.data.repository.MaintenanceRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Optional best-effort keep-alive foreground service (specialUse).
 * TrackingEngine continues functioning even if Android 14 denies background start.
 */
@AndroidEntryPoint
class TrackingForegroundService : Service() {

    @Inject
    lateinit var notificationHelper: NotificationHelper

    @Inject
    lateinit var maintenanceRepository: MaintenanceRepository

    @Inject
    lateinit var trackingEngine: TrackingEngine

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // AGP 8.7.2 Lint ForegroundServiceType detector does not recognize "specialUse" declared in AndroidManifest.xml.
    @SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SNOOZE_BREAK) {
            trackingEngine.snoozeBreakReminder(snoozeMin = 10)
            return START_STICKY
        }

        val notification = notificationHelper.buildServiceNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NotificationHelper.ID_SERVICE, notification, fgsType)

        serviceScope.launch {
            runCatching { maintenanceRepository.runMaintenance() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_SNOOZE_BREAK = "com.scrollix.action.SNOOZE_BREAK"
    }
}
