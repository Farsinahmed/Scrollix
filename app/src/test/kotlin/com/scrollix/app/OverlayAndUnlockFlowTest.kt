package com.scrollix.app

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.res.Resources
import android.graphics.PixelFormat
import android.media.AudioManager
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.overlay.FocusOverlayController
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.UsageBootstrapHintReader
import com.scrollix.app.worker.WorkScheduler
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlayAndUnlockFlowTest {

    private lateinit var context: Context
    private lateinit var db: ScrollixDatabase
    private lateinit var trackingEngine: TrackingEngine
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var mockService: AccessibilityService
    private lateinit var mockWindowManager: WindowManager
    private lateinit var mockAudioManager: AudioManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ScrollixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val settings = SettingsDataStore(context)
        val usageRepo = UsageRepository(db)
        val lockRepo = LockRepository(db)
        val wall = object : WallClock {
            override fun now(): Instant = Instant.parse("2026-12-19T10:00:00Z")
            override fun zone(): ZoneId = ZoneId.of("UTC")
        }
        val elapsed = object : ElapsedClock {
            override fun nowMs(): Long = 50_000L
        }
        val boot = object : BootInfo {
            override fun bootCount(): Int = 1
        }
        val maintenance = MaintenanceRepository(
            db, settings, usageRepo, lockRepo, BaselineRepository(db), ReportRepository(db), wall, elapsed, boot,
        )
        trackingEngine = TrackingEngine(
            context, usageRepo, lockRepo, maintenance, settings, UsageBootstrapHintReader(context, wall), wall, elapsed, boot,
        )
        notificationHelper = NotificationHelper(context)

        mockWindowManager = Mockito.mock(WindowManager::class.java)
        mockAudioManager = Mockito.mock(AudioManager::class.java)
        val mockRes = Mockito.mock(Resources::class.java)
        Mockito.`when`(mockRes.displayMetrics).thenReturn(DisplayMetrics().apply { density = 2f })

        mockService = Mockito.mock(AccessibilityService::class.java)
        Mockito.`when`(mockService.getSystemService(Context.WINDOW_SERVICE)).thenReturn(mockWindowManager)
        Mockito.`when`(mockService.getSystemService(Context.AUDIO_SERVICE)).thenReturn(mockAudioManager)
        Mockito.`when`(mockService.getSystemService(Context.NOTIFICATION_SERVICE))
            .thenReturn(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        Mockito.`when`(mockService.resources).thenReturn(mockRes)
        Mockito.`when`(mockService.packageName).thenReturn(context.packageName)
    }

    @After
    fun tearDown() {
        kotlinx.coroutines.runBlocking {
            trackingEngine.onHostDisconnectedSuspend()
        }
        db.close()
    }

    @Test
    fun `overlayLayoutParamsUseFullScreenOpaqueLockWindowThatInterceptsBack`() {
        val params = FocusOverlayController.buildOverlayLayoutParams()
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, params.type)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.width)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.height)
        assertEquals(android.view.Gravity.CENTER, params.gravity)
        assertEquals(PixelFormat.TRANSLUCENT, params.format)
        assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED) != 0)
    }

    @Test
    fun `showPopupAppearsOverAppBlocksSystemBackAndBackButtonGoesHomeWithoutUnlocking`() {
        val controller = FocusOverlayController(mockService, trackingEngine, notificationHelper, uiContext = context)
        controller.show(AppCatalog.INSTAGRAM_PACKAGE, com.scrollix.core.model.LimitTriggerReason.REELS)
        assertTrue(controller.isOverlayVisible())
        assertTrue(controller.isAudioFocusHeld())
        assertEquals(com.scrollix.core.model.LimitTriggerReason.REELS, controller.currentTriggerReason())
        // Showing same package again keeps a single popup without adding a duplicate window.
        val addInvocationsAfterFirst = Mockito.mockingDetails(mockWindowManager).invocations
            .count { it.method.name == "addView" }
        controller.show(AppCatalog.INSTAGRAM_PACKAGE, com.scrollix.core.model.LimitTriggerReason.REELS)
        val addInvocationsAfterSecond = Mockito.mockingDetails(mockWindowManager).invocations
            .count { it.method.name == "addView" }
        assertEquals(addInvocationsAfterFirst, addInvocationsAfterSecond)

        // Home launcher and neutral windows keep the Home-anchored lock popup visible
        controller.onForegroundPackageChanged("com.android.systemui", isNeutral = true)
        controller.onForegroundPackageChanged("com.google.android.apps.nexuslauncher", isNeutral = false)
        assertTrue(controller.isOverlayVisible())

        // System Back key must NEVER unlock or dismiss the overlay
        val attachedView = Mockito.mockingDetails(mockWindowManager).invocations
            .last { it.method.name == "addView" }
            .getArgument<android.view.View>(0)
        attachedView.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        assertTrue(controller.isOverlayVisible())
        Mockito.verify(mockService, Mockito.never()).performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)

        // Rotation re-attaches without losing package or trigger reason
        controller.onConfigurationChanged()
        assertTrue(controller.isOverlayVisible())
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, controller.currentPackage())
        assertEquals(com.scrollix.core.model.LimitTriggerReason.REELS, controller.currentTriggerReason())

        // Tapping the explicit "Back" button goes Home and hides overlay while app stays locked
        val backBtn = findButtonWithText(attachedView, "Back")
        val latestAttached = Mockito.mockingDetails(mockWindowManager).invocations
            .last { it.method.name == "addView" }
            .getArgument<android.view.View>(0)
        findButtonWithText(latestAttached, "Back")!!.performClick()
        assertFalse(controller.isOverlayVisible())
        assertFalse(controller.isAudioFocusHeld())
        Mockito.verify(mockService, Mockito.times(1)).performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        Mockito.verify(mockAudioManager).abandonAudioFocusRequest(Mockito.any())
    }

    private fun findButtonWithText(root: android.view.View, label: String): android.widget.Button? {
        if (root is android.widget.Button && root.text?.toString() == label && root.visibility == android.view.View.VISIBLE) {
            return root
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findButtonWithText(root.getChildAt(i), label)
                if (found != null) return found
            }
        }
        return null
    }

    @Test
    fun `consecutiveExtendClicksProduceUniqueNoncesAndExtensionDurations`() {
        val controller = FocusOverlayController(mockService, trackingEngine, notificationHelper, uiContext = context)
        controller.show(AppCatalog.YOUTUBE_PACKAGE, com.scrollix.core.model.LimitTriggerReason.REELS)

        val sentIntents = mutableListOf<PendingIntent>()
        controller.onUnlockButtonClicked(
            requestedExtensionMin = 5,
            triggerReason = com.scrollix.core.model.LimitTriggerReason.REELS,
            isAppResumedProvider = { true },
        ) { sentIntents.add(it) }
        val token5 = trackingEngine.unlockTokenManager.peekActiveToken()
        assertEquals(5, token5?.requestedExtensionMin)
        assertEquals(com.scrollix.core.model.LimitTriggerReason.REELS, token5?.triggerReason)

        controller.onUnlockButtonClicked(
            requestedExtensionMin = 10,
            triggerReason = com.scrollix.core.model.LimitTriggerReason.REELS,
            isAppResumedProvider = { true },
        ) { sentIntents.add(it) }
        val token10 = trackingEngine.unlockTokenManager.peekActiveToken()
        assertEquals(10, token10?.requestedExtensionMin)

        assertNotEquals(token5?.nonce, token10?.nonce)
        assertTrue(controller.hasActivePendingIntent())

        controller.hide()
        assertFalse(controller.hasActivePendingIntent())
    }

    @Test
    fun `workSchedulerComputesNext0005AndSunday2000`() {
        val satNoon = LocalDateTime.of(2026, 12, 19, 12, 0)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 0, 5),
            WorkScheduler.computeNextTime(satNoon, LocalTime.of(0, 5)),
        )
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 20, 0),
            WorkScheduler.computeNextSunday2000(satNoon),
        )
    }
}
