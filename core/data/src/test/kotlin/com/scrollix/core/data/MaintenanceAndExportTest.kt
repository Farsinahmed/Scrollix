package com.scrollix.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.export.DataExportManager
import com.scrollix.core.data.export.ExportFormat
import com.scrollix.core.data.repository.BaselineRepository
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.MaintenanceRepository
import com.scrollix.core.data.repository.PendingFlushUsage
import com.scrollix.core.data.repository.ReportRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.FlushCheckpoint
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MaintenanceAndExportTest {

    private class FakeWall(var nowInstant: Instant) : WallClock {
        override fun now(): Instant = nowInstant
        override fun zone(): ZoneId = ZoneId.of("UTC")
    }

    private class FakeElapsed(var ms: Long) : ElapsedClock {
        override fun nowMs(): Long = ms
    }

    private class FakeBoot(var count: Int) : BootInfo {
        override fun bootCount(): Int = count
    }

    private lateinit var context: Context
    private lateinit var db: ScrollixDatabase
    private lateinit var settings: SettingsDataStore
    private lateinit var usageRepo: UsageRepository
    private lateinit var lockRepo: LockRepository
    private lateinit var baselineRepo: BaselineRepository
    private lateinit var reportRepo: ReportRepository
    private lateinit var wall: FakeWall
    private lateinit var elapsed: FakeElapsed
    private lateinit var boot: FakeBoot
    private lateinit var maintenance: MaintenanceRepository
    private lateinit var exporter: DataExportManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ScrollixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = SettingsDataStore(context)
        kotlinx.coroutines.runBlocking {
            settings.resetDefaultAppsSeedFlagForTest()
        }
        usageRepo = UsageRepository(db)
        lockRepo = LockRepository(db)
        baselineRepo = BaselineRepository(db)
        reportRepo = ReportRepository(db)
        wall = FakeWall(Instant.parse("2026-12-10T10:00:00Z"))
        elapsed = FakeElapsed(10_000L)
        boot = FakeBoot(1)
        maintenance = MaintenanceRepository(
            db, settings, usageRepo, lockRepo, baselineRepo, reportRepo, wall, elapsed, boot,
        )
        exporter = DataExportManager(context, usageRepo, lockRepo, baselineRepo, reportRepo)
    }

    @After
    fun tearDown() {
        exporter.cleanupTempExports()
        db.close()
    }

    @Test
    fun `maintenanceSkipsWhenClockSuspectAndLogsSkipReason`() = runTest {
        settings.ensureInstallInitialized(wall.nowMs(), wall.zone())
        val cp = FlushCheckpoint(
            lastSeenWallMs = wall.nowMs(),
            lastSeenElapsedMs = elapsed.nowMs(),
            lastSeenDate = "2026-12-10",
            lastSeenBootCount = 1,
            heartbeatElapsedMs = elapsed.nowMs(),
        )
        usageRepo.upsertCheckpoint(cp)

        // Jump wall clock forward 2 days with only 10s elapsed -> CLOCK_SUSPECT
        wall.nowInstant = Instant.parse("2026-12-12T10:00:10Z")
        elapsed.ms = 20_000L

        val res = maintenance.runMaintenance()
        assertFalse(res.executed)
        assertEquals("CLOCK_SUSPECT_WALL_DRIFT", res.skippedReason)
        assertEquals("CLOCK_SUSPECT_WALL_DRIFT", usageRepo.getCheckpoint()?.lastMaintenanceSkipReason)
    }

    @Test
    fun `exportWritesOnlyToCacheDirAndCleansUpTempFiles`() = runTest {
        val cp = FlushCheckpoint(
            lastSeenWallMs = wall.nowMs(),
            lastSeenElapsedMs = elapsed.nowMs(),
            lastSeenDate = "2026-12-10",
            lastSeenBootCount = 1,
            heartbeatElapsedMs = elapsed.nowMs(),
        )
        usageRepo.flushAtomic(
            listOf(PendingFlushUsage("2026-12-10", AppCatalog.INSTAGRAM_PACKAGE, 120_000L, 12)),
            emptyList(),
            cp,
        )

        val csv = exporter.exportToTempFile(ExportFormat.CSV)
        assertTrue(csv.exists())
        assertTrue(csv.absolutePath.contains("cache"))
        assertTrue(csv.readText().contains("com.instagram.android"))

        val json = exporter.exportToTempFile(ExportFormat.JSON)
        assertTrue(json.exists())
        assertFalse(csv.exists()) // cleaned up before creating new export

        exporter.cleanupTempExports()
        assertFalse(json.exists())
    }

    @Test
    fun `exportNeutralizesCsvFormulaAndNewlineInjection`() = runTest {
        val formulaPayloads = listOf(
            "=cmd|'/C calc'!A0",
            "+1+1",
            "-2+3",
            "@SUM(1,1)",
            "\t=1",
            " =HYPERLINK(\"http://evil\",\"click\")",
        )
        formulaPayloads.forEach { raw ->
            val escaped = exporter.escapeCsvCell(raw)
            assertFalse("Newline leaked in CSV cell: $escaped", escaped.contains('\n') || escaped.contains('\r'))
            val unquoted = escaped.removeSurrounding("\"")
            val trimmed = unquoted.trimStart()
            assertFalse(
                "Unescaped formula prefix in CSV cell: $escaped",
                trimmed.startsWith("=") || trimmed.startsWith("+") || trimmed.startsWith("-") || trimmed.startsWith("@") || trimmed.startsWith("\t"),
            )
            assertTrue("Formula payload not neutralized with leading apostrophe: $escaped", unquoted.startsWith("'"))
        }
        val multiline = exporter.escapeCsvCell("line1\r\n=1+1")
        assertFalse(multiline.contains('\n') || multiline.contains('\r'))
        assertEquals("\"\"\"normal\"\" note\"", exporter.escapeCsvCell("\"normal\" note"))
    }
}
