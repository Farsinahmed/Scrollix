package com.scrollix.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.scrollix.app.ui.dashboard.AppCard
import com.scrollix.app.ui.dashboard.AppDashboardCard
import com.scrollix.app.ui.theme.ScrollixTheme
import com.scrollix.core.domain.LimitEvaluator
import com.scrollix.core.domain.ScrollBurstDetector
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.ScrollSample
import com.scrollix.core.model.ScrollThresholdConfig
import com.scrollix.core.model.TrackedApp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LockFlowInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun simulatedScrollsTriggerFocusOverlay() {
        val pkg = AppCatalog.INSTAGRAM_PACKAGE
        val app = TrackedApp(pkg, "Instagram", timeLimitMin = 30, scrollLimit = 3, enabled = true)
        val detector = ScrollBurstDetector()
        val cfg = ScrollThresholdConfig()

        var counted = 0
        counted += detector.onSample(ScrollSample(pkg, 100L, 0, 120), cfg).countedScrolls
        counted += detector.onSample(ScrollSample(pkg, 600L, 0, 120), cfg).countedScrolls
        counted += detector.onSample(ScrollSample(pkg, 1_100L, 0, 120), cfg).countedScrolls

        val usage = DailyUsage(date = "2026-12-19", packageName = pkg, accessibilityMs = 15_000L, scrollCount = counted)
        val locked = LimitEvaluator.isLocked(
            app = app,
            usage = usage,
            liveSegmentMs = 0L,
            liveScrolls = 0,
            lockState = null,
            nowElapsedMs = 2_000L,
            currentBootCount = 1,
            observeOnly = false,
            effectiveCountingMode = CountingMode.SCROLL_AND_TIME,
        )
        assertTrue(locked)

        val card = AppDashboardCard(
            packageName = pkg,
            label = "Instagram",
            enabled = true,
            usedMs = 15_000L,
            timeLimitMin = 30,
            scrollCount = counted,
            scrollLimit = 3,
            countingMode = CountingMode.SCROLL_AND_TIME,
            reliability = ScrollReliability.GOOD,
            isLocked = locked,
            unlockMinutesRemaining = null,
            observeOnly = false,
        )

        composeRule.setContent {
            ScrollixTheme {
                AppCard(card = card, onUnlockClick = {})
            }
        }
        composeRule.onNodeWithText("Unlock").assertIsDisplayed()
    }
}
