package com.scrollix.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.TrackingHost
import com.scrollix.app.tracking.UsageBootstrapHintReader
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.BaselineRepository
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.MaintenanceRepository
import com.scrollix.core.data.repository.ReportRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.ScrollSample
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class TrackingEngineTest {

    private class FakeWall(var instant: Instant) : WallClock {
        override fun now(): Instant = instant
        override fun zone(): ZoneId = ZoneId.of("UTC")
    }

    private class FakeElapsed(var ms: Long) : ElapsedClock {
        override fun nowMs(): Long = ms
    }

    private class FakeBoot(var count: Int) : BootInfo {
        override fun bootCount(): Int = count
    }

    private class FakeHost : TrackingHost {
        var scrollEnabledHistory = mutableListOf<Boolean>()
        var shownOverlays = mutableListOf<String>()
        var hideCount = 0

        override fun setScrollEvents(enabled: Boolean) {
            scrollEnabledHistory.add(enabled)
        }

        override fun showFocusOverlay(packageName: String) {
            shownOverlays.add(packageName)
        }

        override fun hideFocusOverlay() {
            hideCount++
        }

        override fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) = Unit
        override fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int) = Unit
        override fun postBreakReminderNotification(packageName: String, label: String) = Unit
    }

    private lateinit var context: Context
    private lateinit var db: ScrollixDatabase
    private lateinit var usageRepo: UsageRepository
    private lateinit var lockRepo: LockRepository
    private lateinit var settings: SettingsDataStore
    private lateinit var wall: FakeWall
    private lateinit var elapsed: FakeElapsed
    private lateinit var boot: FakeBoot
    private lateinit var engine: TrackingEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ScrollixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = SettingsDataStore(context)
        usageRepo = UsageRepository(db)
        lockRepo = LockRepository(db)
        val baselineRepo = BaselineRepository(db)
        val reportRepo = ReportRepository(db)
        wall = FakeWall(Instant.parse("2026-12-10T10:00:00Z"))
        elapsed = FakeElapsed(10_000L)
        boot = FakeBoot(1)
        val maintenance = MaintenanceRepository(
            db, settings, usageRepo, lockRepo, baselineRepo, reportRepo, wall, elapsed, boot,
        )
        val hintReader = UsageBootstrapHintReader(context, wall)
        engine = TrackingEngine(
            context, usageRepo, lockRepo, maintenance, settings, hintReader, wall, elapsed, boot,
        )
    }

    @After
    fun tearDown() = runTest {
        engine.onHostDisconnectedSuspend()
        db.close()
    }

    @Test
    fun `engineWorksWithoutForegroundServiceAndRegistersUnregistersReceiversAndFlushesOnUnbind`() = runTest {
        val host = FakeHost()
        engine.setKeepAliveUnavailable(true)
        engine.onHostConnectedSuspend(host, startLoop = false)

        assertTrue(engine.isReceiverRegistered())
        assertTrue(engine.liveState.value.keepAliveUnavailable)

        // Calling register again does not duplicate
        engine.registerReceiversIfNeeded()
        assertTrue(engine.isReceiverRegistered())

        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        elapsed.ms += 600L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 100))
        elapsed.ms += 600L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 100))

        engine.onHostDisconnectedSuspend()

        assertFalse(engine.isReceiverRegistered())
        val usage = usageRepo.getUsageForDate("2026-12-10").firstOrNull { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertNotNull(usage)
        assertEquals(2, usage!!.scrollCount)
        assertTrue(usage.accessibilityMs >= 1_200L)
        assertNotNull(usageRepo.getCheckpoint())
    }

    @Test
    fun `scrollLimitHitOnExactScrollTriggersFocusOverlayAfterBaseline`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.YOUTUBE_PACKAGE, timeLimitMin = 60, scrollLimit = 2)

        engine.onHostConnectedSuspend(host, startLoop = false)
        engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)

        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.YOUTUBE_PACKAGE, elapsed.ms, 0, 120))
        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.YOUTUBE_PACKAGE, elapsed.ms, 0, 120))

        assertTrue(AppCatalog.YOUTUBE_PACKAGE in host.shownOverlays)
    }

    @Test
    fun `webYoutubeInChromeCountsAndTriggersPopupAndHidesOnOtherUrl`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.YOUTUBE_PACKAGE, timeLimitMin = 60, scrollLimit = 2)

        val chrome = "com.android.chrome"
        engine.onHostConnectedSuspend(host, startLoop = false)
        engine.onWindowStateChangedSuspend(chrome, null, elapsed.ms, resolvedWebTargetPackage = AppCatalog.YOUTUBE_PACKAGE)

        assertFalse(engine.canDropScrollEventImmediately(chrome))
        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(chrome, elapsed.ms, 0, 120))
        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(chrome, elapsed.ms, 0, 120))

        assertTrue(AppCatalog.YOUTUBE_PACKAGE in host.shownOverlays)

        // Switching tab to non-tracked site ends session and hides overlay.
        val hidesBefore = host.hideCount
        engine.onBrowserUrlResolvedSuspend(chrome, null)
        assertTrue(host.hideCount > hidesBefore)
        assertTrue(engine.canDropScrollEventImmediately(chrome))

        val usage = usageRepo.getUsageForDate("2026-12-10").firstOrNull { it.packageName == AppCatalog.YOUTUBE_PACKAGE }
        assertNotNull(usage)
        assertEquals(2, usage!!.scrollCount)
    }

    @Test
    fun `selfOverlayWindowChangeDoesNotTriggerFlickerHide`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.YOUTUBE_PACKAGE, timeLimitMin = 60, scrollLimit = 2)

        engine.onHostConnectedSuspend(host, startLoop = false)
        engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)
        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.YOUTUBE_PACKAGE, elapsed.ms, 0, 120))
        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.YOUTUBE_PACKAGE, elapsed.ms, 0, 120))
        assertTrue(AppCatalog.YOUTUBE_PACKAGE in host.shownOverlays)

        val hidesBefore = host.hideCount
        com.scrollix.app.overlay.MainActivityForegroundTracker.setForeground(false)
        engine.onWindowStateChangedSuspend(context.packageName, null, elapsed.ms + 50L)
        assertEquals(hidesBefore, host.hideCount)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, engine.liveState.value.activeSupportedPackage)
    }

    @Test
    fun `simulateScrollBurstCountsWhileDebugScreenIsForeground`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.YOUTUBE_PACKAGE, timeLimitMin = 60, scrollLimit = 4)

        engine.onHostConnectedSuspend(host, startLoop = false)
        // DebugScreen is foreground (scrollix app package, not YouTube)
        engine.onWindowStateChangedSuspend(context.packageName, null, elapsed.ms)

        for (i in 0 until 5) {
            engine.onScrollSampleSuspend(
                ScrollSample(AppCatalog.YOUTUBE_PACKAGE, elapsed.ms + i * 500L, dx = 0, dy = 120),
                bypassForegroundFilter = true,
            )
        }
        assertTrue(AppCatalog.YOUTUBE_PACKAGE in engine.liveState.value.lockedPackages)
    }
}
