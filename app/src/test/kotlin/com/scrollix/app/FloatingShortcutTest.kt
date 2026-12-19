package com.scrollix.app

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.overlay.EdgeHandleGestureAction
import com.scrollix.app.overlay.FloatingShortcutSnapper
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.TrackingHost
import com.scrollix.app.tracking.UsageBootstrapHintReader
import com.scrollix.app.ui.auth.SettingsGateHolder
import com.scrollix.app.ui.settings.SettingsViewModel
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.export.DataExportManager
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FloatingShortcutTest {

    private lateinit var context: Context
    private lateinit var db: ScrollixDatabase
    private lateinit var mainDispatcher: ExecutorCoroutineDispatcher

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        mainDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
        db = Room.inMemoryDatabaseBuilder(context, ScrollixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun `edgeSnapperSnapsToNearestScreenEdgeAndClassifiesHandleGestures`() {
        val leftX = FloatingShortcutSnapper.computeSnapTargetX(
            currentX = 200,
            badgeWidthPx = 60,
            screenWidthPx = 1080,
            marginPx = 0,
        )
        assertEquals(0, leftX)

        val rightX = FloatingShortcutSnapper.computeSnapTargetX(
            currentX = 680,
            badgeWidthPx = 60,
            screenWidthPx = 1080,
            marginPx = 0,
        )
        assertEquals(1080 - 60, rightX)

        // Tap opens popup
        assertEquals(
            EdgeHandleGestureAction.EXPAND_POPUP,
            FloatingShortcutSnapper.classifyGestureAction(
                dx = 5,
                dy = 4,
                touchSlop = 16,
                inwardSwipeThresholdPx = 75,
                startedOnRightEdge = true,
                crossEdgeFlipThresholdPx = 486,
            ),
        )

        // Inward pull from right edge opens popup
        assertEquals(
            EdgeHandleGestureAction.EXPAND_POPUP,
            FloatingShortcutSnapper.classifyGestureAction(
                dx = -110,
                dy = 10,
                touchSlop = 16,
                inwardSwipeThresholdPx = 75,
                startedOnRightEdge = true,
                crossEdgeFlipThresholdPx = 486,
            ),
        )

        // Inward pull from left edge opens popup
        assertEquals(
            EdgeHandleGestureAction.EXPAND_POPUP,
            FloatingShortcutSnapper.classifyGestureAction(
                dx = 110,
                dy = -10,
                touchSlop = 16,
                inwardSwipeThresholdPx = 75,
                startedOnRightEdge = false,
                crossEdgeFlipThresholdPx = 486,
            ),
        )

        // Vertical reposition drag snaps back to edge
        assertEquals(
            EdgeHandleGestureAction.SNAP_TO_EDGE,
            FloatingShortcutSnapper.classifyGestureAction(
                dx = -12,
                dy = 240,
                touchSlop = 16,
                inwardSwipeThresholdPx = 75,
                startedOnRightEdge = true,
                crossEdgeFlipThresholdPx = 486,
            ),
        )

        // Cross-screen drag docks on opposite edge
        assertEquals(
            EdgeHandleGestureAction.SNAP_TO_EDGE,
            FloatingShortcutSnapper.classifyGestureAction(
                dx = -700,
                dy = 0,
                touchSlop = 16,
                inwardSwipeThresholdPx = 75,
                startedOnRightEdge = true,
                crossEdgeFlipThresholdPx = 486,
            ),
        )
    }

    @Test
    fun `floatingShortcutTogglePromptsForAccessibilityAndAutoEnablesOnResume`() = runBlocking {
        val wall = object : WallClock {
            override fun now(): Instant = Instant.parse("2026-12-19T12:00:00Z")
            override fun zone(): ZoneId = ZoneId.of("UTC")
        }
        val elapsed = object : ElapsedClock {
            override fun nowMs(): Long = 5_000L
        }
        val boot = object : BootInfo {
            override fun bootCount(): Int = 1
        }
        val settings = SettingsDataStore(context)
        val usageRepo = UsageRepository(db)
        val lockRepo = LockRepository(db)
        val baselineRepo = BaselineRepository(db)
        val reportRepo = ReportRepository(db)
        val maintenance = MaintenanceRepository(db, settings, usageRepo, lockRepo, baselineRepo, reportRepo, wall, elapsed, boot)
        val hintReader = UsageBootstrapHintReader(context, wall)
        val engine = TrackingEngine(context, usageRepo, lockRepo, maintenance, settings, hintReader, wall, elapsed, boot)
        val viewModel = SettingsViewModel(
            context = context,
            settingsDataStore = settings,
            maintenanceRepository = maintenance,
            usageRepository = usageRepo,
            dataExportManager = DataExportManager(context, usageRepo, lockRepo, baselineRepo, reportRepo),
            trackingEngine = engine,
            notificationHelper = NotificationHelper(context),
            settingsGateHolder = SettingsGateHolder(elapsed),
            wallClock = wall,
            elapsedClock = elapsed,
            bootInfo = boot,
        )

        // Ensure Accessibility is off initially
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        assertFalse(settings.settings.first().floatingShortcutEnabled)

        // Enabling shortcut without Accessibility opens Accessibility prompt & leaves shortcut OFF
        viewModel.toggleFloatingShortcut(true)
        val promptedState = viewModel.uiState.first { it.promptShortcutAccessibility }
        assertTrue(promptedState.promptShortcutAccessibility)
        assertFalse(promptedState.settings.floatingShortcutEnabled)

        // Simulate user granting Accessibility in System Settings and returning to Scrollix (ON_RESUME)
        val serviceComponent = ComponentName(context.packageName, ScrollixAccessibilityService::class.java.name).flattenToShortString()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, serviceComponent)
        viewModel.onResumeRefresh()

        // Shortcut auto-enables on resume without re-toggling
        var enabled = false
        for (i in 0 until 20) {
            if (settings.settings.first().floatingShortcutEnabled) {
                enabled = true
                break
            }
            delay(50L)
        }
        assertTrue(enabled)
        assertFalse(viewModel.uiState.first { it.settings.floatingShortcutEnabled }.promptShortcutAccessibility)

        // Turning OFF works directly
        viewModel.toggleFloatingShortcut(false)
        var disabled = false
        for (i in 0 until 20) {
            if (!settings.settings.first().floatingShortcutEnabled) {
                disabled = true
                break
            }
            delay(50L)
        }
        assertTrue(disabled)
    }

    @Test
    fun `quickUsageSnapshotIncludesAllFourTrackedAppsWithLiveUsage`() = runBlocking {
        var nowElapsed = 10_000L
        val wall = object : WallClock {
            override fun now(): Instant = Instant.parse("2026-12-19T12:00:00Z")
            override fun zone(): ZoneId = ZoneId.of("UTC")
        }
        val elapsed = object : ElapsedClock {
            override fun nowMs(): Long = nowElapsed
        }
        val boot = object : BootInfo {
            override fun bootCount(): Int = 1
        }
        val settings = SettingsDataStore(context)
        val usageRepo = UsageRepository(db)
        val lockRepo = LockRepository(db)
        val baselineRepo = BaselineRepository(db)
        val reportRepo = ReportRepository(db)
        val maintenance = MaintenanceRepository(db, settings, usageRepo, lockRepo, baselineRepo, reportRepo, wall, elapsed, boot)
        val hintReader = UsageBootstrapHintReader(context, wall)
        val engine = TrackingEngine(context, usageRepo, lockRepo, maintenance, settings, hintReader, wall, elapsed, boot)

        val host = object : TrackingHost {
            override fun setScrollEvents(enabled: Boolean) = Unit
            override fun showFocusOverlay(packageName: String) = Unit
            override fun hideFocusOverlay() = Unit
            override fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) = Unit
            override fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int) = Unit
            override fun postBreakReminderNotification(packageName: String, label: String) = Unit
        }
        engine.onHostConnectedSuspend(host, startLoop = false)
        engine.onWindowStateChangedSuspend(AppCatalog.INSTAGRAM_PACKAGE, null, nowElapsed)
        nowElapsed += 65_000L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, nowElapsed, 0, 120))
        nowElapsed += 600L
        engine.onScrollSampleSuspend(ScrollSample(AppCatalog.INSTAGRAM_PACKAGE, nowElapsed, 0, 120))

        val snap = engine.getQuickUsageSnapshot()
        engine.onHostDisconnectedSuspend()

        assertEquals(4, snap.apps.size)
        assertEquals(AppCatalog.orderedApps.map { it.packageName }, snap.apps.map { it.packageName })
        val ig = snap.apps.first { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertTrue(ig.usedMs >= 65_600L)
        assertEquals(2, ig.scrollCount)
        assertTrue(snap.totalUsedMsToday >= 65_600L)
    }
}
