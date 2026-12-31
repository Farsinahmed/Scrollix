package com.scrollix.app

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.TrackingHost
import com.scrollix.app.tracking.UsageBootstrapHintReader
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.BaselineRepository
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.MaintenanceRepository
import com.scrollix.core.data.repository.PendingFlushUsage
import com.scrollix.core.data.repository.ReportRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.ScrollSample
import com.scrollix.core.model.TrackedApp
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
import org.robolectric.Shadows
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

    @Test
    fun `deviceLockStopsActiveSessionAndLogsSessionDuration`() = runTest {
        val host = FakeHost()
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        Shadows.shadowOf(pm).setIsInteractive(true)
        Shadows.shadowOf(km).setKeyguardLocked(false)

        engine.onHostConnectedSuspend(host, startLoop = false)
        engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)
        wall.instant = wall.instant.plusSeconds(12)
        elapsed.ms += 12_000L

        // Phone locks on keyguard while YouTube was active -> next event must stop session immediately.
        Shadows.shadowOf(km).setKeyguardLocked(true)
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.YOUTUBE_PACKAGE, elapsed.ms, 0, 120))

        // Further window events while locked must be ignored (no time added).
        wall.instant = wall.instant.plusSeconds(300)
        elapsed.ms += 300_000L
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)

        val logs = engine.getRecentSessionLogs()
        assertEquals(1, logs.size)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, logs[0].packageName)
        assertEquals(12_000L, logs[0].durationMs)

        val usages = usageRepo.getUsageForDate("2026-12-10").associateBy { it.packageName }
        assertEquals(12_000L, EffectiveUsageCalculator.effectiveForegroundMs(usages[AppCatalog.YOUTUBE_PACKAGE]))
        assertEquals(0L, EffectiveUsageCalculator.effectiveForegroundMs(usages[AppCatalog.INSTAGRAM_PACKAGE]))
    }

    @Test
    fun `oneTimeSanitizationClearsPoisonedTotalsOnceWithoutWipingSubsequentUsage`() = runTest {
        settings.resetUsageSanitizationFlagForTest()
        val cp = FlushCheckpoint(
            lastSeenWallMs = wall.nowMs(),
            lastSeenElapsedMs = elapsed.ms,
            lastSeenDate = "2026-12-10",
            lastSeenBootCount = 1,
            heartbeatElapsedMs = elapsed.ms,
        )
        usageRepo.flushAtomic(
            listOf(PendingFlushUsage("2026-12-10", AppCatalog.YOUTUBE_PACKAGE, 0L, 0)),
            emptyList(),
            cp,
        )
        usageRepo.applySystemReconciliation(
            "2026-12-10",
            mapOf(AppCatalog.YOUTUBE_PACKAGE to 7_200_000L),
            reconciledAtElapsed = elapsed.ms,
        )
        assertEquals(
            7_200_000L,
            EffectiveUsageCalculator.effectiveForegroundMs(
                usageRepo.getUsageForDate("2026-12-10").first { it.packageName == AppCatalog.YOUTUBE_PACKAGE },
            ),
        )

        // First sanitization wipes the poisoned totals.
        engine.sanitizeStoredUsageTotalsIfNeeded()
        assertTrue(usageRepo.getUsageForDate("2026-12-10").isEmpty())

        // New genuine usage recorded afterwards must survive a second call.
        usageRepo.flushAtomic(
            listOf(PendingFlushUsage("2026-12-10", AppCatalog.YOUTUBE_PACKAGE, 5_000L, 1)),
            emptyList(),
            cp,
        )
        engine.sanitizeStoredUsageTotalsIfNeeded()
        val after = usageRepo.getUsageForDate("2026-12-10").firstOrNull { it.packageName == AppCatalog.YOUTUBE_PACKAGE }
        assertNotNull(after)
        assertEquals(5_000L, EffectiveUsageCalculator.effectiveForegroundMs(after))
    }

    @Test
    fun `firstReelSwipePersistsImmediatelyToStoredDatabaseAndNonShortFormScrollIsIgnored`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.INSTAGRAM_PACKAGE, timeLimitMin = 60, scrollLimit = 2)

        engine.onHostConnectedSuspend(host, startLoop = false)
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)

        // Feed / comment scroll inside Instagram must NOT increment scroll count.
        elapsed.ms += 500L
        engine.onScrollSampleSuspend(
            ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 120),
            isShortFormSurface = false,
        )
        assertEquals(0, usageRepo.getUsageForDate("2026-12-10").firstOrNull { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }?.scrollCount ?: 0)

        // First Reels swipe increments stored Room count IMMEDIATELY to 1 (no 10s flush or 2nd swipe wait).
        elapsed.ms += 6_000L
        engine.onScrollSampleSuspend(
            ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 120),
            isShortFormSurface = true,
        )
        val afterFirst = usageRepo.getUsageForDate("2026-12-10").firstOrNull { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertNotNull(afterFirst)
        assertEquals(1, afterFirst!!.scrollCount)
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE !in host.shownOverlays)

        // Second Reels swipe hits limit=2 and blocks IMMEDIATELY mid-session.
        elapsed.ms += 1_000L
        engine.onScrollSampleSuspend(
            ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 120),
            isShortFormSurface = true,
        )
        val afterSecond = usageRepo.getUsageForDate("2026-12-10").firstOrNull { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertEquals(2, afterSecond!!.scrollCount)
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in host.shownOverlays)
    }

    @Test
    fun `customAddedAppsEnforceTimeOnlyAndScrollOnlyLimitsAndUnlockTokens`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()

        val gamePkg = "com.example.game"
        val feedPkg = "com.example.reader"
        usageRepo.addOrUpdateTrackedApp(TrackedApp(gamePkg, "Pixel Quest", timeLimitMin = 1, scrollLimit = 0, enabled = true))
        usageRepo.addOrUpdateTrackedApp(TrackedApp(feedPkg, "Daily Feed", timeLimitMin = 0, scrollLimit = 2, enabled = true))

        engine.onHostConnectedSuspend(host, startLoop = false)
        assertTrue(engine.isPackageTracked(gamePkg))
        assertTrue(engine.isPackageTracked(feedPkg))

        // Scroll-only custom app counts general vertical swipes and locks at limit 2 even with timeLimitMin = 0.
        engine.onWindowStateChangedSuspend(feedPkg, null, elapsed.ms)
        elapsed.ms += 600L
        engine.onScrollSampleSuspend(ScrollSample(feedPkg, elapsed.ms, 0, 120), isShortFormSurface = true)
        elapsed.ms += 600L
        engine.onScrollSampleSuspend(ScrollSample(feedPkg, elapsed.ms, 0, 120), isShortFormSurface = true)
        assertTrue(feedPkg in host.shownOverlays)
        assertTrue(feedPkg in engine.liveState.value.lockedPackages)

        // UnlockTokenManager accepts dynamically added locked apps.
        val token = engine.unlockTokenManager.createToken(feedPkg)
        assertEquals(
            feedPkg,
            engine.unlockTokenManager.consumeAndBeginAuth(
                nonce = token.nonce,
                isTrackedPackage = { engine.isPackageTracked(it) },
                isPackageCurrentlyLocked = { it in engine.liveState.value.lockedPackages },
            ),
        )

        // Time-only custom game tracks time and locks after 1 minute without scroll restriction.
        engine.onWindowStateChangedSuspend(gamePkg, null, elapsed.ms)
        elapsed.ms += 61_000L
        engine.flushNow()
        assertTrue(gamePkg in host.shownOverlays)
        assertTrue(gamePkg in engine.liveState.value.lockedPackages)
    }

    @Test
    fun `scrollLimitLockAllowsScrollingDuring5MinExtensionAndRelocksWhenExpired`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.INSTAGRAM_PACKAGE, timeLimitMin = 60, scrollLimit = 2)

        engine.onHostConnectedSuspend(host, startLoop = false)
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)

        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 120))
        elapsed.ms += 500L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 120))
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in host.shownOverlays)

        // Extend 5 minutes
        val extUntil = elapsed.ms + 5 * 60_000L
        lockRepo.recordUnlockAndReason(
            packageName = AppCatalog.INSTAGRAM_PACKAGE,
            unlockedUntilElapsed = extUntil,
            bootCount = boot.count,
            reason = com.scrollix.core.model.UnlockReasonType.OTHER,
            note = "Extended 5m",
            dateKey = "2026-12-10",
            wallTs = wall.nowMs(),
            zoneId = wall.zone(),
        )
        engine.onLimitsOrSettingsChanged()
        engine.flushNow()
        assertFalse(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)

        // Scrolling is allowed during the 5-minute extension window
        elapsed.ms += 60_000L
        wall.instant = wall.instant.plusSeconds(60)
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 120))
        assertFalse(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)

        // Once the 5-minute extension ends, app re-locks and shows overlay again
        host.shownOverlays.clear()
        elapsed.ms = extUntil + 1_000L
        wall.instant = wall.instant.plusSeconds(241)
        engine.flushNow()
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in host.shownOverlays)
    }
}
