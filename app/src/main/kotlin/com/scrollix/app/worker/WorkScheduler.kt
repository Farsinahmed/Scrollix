package com.scrollix.app.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.core.data.repository.MaintenanceRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@HiltWorker
class DailyMaintenanceWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val maintenanceRepository: MaintenanceRepository,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        maintenanceRepository.runMaintenance(generateCurrentWeekReport = false)
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "scrollix_daily_maintenance"
    }
}

@HiltWorker
class WeeklyReportWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val maintenanceRepository: MaintenanceRepository,
    private val notificationHelper: NotificationHelper,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val result = maintenanceRepository.runMaintenance(generateCurrentWeekReport = true)
        if (result.executed) {
            notificationHelper.postWeeklyReportNotification()
        }
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "scrollix_weekly_report"
    }
}

@Singleton
class WorkScheduler @Inject constructor() {

    fun scheduleAll(context: Context, now: LocalDateTime = LocalDateTime.now()) {
        val wm = WorkManager.getInstance(context)

        val nextMaintenance = computeNextTime(now, LocalTime.of(0, 5))
        val dailyDelayMs = Duration.between(now, nextMaintenance).toMillis().coerceAtLeast(60_000L)
        val dailyRequest = PeriodicWorkRequestBuilder<DailyMaintenanceWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(dailyDelayMs, TimeUnit.MILLISECONDS)
            .build()
        wm.enqueueUniquePeriodicWork(
            DailyMaintenanceWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            dailyRequest,
        )

        val nextSunday20 = computeNextSunday2000(now)
        val weeklyDelayMs = Duration.between(now, nextSunday20).toMillis().coerceAtLeast(60_000L)
        val weeklyRequest = PeriodicWorkRequestBuilder<WeeklyReportWorker>(7, TimeUnit.DAYS)
            .setInitialDelay(weeklyDelayMs, TimeUnit.MILLISECONDS)
            .build()
        wm.enqueueUniquePeriodicWork(
            WeeklyReportWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            weeklyRequest,
        )
    }

    companion object {
        fun computeNextTime(now: LocalDateTime, targetTime: LocalTime): LocalDateTime {
            val todayTarget = now.toLocalDate().atTime(targetTime)
            return if (now < todayTarget) todayTarget else todayTarget.plusDays(1)
        }

        fun computeNextSunday2000(now: LocalDateTime): LocalDateTime {
            val sunday = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
            val sundayTarget = sunday.atTime(20, 0)
            return if (now < sundayTarget) sundayTarget else sundayTarget.plusWeeks(1)
        }
    }
}
