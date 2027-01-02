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
import com.scrollix.core.model.AppNotificationEntry
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.NotificationCategory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DashboardNotificationFeedTest {

    @Test
    fun `trackingEngineRecordsIncomingWarningAndLockNotificationsIntoPersistentFeed`() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, ScrollixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val settings = SettingsDataStore(context)
            settings.resetDefaultAppsSeedFlagForTest()
            settings.clearNotifications()
            val usageRepo = UsageRepository(db)
            val lockRepo = LockRepository(db)
            var nowWall = Instant.parse("2027-01-02T10:00:00Z")
            var nowElapsed = 10_000L
            val wall = object : WallClock {
                override fun now(): Instant = nowWall
                override fun zone(): ZoneId = ZoneId.of("UTC")
            }
            val elapsed = object : ElapsedClock {
                override fun nowMs(): Long = nowElapsed
            }
            val boot = object : BootInfo {
                override fun bootCount(): Int = 1
            }
            val maintenance = MaintenanceRepository(
                db, settings, usageRepo, lockRepo, BaselineRepository(db), ReportRepository(db), wall, elapsed, boot,
            )
            maintenance.startEnforcingNow()
            usageRepo.seedTrackedAppsIfNeeded()
            usageRepo.updateLimits(AppCatalog.YOUTUBE_PACKAGE, timeLimitMin = 2, scrollLimit = 0)

            val warningsPosted = mutableListOf<Int>()
            val engine = TrackingEngine(
                context, usageRepo, lockRepo, maintenance, settings, UsageBootstrapHintReader(context, wall), wall, elapsed, boot,
            )
            val host = object : TrackingHost {
                override fun setScrollEvents(enabled: Boolean) = Unit
                override fun performHomeAction(): Boolean = true
                override fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason) = Unit
                override fun hideFocusOverlay() = Unit
                override fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) = Unit
                override fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int) {
                    warningsPosted.add(thresholdPct)
                }
                override fun postBreakReminderNotification(packageName: String, label: String) = Unit
            }
            engine.onHostConnectedSuspend(host, startLoop = false)

            // Enter YouTube at 0s -> 65s crosses 50% warning -> 125s crosses 100% + lock.
            engine.onWindowStateChangedSuspend(AppCatalog.YOUTUBE_PACKAGE, null, elapsed.nowMs())
            nowElapsed += 65_000L
            nowWall = nowWall.plusSeconds(65)
            engine.refreshSnapshotNow()

            nowElapsed += 60_000L
            nowWall = nowWall.plusSeconds(60)
            engine.refreshSnapshotNow()

            val feed = settings.notificationFeed.first()
            assertTrue("Expected warning percentages posted, got $warningsPosted", 50 in warningsPosted)
            assertTrue(
                "Expected usage warning in feed, got $feed",
                feed.any { it.category == NotificationCategory.USAGE_WARNING && it.packageName == AppCatalog.YOUTUBE_PACKAGE },
            )
            assertTrue(
                "Expected limit locked notification in feed, got $feed",
                feed.any { it.category == NotificationCategory.LIMIT_LOCKED && it.packageName == AppCatalog.YOUTUBE_PACKAGE },
            )

            val lockEntry = feed.first { it.category == NotificationCategory.LIMIT_LOCKED }
            engine.dismissInAppAlertSuspend(lockEntry.id)
            val afterDismiss = settings.notificationFeed.first()
            assertTrue(afterDismiss.none { it.id == lockEntry.id })

            // Simulate process restart with a fresh TrackingEngine instance: sent warnings do NOT re-fire.
            engine.onHostDisconnectedSuspend()
            val warningsOnRestart = mutableListOf<Int>()
            val restartedEngine = TrackingEngine(
                context, usageRepo, lockRepo, maintenance, settings, UsageBootstrapHintReader(context, wall), wall, elapsed, boot,
            )
            val restartHost = object : TrackingHost {
                override fun setScrollEvents(enabled: Boolean) = Unit
                override fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason) = Unit
                override fun hideFocusOverlay() = Unit
                override fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) = Unit
                override fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int) {
                    warningsOnRestart.add(thresholdPct)
                }
                override fun postBreakReminderNotification(packageName: String, label: String) = Unit
            }
            restartedEngine.onHostConnectedSuspend(restartHost, startLoop = false)
            restartedEngine.refreshSnapshotNow()
            assertTrue("Warnings should not re-fire after restart, got $warningsOnRestart", warningsOnRestart.isEmpty())

            restartedEngine.clearAllNotificationsSuspend()
            assertEquals(emptyList<AppNotificationEntry>(), settings.notificationFeed.first())
            restartedEngine.onHostDisconnectedSuspend()
        } finally {
            db.close()
        }
    }
}
