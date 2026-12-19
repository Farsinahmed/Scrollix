package com.scrollix.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollix.core.data.repository.PendingFlushUsage
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.domain.TrackingGapCalculator
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.ScrollSession
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UsageRepositoryTransactionTest {

    private lateinit var db: ScrollixDatabase
    private lateinit var repo: UsageRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ScrollixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = UsageRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `flushRollsBackAtomicallyOnFailure`() = runTest {
        val cp = FlushCheckpoint(
            lastSeenWallMs = 1_000L,
            lastSeenElapsedMs = 500L,
            lastSeenDate = "2026-12-19",
            lastSeenBootCount = 1,
            heartbeatElapsedMs = 500L,
        )
        try {
            repo.flushAtomic(
                usages = listOf(PendingFlushUsage("2026-12-19", AppCatalog.INSTAGRAM_PACKAGE, 10_000L, 4)),
                closedSessions = listOf(ScrollSession(packageName = AppCatalog.INSTAGRAM_PACKAGE, date = "2026-12-19", startTs = 100L, endTs = 10_100L, scrollCount = 4)),
                checkpoint = cp,
                preCommitHook = { error("Simulated mid-flush kill") },
            )
        } catch (_: IllegalStateException) {
            // expected
        }

        assertTrue(repo.getUsageForDate("2026-12-19").isEmpty())
        assertTrue(db.scrollSessionDao().getAll().isEmpty())
        assertNull(repo.getCheckpoint())
    }

    @Test
    fun `simulatedProcessKillDiscardsOpenSessionAndRecordsTrackingGap`() = runTest {
        val pkg = AppCatalog.YOUTUBE_PACKAGE
        val beforeKillCp = FlushCheckpoint(
            lastSeenWallMs = 1_000_000L,
            lastSeenElapsedMs = 100_000L,
            lastSeenDate = "2026-12-19",
            lastSeenBootCount = 1,
            heartbeatElapsedMs = 100_000L,
            openSessionPackage = pkg,
            openSessionStartTs = 980_000L,
            openSessionStartElapsed = 80_000L,
            openSessionScrolls = 3,
        )
        repo.flushAtomic(
            usages = listOf(PendingFlushUsage("2026-12-19", pkg, 20_000L, 3)),
            closedSessions = emptyList(),
            checkpoint = beforeKillCp,
        )

        // Process restarts 4 minutes later -> gap > 2 min -> discard stale open session, add gap
        val loaded = repo.getCheckpoint()
        val gap = TrackingGapCalculator.evaluateRestartGap(loaded, nowWallMs = 1_240_000L, nowElapsedMs = 340_000L, currentBootCount = 1)
        assertTrue(gap.discardOpenSession)
        assertEquals(240_000L, gap.trackingGapMsToAdd)

        repo.flushAtomic(
            usages = listOf(PendingFlushUsage("2026-12-19", pkg, 0L, 0, deltaGapMs = gap.trackingGapMsToAdd)),
            closedSessions = emptyList(),
            checkpoint = beforeKillCp.copy(
                lastSeenWallMs = 1_240_000L,
                lastSeenElapsedMs = 340_000L,
                heartbeatElapsedMs = 340_000L,
                openSessionPackage = null,
            ),
        )

        val row = repo.getUsageForDate("2026-12-19").single()
        assertEquals(20_000L, row.accessibilityMs)
        assertEquals(240_000L, row.trackingGapMs)
        assertTrue(db.scrollSessionDao().getAll().isEmpty())
    }

    @Test
    fun `flushAndReconcileOrderIndependence`() = runTest {
        val pkg = AppCatalog.INSTAGRAM_PACKAGE
        val cp = FlushCheckpoint(
            lastSeenWallMs = 1_000L,
            lastSeenElapsedMs = 1_000L,
            lastSeenDate = "2026-12-19",
            lastSeenBootCount = 1,
            heartbeatElapsedMs = 1_000L,
        )
        repo.flushAtomic(listOf(PendingFlushUsage("2026-12-19", pkg, 40_000L, 5)), emptyList(), cp)
        repo.applySystemReconciliation("2026-12-19", mapOf(pkg to 70_000L), reconciledAtElapsed = 2_000L)
        repo.flushAtomic(listOf(PendingFlushUsage("2026-12-19", pkg, 15_000L, 2)), emptyList(), cp)

        val row = repo.getUsageForDate("2026-12-19").single()
        // 70_000 + (55_000 - 40_000) = 85_000
        assertEquals(85_000L, EffectiveUsageCalculator.effectiveForegroundMs(row))
    }
}
