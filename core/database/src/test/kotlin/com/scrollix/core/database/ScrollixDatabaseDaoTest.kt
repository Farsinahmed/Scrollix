package com.scrollix.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.scrollix.core.database.entity.BaselineEntity
import com.scrollix.core.database.entity.FlushCheckpointEntity
import com.scrollix.core.database.entity.LockStateEntity
import com.scrollix.core.database.entity.LockedIntervalEntity
import com.scrollix.core.database.entity.ScrollSessionEntity
import com.scrollix.core.database.entity.TrackedAppEntity
import com.scrollix.core.database.entity.UnlockReasonEntity
import com.scrollix.core.database.entity.WeeklyReportEntity
import com.scrollix.core.model.UnlockReasonType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScrollixDatabaseDaoTest {

    private lateinit var db: ScrollixDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ScrollixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `interleavedFlushAndReconcileKeepColumnsIsolated`() = runTest {
        val dao = db.dailyUsageDao()
        val pkg = "com.instagram.android"
        val date = "2026-12-19"

        // Flush adds 60s a11y, 5 scrolls, 0 gap
        dao.addAccessibilityFlush(date, pkg, deltaA11yMs = 60_000L, deltaScrolls = 5, deltaGapMs = 0L)
        // Reconciler sees systemMs=90s at snapshot=60s
        dao.applySystemReconciliation(date, pkg, systemMs = 90_000L, reconciledAtElapsed = 1_000L)
        // Another flush adds 20s a11y and 3 scrolls without overwriting system columns
        dao.addAccessibilityFlush(date, pkg, deltaA11yMs = 20_000L, deltaScrolls = 3, deltaGapMs = 180_000L)

        val row = dao.getOne(date, pkg)
        assertNotNull(row)
        assertEquals(80_000L, row!!.accessibilityMs)
        assertEquals(90_000L, row.systemMs)
        assertEquals(60_000L, row.a11yMsAtReconcile)
        assertEquals(1_000L, row.reconciledAtElapsed)
        assertEquals(8, row.scrollCount)
        assertEquals(180_000L, row.trackingGapMs)
    }

    @Test
    fun `trackedAppLockStateBaselineAndTrimmedWeeklyReportsWork`() = runTest {
        db.trackedAppDao().insertIfAbsent(
            listOf(
                TrackedAppEntity("com.instagram.android", "Instagram", 30, 150, true),
                TrackedAppEntity("com.google.android.youtube", "YouTube", 30, 150, true),
            ),
        )
        assertEquals(2, db.trackedAppDao().getAll().size)

        db.lockStateDao().upsert(LockStateEntity("com.instagram.android", unlockedUntilElapsed = 700_000L, bootCount = 3))
        assertEquals(700_000L, db.lockStateDao().getByPackage("com.instagram.android")?.unlockedUntilElapsed)

        db.baselineDao().upsertAll(
            listOf(BaselineEntity("com.instagram.android", avgDailyMs = 1_800_000L, avgDailyScrolls = 90, finalizedOn = "2026-12-19", unavailable = false)),
        )
        assertEquals(1, db.baselineDao().getAll().size)

        val reports = db.weeklyReportDao()
        reports.upsert(WeeklyReportEntity("2026-11-30", 1000, 100, 10, 500, 7, null, null, null, null))
        reports.upsert(WeeklyReportEntity("2026-12-07", 2000, 200, 20, 600, 7, 100.0, 100.0, 100.0, 20.0))
        reports.upsert(WeeklyReportEntity("2026-12-14", 1500, 300, 30, 700, 5, -25.0, 50.0, 50.0, 16.6))
        val trimmed = reports.trimToLatestTwo()
        assertEquals(1, trimmed)
        assertEquals(listOf("2026-12-14", "2026-12-07"), reports.getAll().map { it.weekStart })
    }

    @Test
    fun `insertAndQueryUnlockReasonAndLockedIntervals`() = runTest {
        db.unlockReasonDao().insert(
            UnlockReasonEntity(
                packageName = "com.instagram.android",
                date = "2026-12-19",
                reason = UnlockReasonType.STUDY.name,
                note = "Checking lecture",
                ts = 100_000L,
            ),
        )
        val reasons = db.unlockReasonDao().getByDate("2026-12-19")
        assertEquals(1, reasons.size)
        assertEquals(UnlockReasonType.STUDY, reasons.first().toModel().reason)

        db.lockedIntervalDao().insert(
            LockedIntervalEntity(packageName = "com.instagram.android", date = "2026-12-19", startTs = 1_000L, endTs = 61_000L),
        )
        assertEquals(1, db.lockedIntervalDao().getByDateRange("2026-12-19", "2026-12-19").size)
    }

    @Test
    fun `rollingCleanupDeletesOnlyOlderOrEqualCutoffAndKeepsBaselineAndReports`() = runTest {
        val dateOld = "2026-12-13"
        val dateKeep = "2026-12-14"
        db.dailyUsageDao().addAccessibilityFlush(dateOld, "com.instagram.android", 1_000L, 1, 0L)
        db.dailyUsageDao().addAccessibilityFlush(dateKeep, "com.instagram.android", 2_000L, 2, 0L)
        db.scrollSessionDao().insert(ScrollSessionEntity(packageName = "com.instagram.android", date = dateOld, startTs = 1, endTs = 2, scrollCount = 1))
        db.scrollSessionDao().insert(ScrollSessionEntity(packageName = "com.instagram.android", date = dateKeep, startTs = 3, endTs = 4, scrollCount = 2))
        db.lockedIntervalDao().insert(LockedIntervalEntity(packageName = "com.instagram.android", date = dateOld, startTs = 1, endTs = 2))
        db.unlockReasonDao().insert(UnlockReasonEntity(packageName = "com.instagram.android", date = dateOld, reason = "OTHER", note = null, ts = 1))
        db.baselineDao().upsertAll(listOf(BaselineEntity("com.instagram.android", 1_000L, 10, "2026-12-19", false)))

        db.dailyUsageDao().deleteOlderOrEqual(dateOld)
        db.scrollSessionDao().deleteOlderOrEqual(dateOld)
        db.lockedIntervalDao().deleteOlderOrEqual(dateOld)
        db.unlockReasonDao().deleteOlderOrEqual(dateOld)

        assertTrue(db.dailyUsageDao().getByDate(dateOld).isEmpty())
        assertEquals(1, db.dailyUsageDao().getByDate(dateKeep).size)
        assertEquals(1, db.scrollSessionDao().getAll().size)
        assertTrue(db.lockedIntervalDao().getAll().isEmpty())
        assertTrue(db.unlockReasonDao().getAll().isEmpty())
        assertEquals(1, db.baselineDao().getAll().size)
    }

    @Test
    fun `atomicTransactionRollsBackAllTablesOnException`() = runTest {
        try {
            db.withTransaction {
                db.dailyUsageDao().addAccessibilityFlush("2026-12-19", "com.instagram.android", 5_000L, 2, 0L)
                db.flushCheckpointDao().upsert(
                    FlushCheckpointEntity(
                        lastSeenWallMs = 1_000L,
                        lastSeenElapsedMs = 500L,
                        lastSeenDate = "2026-12-19",
                        lastSeenBootCount = 1,
                        heartbeatElapsedMs = 500L,
                        openSessionPackage = null,
                        openSessionStartTs = 0L,
                        openSessionStartElapsed = 0L,
                        openSessionScrolls = 0,
                        clockSuspect = false,
                        lastMaintenanceSkipReason = null,
                    ),
                )
                error("Simulated crash mid-flush")
            }
        } catch (_: IllegalStateException) {
            // expected
        }

        assertNull(db.dailyUsageDao().getOne("2026-12-19", "com.instagram.android"))
        assertNull(db.flushCheckpointDao().get())
    }
}
