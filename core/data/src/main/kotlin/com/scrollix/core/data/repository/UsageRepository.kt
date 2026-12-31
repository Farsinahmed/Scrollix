package com.scrollix.core.data.repository

import androidx.room.withTransaction
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.database.entity.FlushCheckpointEntity
import com.scrollix.core.database.entity.ScrollSessionEntity
import com.scrollix.core.database.entity.TrackedAppEntity
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.ScrollSession
import com.scrollix.core.model.TrackedApp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class PendingFlushUsage(
    val date: String,
    val packageName: String,
    val deltaA11yMs: Long,
    val deltaScrolls: Int,
    val deltaGapMs: Long = 0L,
)

@Singleton
class UsageRepository @Inject constructor(
    private val database: ScrollixDatabase,
) {
    private val trackedAppDao = database.trackedAppDao()
    private val dailyUsageDao = database.dailyUsageDao()
    private val scrollSessionDao = database.scrollSessionDao()
    private val checkpointDao = database.flushCheckpointDao()

    fun observeTrackedApps(): Flow<List<TrackedApp>> =
        trackedAppDao.observeAll().map { entities ->
            val priority = AppCatalog.orderedApps.associate { it.packageName to it.priority }
            entities.map { it.toModel() }.sortedWith(
                compareBy<TrackedApp> { priority[it.packageName] ?: Int.MAX_VALUE }
                    .thenBy { it.label.lowercase() },
            )
        }

    suspend fun getTrackedApps(): List<TrackedApp> {
        val priority = AppCatalog.orderedApps.associate { it.packageName to it.priority }
        return trackedAppDao.getAll()
            .map { it.toModel() }
            .sortedWith(
                compareBy<TrackedApp> { priority[it.packageName] ?: Int.MAX_VALUE }
                    .thenBy { it.label.lowercase() },
            )
    }

    suspend fun seedTrackedAppsIfNeeded() {
        val defaults = AppCatalog.orderedApps.map { cfg ->
            TrackedAppEntity(
                packageName = cfg.packageName,
                label = cfg.displayName,
                timeLimitMin = cfg.defaultTimeLimitMin,
                scrollLimit = cfg.defaultScrollLimit,
                enabled = true,
            )
        }
        trackedAppDao.insertIfAbsent(defaults)
    }

    suspend fun updateLimits(packageName: String, timeLimitMin: Int, scrollLimit: Int) {
        trackedAppDao.updateLimits(packageName, timeLimitMin.coerceAtLeast(0), scrollLimit.coerceAtLeast(0))
    }

    suspend fun addOrUpdateTrackedApp(app: TrackedApp) {
        trackedAppDao.upsert(
            TrackedAppEntity.fromModel(
                app.copy(
                    timeLimitMin = app.timeLimitMin.coerceAtLeast(0),
                    scrollLimit = app.scrollLimit.coerceAtLeast(0),
                ),
            ),
        )
    }

    suspend fun removeCustomApp(packageName: String) {
        if (AppCatalog.isSupported(packageName)) return
        database.withTransaction {
            trackedAppDao.deleteByPackage(packageName)
            database.lockStateDao().deleteByPackage(packageName)
        }
    }

    suspend fun setAppEnabled(packageName: String, enabled: Boolean) {
        trackedAppDao.setEnabled(packageName, enabled)
    }

    fun observeUsageForDate(date: String): Flow<List<DailyUsage>> =
        dailyUsageDao.observeByDate(date).map { list -> list.map { it.toModel() } }

    suspend fun getUsageForDate(date: String): List<DailyUsage> =
        dailyUsageDao.getByDate(date).map { it.toModel() }

    suspend fun getUsageRange(startDate: String, endDate: String): List<DailyUsage> =
        dailyUsageDao.getByDateRange(startDate, endDate).map { it.toModel() }

    suspend fun getAllUsage(): List<DailyUsage> =
        dailyUsageDao.getAll().map { it.toModel() }

    fun observeCheckpoint(): Flow<FlushCheckpoint?> =
        checkpointDao.observe().map { it?.toModel() }

    suspend fun getCheckpoint(): FlushCheckpoint? =
        checkpointDao.get()?.toModel()

    suspend fun upsertCheckpoint(checkpoint: FlushCheckpoint) {
        checkpointDao.upsert(FlushCheckpointEntity.fromModel(checkpoint))
    }

    /**
     * Single Room transaction writing usage increments, closed scroll sessions, and checkpoint atomically.
     */
    suspend fun flushAtomic(
        usages: List<PendingFlushUsage>,
        closedSessions: List<ScrollSession>,
        checkpoint: FlushCheckpoint,
        preCommitHook: (() -> Unit)? = null,
    ) {
        database.withTransaction {
            usages.forEach { item ->
                if (item.deltaA11yMs != 0L || item.deltaScrolls != 0 || item.deltaGapMs != 0L) {
                    dailyUsageDao.addAccessibilityFlush(
                        date = item.date,
                        packageName = item.packageName,
                        deltaA11yMs = item.deltaA11yMs,
                        deltaScrolls = item.deltaScrolls,
                        deltaGapMs = item.deltaGapMs,
                    )
                }
            }
            if (closedSessions.isNotEmpty()) {
                scrollSessionDao.insertAll(closedSessions.map { ScrollSessionEntity.fromModel(it) })
            }
            checkpointDao.upsert(FlushCheckpointEntity.fromModel(checkpoint))
            preCommitHook?.invoke()
        }
    }

    /**
     * Separate transaction touching only system_ms, a11y_ms_at_reconcile, and reconciled_at_elapsed.
     * Clears stale system_ms for tracked packages that now report zero foreground time for [date].
     */
    suspend fun applySystemReconciliation(
        date: String,
        systemMsByPackage: Map<String, Long>,
        reconciledAtElapsed: Long,
        clearAbsentPackages: Boolean = false,
        trackedPackageNames: Collection<String> = AppCatalog.supportedPackages,
    ) {
        database.withTransaction {
            systemMsByPackage.forEach { (pkg, sysMs) ->
                if (sysMs > 0L) {
                    dailyUsageDao.applySystemReconciliation(
                        date = date,
                        packageName = pkg,
                        systemMs = sysMs,
                        reconciledAtElapsed = reconciledAtElapsed,
                    )
                } else if (clearAbsentPackages) {
                    dailyUsageDao.clearSystemReconciliationForPackage(date, pkg)
                }
            }
            if (clearAbsentPackages) {
                trackedPackageNames.forEach { pkg ->
                    if ((systemMsByPackage[pkg] ?: 0L) <= 0L) {
                        dailyUsageDao.clearSystemReconciliationForPackage(date, pkg)
                    }
                }
            }
        }
    }

    /**
     * Clears previously poisoned reconciler totals across stored rows and resets [todayDate] usage & lock state.
     */
    suspend fun clearWronglyStoredTotals(todayDate: String) {
        database.withTransaction {
            dailyUsageDao.clearAllSystemReconciliation()
            dailyUsageDao.deleteByDate(todayDate)
            database.lockStateDao().deleteAll()
            database.lockedIntervalDao().deleteOpenIntervals()
        }
    }
}
