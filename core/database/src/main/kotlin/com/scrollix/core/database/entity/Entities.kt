package com.scrollix.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.scrollix.core.model.Baseline
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.LockState
import com.scrollix.core.model.LockedInterval
import com.scrollix.core.model.ScrollSession
import com.scrollix.core.model.TrackedApp
import com.scrollix.core.model.UnlockReason
import com.scrollix.core.model.UnlockReasonType
import com.scrollix.core.model.WeeklyReport

@Entity(tableName = "tracked_app")
data class TrackedAppEntity(
    @PrimaryKey
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "label")
    val label: String,
    @ColumnInfo(name = "time_limit_min")
    val timeLimitMin: Int,
    @ColumnInfo(name = "scroll_limit")
    val scrollLimit: Int,
    @ColumnInfo(name = "enabled")
    val enabled: Boolean,
) {
    fun toModel() = TrackedApp(packageName, label, timeLimitMin, scrollLimit, enabled)

    companion object {
        fun fromModel(m: TrackedApp) =
            TrackedAppEntity(m.packageName, m.label, m.timeLimitMin, m.scrollLimit, m.enabled)
    }
}

@Entity(
    tableName = "daily_usage",
    primaryKeys = ["date", "package_name"],
    indices = [Index(value = ["date", "package_name"])],
)
data class DailyUsageEntity(
    @ColumnInfo(name = "date")
    val date: String,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "accessibility_ms")
    val accessibilityMs: Long,
    @ColumnInfo(name = "system_ms")
    val systemMs: Long?,
    @ColumnInfo(name = "a11y_ms_at_reconcile")
    val a11yMsAtReconcile: Long?,
    @ColumnInfo(name = "reconciled_at_elapsed")
    val reconciledAtElapsed: Long?,
    @ColumnInfo(name = "scroll_count")
    val scrollCount: Int,
    @ColumnInfo(name = "tracking_gap_ms")
    val trackingGapMs: Long,
) {
    fun toModel() = DailyUsage(
        date = date,
        packageName = packageName,
        accessibilityMs = accessibilityMs,
        systemMs = systemMs,
        a11yMsAtReconcile = a11yMsAtReconcile,
        reconciledAtElapsed = reconciledAtElapsed,
        scrollCount = scrollCount,
        trackingGapMs = trackingGapMs,
    )
}

@Entity(
    tableName = "scroll_session",
    indices = [Index(value = ["date", "package_name"])],
)
data class ScrollSessionEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "date")
    val date: String,
    @ColumnInfo(name = "start_ts")
    val startTs: Long,
    @ColumnInfo(name = "end_ts")
    val endTs: Long,
    @ColumnInfo(name = "scroll_count")
    val scrollCount: Int,
) {
    fun toModel() = ScrollSession(id, packageName, date, startTs, endTs, scrollCount)

    companion object {
        fun fromModel(m: ScrollSession) =
            ScrollSessionEntity(m.id, m.packageName, m.date, m.startTs, m.endTs, m.scrollCount)
    }
}

@Entity(tableName = "lock_state")
data class LockStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "unlocked_until_elapsed")
    val unlockedUntilElapsed: Long,
    @ColumnInfo(name = "boot_count")
    val bootCount: Int,
) {
    fun toModel() = LockState(packageName, unlockedUntilElapsed, bootCount)

    companion object {
        fun fromModel(m: LockState) =
            LockStateEntity(m.packageName, m.unlockedUntilElapsed, m.bootCount)
    }
}

@Entity(
    tableName = "locked_interval",
    indices = [Index(value = ["date", "package_name"])],
)
data class LockedIntervalEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "date")
    val date: String,
    @ColumnInfo(name = "start_ts")
    val startTs: Long,
    @ColumnInfo(name = "end_ts")
    val endTs: Long,
) {
    fun toModel() = LockedInterval(id, packageName, date, startTs, endTs)

    companion object {
        fun fromModel(m: LockedInterval) =
            LockedIntervalEntity(m.id, m.packageName, m.date, m.startTs, m.endTs)
    }
}

@Entity(
    tableName = "unlock_reason",
    indices = [Index(value = ["date", "package_name"])],
)
data class UnlockReasonEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "date")
    val date: String,
    @ColumnInfo(name = "reason")
    val reason: String,
    @ColumnInfo(name = "note")
    val note: String?,
    @ColumnInfo(name = "ts")
    val ts: Long,
) {
    fun toModel() = UnlockReason(
        id = id,
        packageName = packageName,
        date = date,
        reason = UnlockReasonType.valueOf(reason),
        note = note,
        ts = ts,
    )

    companion object {
        fun fromModel(m: UnlockReason) =
            UnlockReasonEntity(m.id, m.packageName, m.date, m.reason.name, m.note, m.ts)
    }
}

@Entity(tableName = "baseline")
data class BaselineEntity(
    @PrimaryKey
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "avg_daily_ms")
    val avgDailyMs: Long,
    @ColumnInfo(name = "avg_daily_scrolls")
    val avgDailyScrolls: Int,
    @ColumnInfo(name = "finalized_on")
    val finalizedOn: String,
    @ColumnInfo(name = "unavailable")
    val unavailable: Boolean,
) {
    fun toModel() = Baseline(packageName, avgDailyMs, avgDailyScrolls, finalizedOn, unavailable)

    companion object {
        fun fromModel(m: Baseline) =
            BaselineEntity(m.packageName, m.avgDailyMs, m.avgDailyScrolls, m.finalizedOn, m.unavailable)
    }
}

@Entity(tableName = "weekly_report")
data class WeeklyReportEntity(
    @PrimaryKey
    @ColumnInfo(name = "week_start")
    val weekStart: String,
    @ColumnInfo(name = "total_ms")
    val totalMs: Long,
    @ColumnInfo(name = "saved_ms")
    val savedMs: Long?,
    @ColumnInfo(name = "scrolls_avoided")
    val scrollsAvoided: Int?,
    @ColumnInfo(name = "focus_ms")
    val focusMs: Long,
    @ColumnInfo(name = "tracked_days")
    val trackedDays: Int,
    @ColumnInfo(name = "delta_total_pct")
    val deltaTotalPct: Double?,
    @ColumnInfo(name = "delta_saved_pct")
    val deltaSavedPct: Double?,
    @ColumnInfo(name = "delta_scrolls_pct")
    val deltaScrollsPct: Double?,
    @ColumnInfo(name = "delta_focus_pct")
    val deltaFocusPct: Double?,
) {
    fun toModel() = WeeklyReport(
        weekStart = weekStart,
        totalMs = totalMs,
        savedMs = savedMs,
        scrollsAvoided = scrollsAvoided,
        focusMs = focusMs,
        trackedDays = trackedDays,
        deltaTotalPct = deltaTotalPct,
        deltaSavedPct = deltaSavedPct,
        deltaScrollsPct = deltaScrollsPct,
        deltaFocusPct = deltaFocusPct,
    )

    companion object {
        fun fromModel(m: WeeklyReport) = WeeklyReportEntity(
            weekStart = m.weekStart,
            totalMs = m.totalMs,
            savedMs = m.savedMs,
            scrollsAvoided = m.scrollsAvoided,
            focusMs = m.focusMs,
            trackedDays = m.trackedDays,
            deltaTotalPct = m.deltaTotalPct,
            deltaSavedPct = m.deltaSavedPct,
            deltaScrollsPct = m.deltaScrollsPct,
            deltaFocusPct = m.deltaFocusPct,
        )
    }
}

@Entity(tableName = "flush_checkpoint")
data class FlushCheckpointEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = FlushCheckpoint.SINGLETON_ID,
    @ColumnInfo(name = "last_seen_wall_ms")
    val lastSeenWallMs: Long,
    @ColumnInfo(name = "last_seen_elapsed_ms")
    val lastSeenElapsedMs: Long,
    @ColumnInfo(name = "last_seen_date")
    val lastSeenDate: String,
    @ColumnInfo(name = "last_seen_boot_count")
    val lastSeenBootCount: Int,
    @ColumnInfo(name = "heartbeat_elapsed_ms")
    val heartbeatElapsedMs: Long,
    @ColumnInfo(name = "open_session_package")
    val openSessionPackage: String?,
    @ColumnInfo(name = "open_session_start_ts")
    val openSessionStartTs: Long,
    @ColumnInfo(name = "open_session_start_elapsed")
    val openSessionStartElapsed: Long,
    @ColumnInfo(name = "open_session_scrolls")
    val openSessionScrolls: Int,
    @ColumnInfo(name = "clock_suspect")
    val clockSuspect: Boolean,
    @ColumnInfo(name = "last_maintenance_skip_reason")
    val lastMaintenanceSkipReason: String?,
) {
    fun toModel() = FlushCheckpoint(
        id = id,
        lastSeenWallMs = lastSeenWallMs,
        lastSeenElapsedMs = lastSeenElapsedMs,
        lastSeenDate = lastSeenDate,
        lastSeenBootCount = lastSeenBootCount,
        heartbeatElapsedMs = heartbeatElapsedMs,
        openSessionPackage = openSessionPackage,
        openSessionStartTs = openSessionStartTs,
        openSessionStartElapsed = openSessionStartElapsed,
        openSessionScrolls = openSessionScrolls,
        clockSuspect = clockSuspect,
        lastMaintenanceSkipReason = lastMaintenanceSkipReason,
    )

    companion object {
        fun fromModel(m: FlushCheckpoint) = FlushCheckpointEntity(
            id = m.id,
            lastSeenWallMs = m.lastSeenWallMs,
            lastSeenElapsedMs = m.lastSeenElapsedMs,
            lastSeenDate = m.lastSeenDate,
            lastSeenBootCount = m.lastSeenBootCount,
            heartbeatElapsedMs = m.heartbeatElapsedMs,
            openSessionPackage = m.openSessionPackage,
            openSessionStartTs = m.openSessionStartTs,
            openSessionStartElapsed = m.openSessionStartElapsed,
            openSessionScrolls = m.openSessionScrolls,
            clockSuspect = m.clockSuspect,
            lastMaintenanceSkipReason = m.lastMaintenanceSkipReason,
        )
    }
}
