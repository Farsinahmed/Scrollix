package com.scrollix.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.res.Resources
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.overlay.EdgeHandleGestureAction
import com.scrollix.app.overlay.FloatingShortcutController
import com.scrollix.app.overlay.FloatingShortcutSnapper
import com.scrollix.app.tracking.QuickUsageAppItem
import com.scrollix.app.tracking.QuickUsageSnapshot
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
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.LimitTriggerReason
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
import org.mockito.Mockito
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
        settings.resetDefaultAppsSeedFlagForTest()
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
        settings.resetDefaultAppsSeedFlagForTest()
        val usageRepo = UsageRepository(db)
        val lockRepo = LockRepository(db)
        val baselineRepo = BaselineRepository(db)
        val reportRepo = ReportRepository(db)
        val maintenance = MaintenanceRepository(db, settings, usageRepo, lockRepo, baselineRepo, reportRepo, wall, elapsed, boot)
        val hintReader = UsageBootstrapHintReader(context, wall)
        val engine = TrackingEngine(context, usageRepo, lockRepo, maintenance, settings, hintReader, wall, elapsed, boot)

        val host = object : TrackingHost {
            override fun setScrollEvents(enabled: Boolean) = Unit
            override fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason) = Unit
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

        assertEquals(2, snap.apps.size)
        assertEquals(AppCatalog.defaultApps.map { it.packageName }, snap.apps.map { it.packageName })
        val ig = snap.apps.first { it.packageName == AppCatalog.INSTAGRAM_PACKAGE }
        assertTrue(ig.usedMs >= 65_600L)
        assertEquals(2, ig.scrollCount)
        assertTrue(snap.totalUsedMsToday >= 65_600L)
    }

    @Test
    fun `popupShowsNoAppsAddedWhenEmptyRendersAllAppsWithNonZeroHeightAndUpdatesLive`() {
        val mockWm = Mockito.mock(WindowManager::class.java)
        val mockRes = Mockito.mock(Resources::class.java)
        Mockito.`when`(mockRes.displayMetrics).thenReturn(
            DisplayMetrics().apply {
                density = 2f
                widthPixels = 1080
                heightPixels = 1920
            },
        )
        val mockService = Mockito.mock(AccessibilityService::class.java)
        Mockito.`when`(mockService.getSystemService(Context.WINDOW_SERVICE)).thenReturn(mockWm)
        Mockito.`when`(mockService.resources).thenReturn(mockRes)
        Mockito.`when`(mockService.packageName).thenReturn(context.packageName)

        fun collectTexts(v: View): List<String> {
            val out = mutableListOf<String>()
            if (v is TextView) out.add(v.text?.toString().orEmpty())
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    out.addAll(collectTexts(v.getChildAt(i)))
                }
            }
            return out
        }

        var snapshotToPush = QuickUsageSnapshot(observeOnly = false, totalUsedMsToday = 0L, apps = emptyList())
        val controller = FloatingShortcutController(
            service = mockService,
            onRequestSnapshot = { onReady -> onReady(snapshotToPush) },
            uiContext = context,
        )
        controller.setState(enabled = true, suppressed = false)
        controller.showPopup()

        val attachedScrim = Mockito.mockingDetails(mockWm).invocations
            .last { it.method.name == "addView" }
            .getArgument<View>(0)

        // Empty list must display "No apps added" and measure with non-zero height.
        val rowsContainer = controller.popupRowsContainerForTest()!!
        assertTrue(collectTexts(rowsContainer).any { it.contains("No apps added") })
        attachedScrim.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
        )
        attachedScrim.layout(0, 0, 1080, 1920)
        assertTrue("Expected positive rows height when empty, got ${rowsContainer.height}", rowsContainer.height > 0)

        // Update with one scroll-limited app and one time-only custom app.
        snapshotToPush = QuickUsageSnapshot(
            observeOnly = false,
            totalUsedMsToday = 185_000L,
            apps = listOf(
                QuickUsageAppItem(
                    packageName = AppCatalog.INSTAGRAM_PACKAGE,
                    label = "Instagram",
                    enabled = true,
                    usedMs = 65_000L,
                    timeLimitMin = 30,
                    scrollCount = 12,
                    scrollLimit = 150,
                    countingMode = CountingMode.SCROLL_AND_TIME,
                    isLocked = false,
                    observeOnly = false,
                ),
                QuickUsageAppItem(
                    packageName = "com.example.game",
                    label = "Block Puzzle",
                    enabled = true,
                    usedMs = 120_000L,
                    timeLimitMin = 45,
                    scrollCount = 0,
                    scrollLimit = 0,
                    countingMode = CountingMode.TIME_ONLY,
                    isLocked = false,
                    observeOnly = false,
                ),
            ),
        )
        controller.updateSnapshot(snapshotToPush)
        attachedScrim.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
        )
        attachedScrim.layout(0, 0, 1080, 1920)
        assertTrue("Expected positive rows height with apps, got ${rowsContainer.height}", rowsContainer.height > 0)

        val texts = collectTexts(rowsContainer)
        assertTrue(texts.any { it == "Instagram" })
        assertTrue(texts.any { it.contains("1m 5s / 30m") && it.contains("12 / 150 scrolls") })
        assertTrue(texts.any { it == "Block Puzzle" })
        assertTrue(texts.any { it == "2m 0s / 45m" }) // scroll text omitted when scroll limit is off

        // Live update while popup stays open refreshes values immediately.
        controller.updateSnapshot(
            snapshotToPush.copy(
                apps = listOf(snapshotToPush.apps[0].copy(usedMs = 68_000L, scrollCount = 13), snapshotToPush.apps[1]),
            ),
        )
        val liveTexts = collectTexts(rowsContainer)
        assertTrue(liveTexts.any { it.contains("1m 8s / 30m") && it.contains("13 / 150 scrolls") })
        controller.hideAll()
    }

    @Test
    fun `noSystemAccessibilityButtonFlagOrCallbackExistsAndPanelPersistsOffAcrossRestart`() = kotlinx.coroutines.runBlocking {
        val scanRoots = listOf(
            java.io.File("src/main"),
            java.io.File("app/src/main"),
            java.io.File("src/debug"),
            java.io.File("app/src/debug"),
        ).filter { it.exists() }
        assertTrue(scanRoots.isNotEmpty())
        scanRoots.flatMap { it.walkTopDown().filter { f -> f.isFile && (f.extension == "kt" || f.extension == "xml") }.toList() }
            .forEach { file ->
                val text = file.readText()
                assertFalse("Unexpected flagRequestAccessibilityButton in ${file.path}", text.contains("flagRequestAccessibilityButton"))
                assertFalse("Unexpected AccessibilityButtonCallback in ${file.path}", text.contains("AccessibilityButtonCallback"))
                assertFalse("Unexpected accessibilityButtonController in ${file.path}", text.contains("accessibilityButtonController"))
            }

        val mockWm = Mockito.mock(WindowManager::class.java)
        val mockRes = Mockito.mock(Resources::class.java)
        Mockito.`when`(mockRes.displayMetrics).thenReturn(
            DisplayMetrics().apply { density = 2f; widthPixels = 1080; heightPixels = 1920 },
        )
        val mockService = Mockito.mock(AccessibilityService::class.java)
        Mockito.`when`(mockService.getSystemService(Context.WINDOW_SERVICE)).thenReturn(mockWm)
        Mockito.`when`(mockService.resources).thenReturn(mockRes)
        Mockito.`when`(mockService.packageName).thenReturn(context.packageName)

        // Default after service enable in Settings: floatingShortcutEnabled is false -> no panel/handle shown.
        val settings = SettingsDataStore(context)
        val controller = FloatingShortcutController(mockService, { it(QuickUsageSnapshot(false, 0L, emptyList())) }, context)
        assertFalse(settings.settings.first().floatingShortcutEnabled)
        controller.setState(enabled = settings.settings.first().floatingShortcutEnabled, suppressed = false)
        assertFalse(controller.isHandleVisible())
        assertFalse(controller.isPopupVisible())

        // Enabling in-app shows the side handle; disabling in-app hides it and persists false across restart.
        settings.setFloatingShortcutEnabled(true)
        assertTrue(settings.settings.first().floatingShortcutEnabled)
        controller.setState(enabled = true, suppressed = false)
        assertTrue(controller.isHandleVisible())

        settings.setFloatingShortcutEnabled(false)
        controller.setState(enabled = false, suppressed = false)
        assertFalse(controller.isHandleVisible())

        val reloadedSettings = SettingsDataStore(context)
        assertFalse(reloadedSettings.settings.first().floatingShortcutEnabled)
        controller.setState(enabled = reloadedSettings.settings.first().floatingShortcutEnabled, suppressed = false)
        assertFalse(controller.isHandleVisible())
    }
}
