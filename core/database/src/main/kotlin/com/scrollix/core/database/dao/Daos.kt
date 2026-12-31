package com.scrollix.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.scrollix.core.database.entity.BaselineEntity
import com.scrollix.core.database.entity.DailyUsageEntity
import com.scrollix.core.database.entity.FlushCheckpointEntity
import com.scrollix.core.database.entity.LockStateEntity
import com.scrollix.core.database.entity.LockedIntervalEntity
import com.scrollix.core.database.entity.ScrollSessionEntity
import com.scrollix.core.database.entity.TrackedAppEntity
import com.scrollix.core.database.entity.UnlockReasonEntity
import com.scrollix.core.database.entity.WeeklyReportEntity
import com.scrollix.core.model.FlushCheckpoint
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackedAppDao {
    @Query("SELECT * FROM tracked_app")
    fun observeAll(): Flow<List<TrackedAppEntity>>

    @Query("SELECT * FROM tracked_app")
    suspend fun getAll(): List<TrackedAppEntity>

    @Query("SELECT * FROM tracked_app WHERE package_name = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): TrackedAppEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(apps: List<TrackedAppEntity>)

    @Upsert
    suspend fun upsert(app: TrackedAppEntity)

    @Query("UPDATE tracked_app SET time_limit_min = :timeLimitMin, scroll_limit = :scrollLimit WHERE package_name = :packageName")
    suspend fun updateLimits(packageName: String, timeLimitMin: Int, scrollLimit: Int)

    @Query("UPDATE tracked_app SET enabled = :enabled WHERE package_name = :packageName")
    suspend fun setEnabled(packageName: String, enabled: Boolean)

    @Query("DELETE FROM tracked_app WHERE package_name = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("DELETE FROM tracked_app")
    suspend fun deleteAll()
}

@Dao
interface DailyUsageDao {
    @Query("SELECT * FROM daily_usage WHERE date = :date")
    fun observeByDate(date: String): Flow<List<DailyUsageEntity>>

    @Query("SELECT * FROM daily_usage WHERE date = :date")
    suspend fun getByDate(date: String): List<DailyUsageEntity>

    @Query("SELECT * FROM daily_usage WHERE date BETWEEN :startDate AND :endDate")
    suspend fun getByDateRange(startDate: String, endDate: String): List<DailyUsageEntity>

    @Query("SELECT * FROM daily_usage WHERE date = :date AND package_name = :packageName LIMIT 1")
    suspend fun getOne(date: String, packageName: String): DailyUsageEntity?

    @Query("SELECT * FROM daily_usage ORDER BY date ASC, package_name ASC")
    suspend fun getAll(): List<DailyUsageEntity>

    @Query("SELECT DISTINCT date FROM daily_usage WHERE date BETWEEN :startDate AND :endDate")
    suspend fun getDistinctDatesInRange(startDate: String, endDate: String): List<String>

    @Query(
        """
        INSERT OR IGNORE INTO daily_usage(
            date, package_name, accessibility_ms, system_ms, a11y_ms_at_reconcile, reconciled_at_elapsed, scroll_count, tracking_gap_ms
        ) VALUES (:date, :packageName, 0, NULL, NULL, NULL, 0, 0)
        """,
    )
    suspend fun insertEmptyIfMissing(date: String, packageName: String)

    @Query(
        """
        UPDATE daily_usage
        SET accessibility_ms = accessibility_ms + :deltaA11yMs,
            scroll_count = scroll_count + :deltaScrolls,
            tracking_gap_ms = tracking_gap_ms + :deltaGapMs
        WHERE date = :date AND package_name = :packageName
        """,
    )
    suspend fun incrementAccessibilityColumns(
        date: String,
        packageName: String,
        deltaA11yMs: Long,
        deltaScrolls: Int,
        deltaGapMs: Long,
    )

    @Transaction
    suspend fun addAccessibilityFlush(
        date: String,
        packageName: String,
        deltaA11yMs: Long,
        deltaScrolls: Int,
        deltaGapMs: Long,
    ) {
        insertEmptyIfMissing(date, packageName)
        incrementAccessibilityColumns(date, packageName, deltaA11yMs, deltaScrolls, deltaGapMs)
    }

    @Query("SELECT accessibility_ms FROM daily_usage WHERE date = :date AND package_name = :packageName")
    suspend fun getAccessibilityMs(date: String, packageName: String): Long?

    @Query(
        """
        UPDATE daily_usage
        SET system_ms = :systemMs,
            a11y_ms_at_reconcile = :a11ySnapshot,
            reconciled_at_elapsed = :reconciledAtElapsed
        WHERE date = :date AND package_name = :packageName
        """,
    )
    suspend fun updateSystemColumns(
        date: String,
        packageName: String,
        systemMs: Long,
        a11ySnapshot: Long,
        reconciledAtElapsed: Long,
    )

    @Transaction
    suspend fun applySystemReconciliation(
        date: String,
        packageName: String,
        systemMs: Long,
        reconciledAtElapsed: Long,
    ) {
        insertEmptyIfMissing(date, packageName)
        val snapshot = getAccessibilityMs(date, packageName) ?: 0L
        updateSystemColumns(date, packageName, systemMs, snapshot, reconciledAtElapsed)
    }

    @Query(
        """
        UPDATE daily_usage
        SET system_ms = NULL,
            a11y_ms_at_reconcile = NULL,
            reconciled_at_elapsed = NULL
        WHERE date = :date AND package_name = :packageName
        """,
    )
    suspend fun clearSystemReconciliationForPackage(date: String, packageName: String)

    @Query(
        """
        UPDATE daily_usage
        SET system_ms = NULL,
            a11y_ms_at_reconcile = NULL,
            reconciled_at_elapsed = NULL
        """,
    )
    suspend fun clearAllSystemReconciliation()

    @Query("DELETE FROM daily_usage WHERE date = :date")
    suspend fun deleteByDate(date: String): Int

    @Query("DELETE FROM daily_usage WHERE date <= :cutoffDate")
    suspend fun deleteOlderOrEqual(cutoffDate: String): Int

    @Query("DELETE FROM daily_usage")
    suspend fun deleteAll()
}

@Dao
interface ScrollSessionDao {
    @Insert
    suspend fun insert(session: ScrollSessionEntity): Long

    @Insert
    suspend fun insertAll(sessions: List<ScrollSessionEntity>)

    @Query("SELECT * FROM scroll_session WHERE date = :date ORDER BY start_ts ASC")
    suspend fun getByDate(date: String): List<ScrollSessionEntity>

    @Query("SELECT * FROM scroll_session WHERE date BETWEEN :startDate AND :endDate ORDER BY start_ts ASC")
    suspend fun getByDateRange(startDate: String, endDate: String): List<ScrollSessionEntity>

    @Query("SELECT * FROM scroll_session ORDER BY start_ts ASC")
    suspend fun getAll(): List<ScrollSessionEntity>

    @Query("DELETE FROM scroll_session WHERE date <= :cutoffDate")
    suspend fun deleteOlderOrEqual(cutoffDate: String): Int

    @Query("DELETE FROM scroll_session")
    suspend fun deleteAll()
}

@Dao
interface LockStateDao {
    @Query("SELECT * FROM lock_state")
    fun observeAll(): Flow<List<LockStateEntity>>

    @Query("SELECT * FROM lock_state")
    suspend fun getAll(): List<LockStateEntity>

    @Query("SELECT * FROM lock_state WHERE package_name = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): LockStateEntity?

    @Upsert
    suspend fun upsert(lockState: LockStateEntity)

    @Query("DELETE FROM lock_state WHERE package_name = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("DELETE FROM lock_state")
    suspend fun deleteAll()
}

@Dao
interface LockedIntervalDao {
    @Insert
    suspend fun insert(interval: LockedIntervalEntity): Long

    @Insert
    suspend fun insertAll(intervals: List<LockedIntervalEntity>)

    @Query("SELECT * FROM locked_interval WHERE date BETWEEN :startDate AND :endDate ORDER BY start_ts ASC")
    suspend fun getByDateRange(startDate: String, endDate: String): List<LockedIntervalEntity>

    @Query("SELECT * FROM locked_interval ORDER BY start_ts ASC")
    suspend fun getAll(): List<LockedIntervalEntity>

    @Query("SELECT * FROM locked_interval WHERE end_ts = 0")
    suspend fun getOpenIntervals(): List<LockedIntervalEntity>

    @Query("UPDATE locked_interval SET end_ts = :endTs WHERE id = :id")
    suspend fun closeInterval(id: Long, endTs: Long)

    @Query("DELETE FROM locked_interval WHERE end_ts = 0")
    suspend fun deleteOpenIntervals(): Int

    @Query("DELETE FROM locked_interval WHERE date <= :cutoffDate")
    suspend fun deleteOlderOrEqual(cutoffDate: String): Int

    @Query("DELETE FROM locked_interval")
    suspend fun deleteAll()
}

@Dao
interface UnlockReasonDao {
    @Insert
    suspend fun insert(reason: UnlockReasonEntity): Long

    @Query("SELECT * FROM unlock_reason WHERE date = :date ORDER BY ts DESC")
    suspend fun getByDate(date: String): List<UnlockReasonEntity>

    @Query("SELECT * FROM unlock_reason ORDER BY ts DESC")
    suspend fun getAll(): List<UnlockReasonEntity>

    @Query("DELETE FROM unlock_reason WHERE date <= :cutoffDate")
    suspend fun deleteOlderOrEqual(cutoffDate: String): Int

    @Query("DELETE FROM unlock_reason")
    suspend fun deleteAll()
}

@Dao
interface BaselineDao {
    @Query("SELECT * FROM baseline")
    fun observeAll(): Flow<List<BaselineEntity>>

    @Query("SELECT * FROM baseline")
    suspend fun getAll(): List<BaselineEntity>

    @Query("SELECT * FROM baseline WHERE package_name = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): BaselineEntity?

    @Upsert
    suspend fun upsertAll(baselines: List<BaselineEntity>)

    @Query("DELETE FROM baseline")
    suspend fun deleteAll()
}

@Dao
interface WeeklyReportDao {
    @Query("SELECT * FROM weekly_report ORDER BY week_start DESC LIMIT 2")
    fun observeLatestTwo(): Flow<List<WeeklyReportEntity>>

    @Query("SELECT * FROM weekly_report ORDER BY week_start DESC LIMIT 2")
    suspend fun getLatestTwo(): List<WeeklyReportEntity>

    @Query("SELECT * FROM weekly_report WHERE week_start = :weekStart LIMIT 1")
    suspend fun getByWeekStart(weekStart: String): WeeklyReportEntity?

    @Query("SELECT * FROM weekly_report ORDER BY week_start DESC")
    suspend fun getAll(): List<WeeklyReportEntity>

    @Upsert
    suspend fun upsert(report: WeeklyReportEntity)

    @Query("DELETE FROM weekly_report WHERE week_start NOT IN (SELECT week_start FROM weekly_report ORDER BY week_start DESC LIMIT 2)")
    suspend fun trimToLatestTwo(): Int

    @Query("DELETE FROM weekly_report")
    suspend fun deleteAll()
}

@Dao
interface FlushCheckpointDao {
    @Query("SELECT * FROM flush_checkpoint WHERE id = ${FlushCheckpoint.SINGLETON_ID} LIMIT 1")
    fun observe(): Flow<FlushCheckpointEntity?>

    @Query("SELECT * FROM flush_checkpoint WHERE id = ${FlushCheckpoint.SINGLETON_ID} LIMIT 1")
    suspend fun get(): FlushCheckpointEntity?

    @Upsert
    suspend fun upsert(checkpoint: FlushCheckpointEntity)

    @Query("UPDATE flush_checkpoint SET last_maintenance_skip_reason = :reason WHERE id = ${FlushCheckpoint.SINGLETON_ID}")
    suspend fun updateMaintenanceSkipReason(reason: String?)

    @Query("DELETE FROM flush_checkpoint")
    suspend fun deleteAll()
}
