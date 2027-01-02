package com.scrollix.core.data.repository

import androidx.room.withTransaction
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.database.entity.LockStateEntity
import com.scrollix.core.database.entity.LockedIntervalEntity
import com.scrollix.core.database.entity.UnlockReasonEntity
import com.scrollix.core.domain.FocusIntervalCalculator
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.LockState
import com.scrollix.core.model.LockedInterval
import com.scrollix.core.model.UnlockReason
import com.scrollix.core.model.UnlockReasonType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LockRepository @Inject constructor(
    private val database: ScrollixDatabase,
) {
    private val lockStateDao = database.lockStateDao()
    private val lockedIntervalDao = database.lockedIntervalDao()
    private val unlockReasonDao = database.unlockReasonDao()

    fun observeLockStates(): Flow<List<LockState>> =
        lockStateDao.observeAll().map { list -> list.map { it.toModel() } }

    suspend fun getLockStates(): List<LockState> =
        lockStateDao.getAll().map { it.toModel() }

    suspend fun getLockState(packageName: String): LockState? =
        lockStateDao.getByPackage(packageName)?.toModel()

    suspend fun clearAllLockStates() {
        lockStateDao.deleteAll()
    }

    suspend fun clearLockState(packageName: String) {
        lockStateDao.deleteByPackage(packageName)
    }

    suspend fun recordUnlockAndReason(
        packageName: String,
        unlockedUntilElapsed: Long,
        bootCount: Int,
        reason: UnlockReasonType,
        note: String?,
        dateKey: String,
        wallTs: Long,
        zoneId: ZoneId,
    ) {
        database.withTransaction {
            lockStateDao.upsert(
                LockStateEntity(
                    packageName = packageName,
                    unlockedUntilElapsed = unlockedUntilElapsed,
                    bootCount = bootCount,
                ),
            )
            unlockReasonDao.insert(
                UnlockReasonEntity(
                    packageName = packageName,
                    date = dateKey,
                    reason = reason.name,
                    note = note?.takeIf { it.isNotBlank() },
                    ts = wallTs,
                ),
            )
            closeOpenIntervalForPackage(packageName, wallTs, zoneId)
        }
    }

    /**
     * Keeps locked_interval rows aligned with screen-on derived LOCKED states only,
     * splitting across midnight when needed.
     */
    suspend fun syncScreenOnLockedIntervals(
        currentlyLockedPackages: Set<String>,
        isScreenInteractive: Boolean,
        nowWallTs: Long,
        zoneId: ZoneId,
    ) {
        val today = DateKeyUtils.dateKeyFromEpochMillis(nowWallTs, zoneId)
        val initialOpen = lockedIntervalDao.getOpenIntervals()
        if (initialOpen.isEmpty() && (!isScreenInteractive || currentlyLockedPackages.isEmpty())) {
            return
        }
        database.withTransaction {
            val openIntervals = lockedIntervalDao.getOpenIntervals()
            val openPackages = mutableSetOf<String>()

            for (open in openIntervals) {
                val shouldStayOpen = isScreenInteractive && open.packageName in currentlyLockedPackages
                if (!shouldStayOpen) {
                    closeRowWithMidnightSplit(open.id, open.packageName, open.startTs, nowWallTs, zoneId)
                } else if (open.date != today) {
                    val todayStart = DateKeyUtils.startOfDayEpochMillis(today, zoneId)
                    closeRowWithMidnightSplit(open.id, open.packageName, open.startTs, todayStart, zoneId)
                    lockedIntervalDao.insert(
                        LockedIntervalEntity(
                            packageName = open.packageName,
                            date = today,
                            startTs = todayStart,
                            endTs = 0L,
                        ),
                    )
                    openPackages.add(open.packageName)
                } else {
                    openPackages.add(open.packageName)
                }
            }

            if (isScreenInteractive) {
                for (pkg in currentlyLockedPackages) {
                    if (pkg !in openPackages) {
                        lockedIntervalDao.insert(
                            LockedIntervalEntity(
                                packageName = pkg,
                                date = today,
                                startTs = nowWallTs,
                                endTs = 0L,
                            ),
                        )
                    }
                }
            }
        }
    }

    suspend fun getIntervalsInRange(startDate: String, endDate: String): List<LockedInterval> =
        lockedIntervalDao.getByDateRange(startDate, endDate).map { it.toModel() }

    suspend fun getAllUnlockReasons(): List<UnlockReason> =
        unlockReasonDao.getAll().map { it.toModel() }

    private suspend fun closeOpenIntervalForPackage(packageName: String, endTs: Long, zoneId: ZoneId) {
        val openForPkg = lockedIntervalDao.getOpenIntervals().filter { it.packageName == packageName }
        for (open in openForPkg) {
            closeRowWithMidnightSplit(open.id, open.packageName, open.startTs, endTs, zoneId)
        }
    }

    private suspend fun closeRowWithMidnightSplit(
        rowId: Long,
        packageName: String,
        startTs: Long,
        endTs: Long,
        zoneId: ZoneId,
    ) {
        val segments = FocusIntervalCalculator.splitAcrossMidnight(packageName, startTs, endTs, zoneId)
        if (segments.isEmpty()) {
            lockedIntervalDao.closeInterval(rowId, startTs)
            return
        }
        val first = segments.first()
        lockedIntervalDao.closeInterval(rowId, first.endTs)
        if (segments.size > 1) {
            lockedIntervalDao.insertAll(
                segments.drop(1).map { LockedIntervalEntity.fromModel(it) },
            )
        }
    }
}
