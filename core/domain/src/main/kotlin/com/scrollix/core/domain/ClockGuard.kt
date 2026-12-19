package com.scrollix.core.domain

import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.DateKeyUtils
import kotlin.math.abs

data class ClockGuardState(
    val lastSeenWallMs: Long,
    val lastSeenElapsedMs: Long,
    val lastSeenDate: String,
    val lastSeenBootCount: Int,
    val status: ClockStatus,
    val maintenanceSkipReason: String? = null,
)

data class ClockEvaluation(
    val effectiveDate: String,
    val status: ClockStatus,
    val canRunMaintenance: Boolean,
    val skipReason: String?,
    val updatedState: ClockGuardState,
)

/**
 * Protects date keys and maintenance against backwards/forwards clock tampering while allowing normal travel.
 */
class ClockGuard(
    private val wallClock: WallClock,
    private val elapsedClock: ElapsedClock,
    private val bootInfo: BootInfo,
) {
    fun evaluate(previous: ClockGuardState?): ClockEvaluation {
        val nowWall = wallClock.nowMs()
        val nowElapsed = elapsedClock.nowMs()
        val zone = wallClock.zone()
        val boot = bootInfo.bootCount()

        if (previous == null) {
            val initialDate = DateKeyUtils.dateKeyFromEpochMillis(nowWall, zone)
            val state = ClockGuardState(
                lastSeenWallMs = nowWall,
                lastSeenElapsedMs = nowElapsed,
                lastSeenDate = initialDate,
                lastSeenBootCount = boot,
                status = ClockStatus.NORMAL,
            )
            return ClockEvaluation(
                effectiveDate = initialDate,
                status = ClockStatus.NORMAL,
                canRunMaintenance = true,
                skipReason = null,
                updatedState = state,
            )
        }

        if (boot == previous.lastSeenBootCount) {
            val elapsedDelta = (nowElapsed - previous.lastSeenElapsedMs).coerceAtLeast(0L)
            val projectedWall = previous.lastSeenWallMs + elapsedDelta
            val driftMs = abs(nowWall - projectedWall)
            val suspect = driftMs > MAX_ALLOWED_DRIFT_MS
            val projectedDate = DateKeyUtils.dateKeyFromEpochMillis(projectedWall, zone)
            val effectiveDate = DateKeyUtils.maxDateKey(projectedDate, previous.lastSeenDate)
            val status = if (suspect) ClockStatus.CLOCK_SUSPECT else ClockStatus.NORMAL
            val skipReason = if (suspect) "CLOCK_SUSPECT_WALL_DRIFT" else null

            val updated = ClockGuardState(
                lastSeenWallMs = projectedWall,
                lastSeenElapsedMs = nowElapsed,
                lastSeenDate = effectiveDate,
                lastSeenBootCount = boot,
                status = status,
                maintenanceSkipReason = skipReason,
            )
            return ClockEvaluation(
                effectiveDate = effectiveDate,
                status = status,
                canRunMaintenance = !suspect,
                skipReason = skipReason,
                updatedState = updated,
            )
        }

        // Reboot occurred: elapsedRealtime reset; accept wall date only within -1..+1 day of lastSeenDate.
        val wallDate = DateKeyUtils.dateKeyFromEpochMillis(nowWall, zone)
        val dayDiff = DateKeyUtils.daysBetween(previous.lastSeenDate, wallDate)
        return if (dayDiff in -1L..1L) {
            val effectiveDate = DateKeyUtils.maxDateKey(wallDate, previous.lastSeenDate)
            val updated = ClockGuardState(
                lastSeenWallMs = nowWall,
                lastSeenElapsedMs = nowElapsed,
                lastSeenDate = effectiveDate,
                lastSeenBootCount = boot,
                status = ClockStatus.NORMAL,
                maintenanceSkipReason = null,
            )
            ClockEvaluation(
                effectiveDate = effectiveDate,
                status = ClockStatus.NORMAL,
                canRunMaintenance = true,
                skipReason = null,
                updatedState = updated,
            )
        } else {
            val skipReason = "CLOCK_SUSPECT_POST_REBOOT"
            val updated = ClockGuardState(
                lastSeenWallMs = previous.lastSeenWallMs,
                lastSeenElapsedMs = nowElapsed,
                lastSeenDate = previous.lastSeenDate,
                lastSeenBootCount = boot,
                status = ClockStatus.CLOCK_SUSPECT,
                maintenanceSkipReason = skipReason,
            )
            ClockEvaluation(
                effectiveDate = previous.lastSeenDate,
                status = ClockStatus.CLOCK_SUSPECT,
                canRunMaintenance = false,
                skipReason = skipReason,
                updatedState = updated,
            )
        }
    }

    /**
     * Explicit user-triggered recovery (protected by SettingsGate) that accepts the current wall clock.
     */
    fun resyncToWallClock(): ClockGuardState {
        val nowWall = wallClock.nowMs()
        val nowElapsed = elapsedClock.nowMs()
        val wallDate = DateKeyUtils.dateKeyFromEpochMillis(nowWall, wallClock.zone())
        return ClockGuardState(
            lastSeenWallMs = nowWall,
            lastSeenElapsedMs = nowElapsed,
            lastSeenDate = wallDate,
            lastSeenBootCount = bootInfo.bootCount(),
            status = ClockStatus.NORMAL,
            maintenanceSkipReason = null,
        )
    }

    companion object {
        const val MAX_ALLOWED_DRIFT_MS = 120_000L
    }
}
