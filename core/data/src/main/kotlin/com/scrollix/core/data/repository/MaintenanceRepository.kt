package com.scrollix.core.data.repository

import androidx.room.withTransaction
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.domain.BaselineCalculator
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.CalibrationClassifier
import com.scrollix.core.domain.CleanupPlan
import com.scrollix.core.domain.ClockGuard
import com.scrollix.core.domain.ClockGuardState
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.RetentionCleanupPlanner
import com.scrollix.core.domain.WallClock
import com.scrollix.core.domain.WeeklyReportCalculator
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.WeeklyReport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

data class MaintenanceResult(
    val executed: Boolean,
    val skippedReason: String? = null,
    val deletedCutoffDate: String? = null,
    val generatedWeekStarts: List<String> = emptyList(),
    val finalizedBaselines: Boolean = false,
)

@Singleton
class MaintenanceRepository @Inject constructor(
    private val database: ScrollixDatabase,
    private val settingsDataStore: SettingsDataStore,
    private val usageRepository: UsageRepository,
    private val lockRepository: LockRepository,
    private val baselineRepository: BaselineRepository,
    private val reportRepository: ReportRepository,
    private val wallClock: WallClock,
    private val elapsedClock: ElapsedClock,
    private val bootInfo: BootInfo,
) {
    private val mutex = Mutex()

    suspend fun runMaintenance(generateCurrentWeekReport: Boolean = false): MaintenanceResult =
        mutex.withLock {
            val nowWall = wallClock.nowMs()
            val zone = wallClock.zone()
            settingsDataStore.ensureInstallInitialized(nowWall, zone)
            if (settingsDataStore.consumeDefaultAppsSeedNeeded()) {
                usageRepository.seedTrackedAppsIfNeeded()
            }

            val settings = settingsDataStore.current()
            val checkpoint = usageRepository.getCheckpoint()
            val clockGuard = ClockGuard(wallClock, elapsedClock, bootInfo)
            val prevState = checkpoint?.let {
                ClockGuardState(
                    lastSeenWallMs = it.lastSeenWallMs,
                    lastSeenElapsedMs = it.lastSeenElapsedMs,
                    lastSeenDate = it.lastSeenDate,
                    lastSeenBootCount = it.lastSeenBootCount,
                    status = if (it.clockSuspect) ClockStatus.CLOCK_SUSPECT else ClockStatus.NORMAL,
                    maintenanceSkipReason = it.lastMaintenanceSkipReason,
                )
            }
            val clockEval = clockGuard.evaluate(prevState)
            if (!clockEval.canRunMaintenance) {
                database.flushCheckpointDao().updateMaintenanceSkipReason(clockEval.skipReason)
                return@withLock MaintenanceResult(
                    executed = false,
                    skippedReason = clockEval.skipReason,
                )
            }

            val effectiveDate = clockEval.effectiveDate
            val apps = usageRepository.getTrackedApps()
            val existingReports = reportRepository.getAll()
            val existingWeekStarts = existingReports.map { it.weekStart }.toMutableSet()
            val generatedWeeks = mutableListOf<String>()

            // 1. Check missed Sunday 20:00 report BEFORE retention cleanup.
            val missedWeek = WeeklyReportCalculator.findMissedPreviousWeekStart(
                effectiveDate = effectiveDate,
                installDateKey = settings.installDateKey,
                existingWeekStarts = existingWeekStarts,
            )
            if (missedWeek != null) {
                buildAndSaveReport(
                    weekStart = missedWeek,
                    effectiveDate = effectiveDate,
                    settings = settings,
                    apps = apps,
                    openIntervalClipTs = null,
                    zone = zone,
                )
                existingWeekStarts.add(missedWeek)
                generatedWeeks.add(missedWeek)
            }

            // 2. Generate current week's report when explicitly requested (Sunday 20:00 or on-demand view).
            if (generateCurrentWeekReport) {
                val currentWeekStart = DateKeyUtils.weekStartMonday(effectiveDate)
                buildAndSaveReport(
                    weekStart = currentWeekStart,
                    effectiveDate = effectiveDate,
                    settings = settings,
                    apps = apps,
                    openIntervalClipTs = nowWall,
                    zone = zone,
                )
                existingWeekStarts.add(currentWeekStart)
                generatedWeeks.add(currentWeekStart)
            }

            // 3. Baseline finalization check BEFORE retention cleanup.
            var baselines = baselineRepository.getBaselines()
            var finalizedNow = false
            if (baselines.isEmpty() && settings.installDateKey.isNotBlank()) {
                val baselineUsages = usageRepository.getUsageRange(
                    settings.installDateKey,
                    effectiveDate,
                )
                val computed = BaselineCalculator.finalizeNormal(
                    effectiveDate = effectiveDate,
                    installDateKey = settings.installDateKey,
                    installTimestampMs = settings.installTimestampMs,
                    usages = baselineUsages,
                    zoneId = zone,
                    packageNames = apps.map { it.packageName }.ifEmpty { AppCatalog.orderedApps.map { it.packageName } },
                )
                if (computed.isNotEmpty()) {
                    baselineRepository.saveBaselines(computed)
                    baselines = computed
                    finalizedNow = true
                }
            }

            // 4. Rolling 7-day retention cleanup with baseline and report guards.
            val plan = RetentionCleanupPlanner.plan(
                effectiveDate = effectiveDate,
                lastSeenDate = clockEval.updatedState.lastSeenDate,
                clockStatus = clockEval.status,
                installDateKey = settings.installDateKey,
                installTimestampMs = settings.installTimestampMs,
                skipObserve = settings.skipObserveBaseline,
                baselinesFinalized = baselines.isNotEmpty(),
                existingReportWeekStarts = existingWeekStarts,
                zoneId = zone,
            )

            var deletedCutoff: String? = null
            when (plan) {
                is CleanupPlan.DeleteOlderOrEqual -> {
                    database.withTransaction {
                        database.dailyUsageDao().deleteOlderOrEqual(plan.cutoffDate)
                        database.scrollSessionDao().deleteOlderOrEqual(plan.cutoffDate)
                        database.lockedIntervalDao().deleteOlderOrEqual(plan.cutoffDate)
                        database.unlockReasonDao().deleteOlderOrEqual(plan.cutoffDate)
                        database.flushCheckpointDao().updateMaintenanceSkipReason(null)
                    }
                    deletedCutoff = plan.cutoffDate
                }
                is CleanupPlan.Skip -> {
                    database.flushCheckpointDao().updateMaintenanceSkipReason(plan.reason)
                }
            }

            MaintenanceResult(
                executed = true,
                deletedCutoffDate = deletedCutoff,
                generatedWeekStarts = generatedWeeks,
                finalizedBaselines = finalizedNow,
            )
        }

    suspend fun getOrGenerateCurrentWeekReport(): WeeklyReport = mutex.withLock {
        val nowWall = wallClock.nowMs()
        val zone = wallClock.zone()
        val settings = settingsDataStore.current()
        val checkpoint = usageRepository.getCheckpoint()
        val clockGuard = ClockGuard(wallClock, elapsedClock, bootInfo)
        val prevState = checkpoint?.let {
            ClockGuardState(
                lastSeenWallMs = it.lastSeenWallMs,
                lastSeenElapsedMs = it.lastSeenElapsedMs,
                lastSeenDate = it.lastSeenDate,
                lastSeenBootCount = it.lastSeenBootCount,
                status = if (it.clockSuspect) ClockStatus.CLOCK_SUSPECT else ClockStatus.NORMAL,
            )
        }
        val effectiveDate = clockGuard.evaluate(prevState).effectiveDate
        val currentWeekStart = DateKeyUtils.weekStartMonday(effectiveDate)
        val apps = usageRepository.getTrackedApps()
        return@withLock buildAndSaveReport(
            weekStart = currentWeekStart,
            effectiveDate = effectiveDate,
            settings = settings,
            apps = apps,
            openIntervalClipTs = nowWall,
            zone = zone,
        )
    }

    suspend fun startEnforcingNow(): List<com.scrollix.core.model.Baseline> = mutex.withLock {
        val nowWall = wallClock.nowMs()
        val zone = wallClock.zone()
        settingsDataStore.ensureInstallInitialized(nowWall, zone)
        val settings = settingsDataStore.current()
        val checkpoint = usageRepository.getCheckpoint()
        val effectiveDate = checkpoint?.lastSeenDate ?: DateKeyUtils.dateKeyFromEpochMillis(nowWall, zone)

        settingsDataStore.setSkipObserveBaseline(true)
        val existing = baselineRepository.getBaselines()
        if (existing.isNotEmpty()) return@withLock existing

        val usages = if (settings.installDateKey.isNotBlank()) {
            usageRepository.getUsageRange(settings.installDateKey, effectiveDate)
        } else {
            emptyList()
        }
        val apps = usageRepository.getTrackedApps()
        val computed = BaselineCalculator.finalizeEarlySkip(
            effectiveDate = effectiveDate,
            installDateKey = settings.installDateKey.ifBlank { effectiveDate },
            installTimestampMs = settings.installTimestampMs.takeIf { it > 0L } ?: nowWall,
            usages = usages,
            zoneId = zone,
            packageNames = apps.map { it.packageName }.ifEmpty { AppCatalog.orderedApps.map { it.packageName } },
        )
        baselineRepository.saveBaselines(computed)
        return@withLock computed
    }

    suspend fun deleteAllData() = mutex.withLock {
        database.withTransaction {
            database.dailyUsageDao().deleteAll()
            database.scrollSessionDao().deleteAll()
            database.lockStateDao().deleteAll()
            database.lockedIntervalDao().deleteAll()
            database.unlockReasonDao().deleteAll()
            database.baselineDao().deleteAll()
            database.weeklyReportDao().deleteAll()
            database.flushCheckpointDao().deleteAll()
        }
        settingsDataStore.clearAllUserStatsPreferences()
        if (settingsDataStore.consumeDefaultAppsSeedNeeded()) {
            usageRepository.seedTrackedAppsIfNeeded()
        }
    }

    private suspend fun buildAndSaveReport(
        weekStart: String,
        effectiveDate: String,
        settings: com.scrollix.core.model.AppSettings,
        apps: List<com.scrollix.core.model.TrackedApp>,
        openIntervalClipTs: Long?,
        zone: java.time.ZoneId,
    ): WeeklyReport {
        val weekEnd = DateKeyUtils.weekEndSunday(weekStart)
        val usages = usageRepository.getUsageRange(weekStart, weekEnd)
        val intervals = lockRepository.getIntervalsInRange(weekStart, weekEnd)
        val baselines = baselineRepository.getBaselines()
        val prevWeekStart = DateKeyUtils.minusDays(weekStart, 7)
        val previousReport = reportRepository.getByWeekStart(prevWeekStart)

        val observeOnly = BaselineCalculator.isObserveOnly(
            effectiveDate = effectiveDate,
            installDateKey = settings.installDateKey,
            installTimestampMs = settings.installTimestampMs,
            skipObserve = settings.skipObserveBaseline,
            zoneId = zone,
        )

        val effectiveModes = apps.associate { app ->
            if (app.scrollLimit <= 0) {
                app.packageName to CountingMode.TIME_ONLY
            } else {
                val appDefault = AppCatalog.findByPackage(app.packageName)?.defaultReliability ?: ScrollReliability.GOOD
                val rel = settings.perAppReliability[app.packageName] ?: appDefault
                val cfgMode = settings.perAppCountingMode[app.packageName] ?: CountingMode.AUTO
                app.packageName to CalibrationClassifier.resolveCountingMode(cfgMode, rel)
            }
        }

        val report = WeeklyReportCalculator.generateReport(
            weekStart = weekStart,
            effectiveDate = effectiveDate,
            installDateKey = settings.installDateKey,
            apps = apps,
            dailyUsages = usages,
            lockedIntervals = intervals,
            baselines = baselines,
            previousReport = previousReport,
            effectiveCountingModes = effectiveModes,
            observeOnly = observeOnly,
            openIntervalClipTs = openIntervalClipTs,
            zoneId = zone,
        )
        reportRepository.saveAndTrim(report)
        return report
    }
}
