package com.scrollix.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.scrollix.app.service.TrackingForegroundService
import com.scrollix.app.worker.WorkScheduler
import com.scrollix.core.data.repository.MaintenanceRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var workScheduler: WorkScheduler

    @Inject
    lateinit var maintenanceRepository: MaintenanceRepository

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        workScheduler.scheduleAll(context)
        runCatching {
            context.startForegroundService(Intent(context, TrackingForegroundService::class.java))
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                maintenanceRepository.runMaintenance()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
