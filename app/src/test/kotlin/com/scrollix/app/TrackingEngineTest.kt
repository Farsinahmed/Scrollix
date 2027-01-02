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
import com.scrollix.core.domain.ForegroundWindowStateMachine
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.LockExtensionGrant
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
        var shownOverlayReasons = mutableListOf<Pair<String, LimitTriggerReason>>()
        var hideCount = 0
        var homeActions = 0

        override fun setScrollEvents(enabled: Boolean) {
            scrollEnabledHistory.add(enabled)
        }

        override fun performHomeAction(): Boolean {
            homeActions++
            return true
        }

        override fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason) {
            shownOverlays.add(packageName)
            shownOverlayReasons.add(packageName to triggerReason)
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
        kotlinx.coroutines.runBlocking {
            settings.resetDefaultAppsSeedFlagForTest()
        }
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
            listOf(PendingFlushUsage("2026-12-10", AppCatalog.YOUTUBE_PACKAGE, 2_640_000L, 0)),
            emptyList(),
            cp,
        )
        assertEquals(
            2_640_000L,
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

    @Test
    fun `fourMinuteTimeLimitAndFiveReelLimitEnforceExactlyWithoutSixToFortyFourMinuteInflation`() = runTest {
        val host = FakeHost()
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.YOUTUBE_PACKAGE, timeLimitMin = 4, scrollLimit = 50)
        usageRepo.updateLimits(AppCatalog.INSTAGRAM_PACKAGE, timeLimitMin = 30, scrollLimit = 5)

        engine.onHostConnectedSuspend(host, startLoop = false)

        // 1) Simulate 6 minutes of foreground YouTube against 4-minute limit (fresh install defaults: active enforcement ON!)
        engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)
        for (sec in 1..240) {
            elapsed.ms += 1_000L
            wall.instant = wall.instant.plusSeconds(1)
            engine.flushNow()
        }
        assertTrue(AppCatalog.YOUTUBE_PACKAGE in engine.liveState.value.lockedPackages)
        assertTrue((AppCatalog.YOUTUBE_PACKAGE to LimitTriggerReason.TIME) in host.shownOverlayReasons)

        // While locked behind the popup for 2 extra minutes, usage must NOT inflate!
        elapsed.ms += 120_000L
        wall.instant = wall.instant.plusSeconds(120)
        engine.flushNow()
        val ytSnap = engine.usageSnapshot.value.apps.first { it.packageName == AppCatalog.YOUTUBE_PACKAGE }
        assertEquals(240_000L, ytSnap.usedMs)
        assertTrue(ytSnap.isLocked)

        // 2) Simulate 5 Instagram Reels against 5-reel limit + Stay (+5 reels) -> locks again on 10th reel!
        host.shownOverlayReasons.clear()
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        for (reel in 1..5) {
            elapsed.ms += 600L
            wall.instant = wall.instant.plusMillis(600)
            engine.onScrollSampleSuspend(
                ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, dx = 0, dy = 140),
                isShortFormSurface = true,
            )
        }
        val igSnap5 = engine.usageSnapshot.value.apps.first { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertEquals(5, igSnap5.scrollCount)
        assertTrue(igSnap5.isLocked)
        assertTrue((AppCatalog.INSTAGRAM_PACKAGE to LimitTriggerReason.REELS) in host.shownOverlayReasons)

        // User grants +5 reels extension (unlockedUntilScrolls = 10)
        settings.setLockExtensionGrant(
            AppCatalog.INSTAGRAM_PACKAGE,
            LockExtensionGrant(dateKey = "2026-12-10", bootCount = boot.count, unlockedUntilScrolls = 10),
        )
        engine.onLimitsOrSettingsChanged()
        engine.flushNow()
        assertFalse(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)

        // Reels 6..9 keep Instagram unlocked
        host.shownOverlayReasons.clear()
        for (reel in 6..9) {
            elapsed.ms += 600L
            wall.instant = wall.instant.plusMillis(600)
            engine.onScrollSampleSuspend(
                ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, dx = 0, dy = 140),
                isShortFormSurface = true,
            )
        }
        assertFalse(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)
        assertEquals(9, engine.usageSnapshot.value.apps.first { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }.scrollCount)

        // 10th reel exhausts +5 reels -> REELS lock popup fires immediately again!
        elapsed.ms += 600L
        wall.instant = wall.instant.plusMillis(600)
        engine.onScrollSampleSuspend(
            ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, dx = 0, dy = 140),
            isShortFormSurface = true,
        )
        val igSnap10 = engine.usageSnapshot.value.apps.first { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertEquals(10, igSnap10.scrollCount)
        assertTrue(igSnap10.isLocked)
        assertTrue((AppCatalog.INSTAGRAM_PACKAGE to LimitTriggerReason.REELS) in host.shownOverlayReasons)

        // Reopening after Back keeps it locked; crossing local midnight resets everything
        engine.onLockPopupDismissedToHomeSuspend()
        elapsed.ms += 2_000L
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)

        // Advance to local midnight next day -> locks reset
        elapsed.ms += 15 * 60 * 60_000L
        wall.instant = java.time.Instant.parse("2026-12-11T01:05:00Z")
        engine.flushNow()
        val igNextDay = engine.usageSnapshot.value.apps.first { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertEquals(0, igNextDay.scrollCount)
        assertEquals(0L, igNextDay.usedMs)
        assertFalse(igNextDay.isLocked)
    }

    @Test
    fun `trackingRecoversAfterScreenOffWhenDeviceIsInteractiveWithoutUserPresentBroadcast`() = runTest {
        val host = FakeHost()
        usageRepo.seedTrackedAppsIfNeeded()
        engine.onHostConnectedSuspend(host, startLoop = false)

        // Start in Instagram, then screen turns off (isScreenInteractive = false)
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        elapsed.ms += 5_000L
        engine.handleScreenOff()
        assertFalse(engine.isScreenCurrentlyInteractive())

        // Even if ACTION_USER_PRESENT broadcast was dropped by SystemUI, next window event when unlocked recovers
        elapsed.ms += 2_000L
        engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)
        assertTrue(engine.isScreenCurrentlyInteractive())
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, engine.liveState.value.activeSupportedPackage)
    }

    @Test
    fun `overlayDoesNotReappearOverBiometricPromptWhileMainActivityInForeground`() = runTest {
        val host = FakeHost()
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.INSTAGRAM_PACKAGE, timeLimitMin = 30, scrollLimit = 2)
        engine.onHostConnectedSuspend(host, startLoop = false)

        // Trigger reel limit lock -> overlay is shown
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        for (i in 1..2) {
            elapsed.ms += 600L
            engine.onScrollSampleSuspend(
                ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, dx = 0, dy = 140),
                isShortFormSurface = true,
            )
        }
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in host.shownOverlays)

        // User taps Stay (+5 reels) -> MainActivity enters foreground and BiometricPrompt (com.android.systemui) appears
        com.scrollix.app.overlay.MainActivityForegroundTracker.setForeground(true)
        try {
            host.shownOverlays.clear()
            engine.onMainActivityForegroundSuspend()
            elapsed.ms += 100L
            engine.onWindowStateChangedSuspend("com.android.systemui", null, elapsed.ms)
            elapsed.ms += 1_000L
            engine.flushNow()
            assertTrue(
                "Lock overlay must stay hidden while MainActivity / BiometricPrompt is open",
                host.shownOverlays.isEmpty(),
            )
        } finally {
            com.scrollix.app.overlay.MainActivityForegroundTracker.setForeground(false)
        }
    }

    @Test
    fun `lockedAppBounceHomeShowsOnePopupOverHomeWithNoRepeatLoopAndPlusFiveReelsAllowsFiveNewReels`() = runTest {
        var homeActionCount = 0
        var overlayVisibleFlag = false
        val host = object : TrackingHost {
            var scrollEnabledHistory = mutableListOf<Boolean>()
            var shownOverlays = mutableListOf<String>()
            var hideCount = 0

            override fun setScrollEvents(enabled: Boolean) {
                scrollEnabledHistory.add(enabled)
            }

            override fun performHomeAction(): Boolean {
                homeActionCount++
                return true
            }

            override fun isOverlayVisible(): Boolean = overlayVisibleFlag

            override fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason) {
                shownOverlays.add(packageName)
                overlayVisibleFlag = true
            }

            override fun hideFocusOverlay() {
                hideCount++
                overlayVisibleFlag = false
            }

            override fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) = Unit
            override fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int) = Unit
            override fun postBreakReminderNotification(packageName: String, label: String) = Unit
        }

        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.INSTAGRAM_PACKAGE, timeLimitMin = 30, scrollLimit = 2)
        engine.onHostConnectedSuspend(host, startLoop = false)

        // Hit 2-reel limit in Instagram -> immediately bounces Home once and attaches ONE popup
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        for (i in 1..2) {
            elapsed.ms += 600L
            engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, 0, 140), isShortFormSurface = true)
        }
        assertEquals(1, homeActionCount)
        assertEquals(1, host.shownOverlays.size)
        assertTrue(overlayVisibleFlag)

        // Trailing Instagram window event while animating out (<1s) + Launcher arriving on Home keep ONE popup, no loop
        val hidesAtHomeArrival = host.hideCount
        elapsed.ms += 100L
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        elapsed.ms += 150L
        engine.onWindowStateChangedSuspend("com.google.android.apps.nexuslauncher", null, elapsed.ms)
        elapsed.ms += 700L
        engine.flushNow()
        assertEquals(1, homeActionCount)
        assertEquals(1, host.shownOverlays.size)
        assertTrue(overlayVisibleFlag)
        assertEquals(hidesAtHomeArrival, host.hideCount)

        // Tap Back -> stays Home and clears overlay; reopening locked app bounces Home again once
        engine.onLockPopupDismissedToHomeSuspend()
        assertFalse(overlayVisibleFlag)
        elapsed.ms += 500L
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        assertEquals(2, homeActionCount)
        assertEquals(2, host.shownOverlays.size)

        // Extend by +5 reels starting from 0 used (total=2 -> unlockedUntil=7)
        val baseline = engine.getCurrentScrollCount(AppCatalog.INSTAGRAM_PACKAGE)
        assertEquals(2, baseline)
        settings.setLockExtensionGrant(
            AppCatalog.INSTAGRAM_PACKAGE,
            LockExtensionGrant(
                dateKey = "2026-12-10",
                bootCount = boot.count,
                unlockedUntilScrolls = baseline + 5,
                extensionBaselineScrolls = baseline,
            ),
        )
        engine.onExtensionGranted(AppCatalog.INSTAGRAM_PACKAGE)
        assertFalse(overlayVisibleFlag)
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)

        // Watch 4 swipes with realistic fling tails (0, 90, 220, 430ms) + a replay (0, 0) event: only 4 counted!
        for (reel in 1..4) {
            elapsed.ms += 1_500L
            for (tailOffset in listOf(0L, 90L, 220L, 430L)) {
                engine.onScrollSampleSuspend(
                    ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms + tailOffset, dx = 0, dy = 160),
                    isShortFormSurface = true,
                )
            }
            // Full replay / like / loop emission of (0, 0)
            engine.onScrollSampleSuspend(
                ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms + 2_000L, dx = 0, dy = 0),
                isShortFormSurface = true,
            )
            elapsed.ms += 2_000L
        }
        assertEquals(6, engine.getCurrentScrollCount(AppCatalog.INSTAGRAM_PACKAGE))
        assertFalse(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)

        // Swiping past the 5th reel -> counts #5 -> immediately bounces Home and locks!
        elapsed.ms += 1_500L
        engine.onScrollSampleSuspend(
            ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, elapsed.ms, dx = 0, dy = 160),
            isShortFormSurface = true,
        )
        assertEquals(7, engine.getCurrentScrollCount(AppCatalog.INSTAGRAM_PACKAGE))
        assertTrue(AppCatalog.INSTAGRAM_PACKAGE in engine.liveState.value.lockedPackages)
        assertEquals(3, homeActionCount)
        assertTrue(overlayVisibleFlag)
    }

    @Test
    fun `preloadSeedsOnlyInstagramAndYouTubeAndRemovalsPersistAcrossRestart`() = runTest {
        val host = FakeHost()
        settings.resetDefaultAppsSeedFlagForTest()
        settings.setSkipObserveBaseline(true)

        engine.onHostConnectedSuspend(host, startLoop = false)
        assertEquals(
            setOf(AppCatalog.INSTAGRAM_PACKAGE, AppCatalog.YOUTUBE_PACKAGE),
            engine.getTrackedPackageSet(),
        )

        // Remove both default apps; simulate host disconnect & fresh reconnect (restart)
        usageRepo.removeCustomApp(AppCatalog.YOUTUBE_PACKAGE)
        usageRepo.removeCustomApp(AppCatalog.INSTAGRAM_PACKAGE)
        engine.refreshSnapshotNow()
        assertEquals(emptySet<String>(), engine.getTrackedPackageSet())

        engine.onHostDisconnectedSuspend()
        engine.onHostConnectedSuspend(host, startLoop = false)
        assertEquals(emptySet<String>(), engine.getTrackedPackageSet())

        // Add YouTube back and verify live scroll count updates QuickUsageSnapshot and locks at 5
        usageRepo.addOrUpdateTrackedApp(
            TrackedApp(
                packageName = AppCatalog.YOUTUBE_PACKAGE,
                label = "YouTube",
                timeLimitMin = 10,
                scrollLimit = 5,
                enabled = true,
            ),
        )
        engine.refreshSnapshotNow()
        assertEquals(setOf(AppCatalog.YOUTUBE_PACKAGE), engine.getTrackedPackageSet())

        engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)
        for (i in 1..5) {
            elapsed.ms += 700L
            engine.onScrollSampleSuspend(
                ScrollSample(
                    packageName = AppCatalog.YOUTUBE_PACKAGE,
                    elapsedMs = elapsed.ms,
                    dx = 0,
                    dy = 2000,
                    viewId = AppCatalog.YOUTUBE_SHORTS_RECYCLER_VIEW_ID,
                    isWeb = false,
                ),
                isShortFormSurface = true,
            )
        }
        val ytItem = engine.usageSnapshot.value.apps.first { it.packageName == AppCatalog.YOUTUBE_PACKAGE }
        assertEquals(5, ytItem.scrollCount)
        assertTrue(ytItem.isLocked)
        assertTrue(AppCatalog.YOUTUBE_PACKAGE in host.shownOverlays)
    }

    @Test
    fun `lockedAppEnteringForegroundWhileMainActivityFlagStillTrueClearsFlagAndBouncesImmediately`() = runTest {
        val host = FakeHost()
        settings.setSkipObserveBaseline(true)
        usageRepo.seedTrackedAppsIfNeeded()
        usageRepo.updateLimits(AppCatalog.YOUTUBE_PACKAGE, timeLimitMin = 1, scrollLimit = 10)
        engine.onHostConnectedSuspend(host, startLoop = false)

        // Trigger 1m time lock (bounces Home once: homeActions == 1)
        engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)
        elapsed.ms += 65_000L
        engine.flushNow()
        assertTrue(AppCatalog.YOUTUBE_PACKAGE in engine.liveState.value.lockedPackages)
        assertEquals(1, host.homeActions)

        // Simulate returning to Scrollix UI, then launching locked YouTube before onStop resets flag
        engine.onMainActivityForegroundSuspend()
        host.shownOverlays.clear()
        com.scrollix.app.overlay.MainActivityForegroundTracker.setForeground(true)
        try {
            elapsed.ms += 500L
            engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.ms)
            assertFalse(com.scrollix.app.overlay.MainActivityForegroundTracker.isMainActivityForeground)
            assertTrue(AppCatalog.YOUTUBE_PACKAGE in host.shownOverlays)
            assertEquals(2, host.homeActions)
        } finally {
            com.scrollix.app.overlay.MainActivityForegroundTracker.setForeground(false)
        }
    }

    @Test
    fun `phantomUnsupportedWindowEventDoesNotEndSessionWhenSupportedWindowRemainsActive`() = runTest {
        val activeHost = object : TrackingHost {
            var scrollEnabled = false
            override fun setScrollEvents(enabled: Boolean) {
                scrollEnabled = enabled
            }
            override fun currentActiveWindowPackage(): String? = AppCatalog.INSTAGRAM_PACKAGE
            override fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason) = Unit
            override fun hideFocusOverlay() = Unit
            override fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) = Unit
            override fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int) = Unit
            override fun postBreakReminderNotification(packageName: String, label: String) = Unit
        }

        usageRepo.seedTrackedAppsIfNeeded()
        engine.onHostConnectedSuspend(activeHost, startLoop = false)
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, elapsed.ms)
        assertTrue(activeHost.scrollEnabled)

        // Simulate transient unsupported window (e.g. Digital Wellbeing nudge / finishing activity)
        // while Instagram still holds the active accessibility window.
        elapsed.ms += 100L
        engine.onWindowStateChangedSuspend("com.google.android.apps.wellbeing", null, elapsed.ms)
        elapsed.ms += ForegroundWindowStateMachine.EXIT_CONFIRMATION_DELAY_MS + 100L
        // Wait real wall time for scheduleExitConfirmation coroutine on TrackingEngine's Dispatchers.Default scope
        kotlinx.coroutines.withContext<Unit>(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.delay(ForegroundWindowStateMachine.EXIT_CONFIRMATION_DELAY_MS + 250L)
        }

        assertTrue(activeHost.scrollEnabled)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, engine.liveState.value.activeSupportedPackage)
    }
}
