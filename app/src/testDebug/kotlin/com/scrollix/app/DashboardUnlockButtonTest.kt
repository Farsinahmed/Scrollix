package com.scrollix.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.scrollix.app.ui.dashboard.AppCard
import com.scrollix.app.ui.dashboard.AppDashboardCard
import com.scrollix.app.ui.theme.ScrollixTheme
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.ScrollReliability
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DashboardUnlockButtonTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `unlockButtonShownOnlyWhenDerivedStateLockedAndNotObserveOnly`() {
        val lockedCard = AppDashboardCard(
            packageName = AppCatalog.INSTAGRAM_PACKAGE,
            label = "Instagram",
            enabled = true,
            usedMs = 1_800_000L,
            timeLimitMin = 30,
            scrollCount = 150,
            scrollLimit = 150,
            countingMode = CountingMode.SCROLL_AND_TIME,
            reliability = ScrollReliability.GOOD,
            isLocked = true,
            unlockMinutesRemaining = null,
            observeOnly = false,
        )
        val observeCard = lockedCard.copy(packageName = AppCatalog.YOUTUBE_PACKAGE, label = "YouTube", observeOnly = true, isLocked = false)
        val activeCard = lockedCard.copy(packageName = AppCatalog.FACEBOOK_PACKAGE, label = "Facebook", isLocked = false)

        composeRule.setContent {
            ScrollixTheme {
                androidx.compose.foundation.layout.Column {
                    AppCard(card = lockedCard, onUnlockClick = {})
                    AppCard(card = observeCard, onUnlockClick = {})
                    AppCard(card = activeCard, onUnlockClick = {})
                }
            }
        }

        composeRule.onNodeWithText("Unlock").assertIsDisplayed()
        composeRule.onNodeWithText("Observe-only · GOOD").assertIsDisplayed()
        composeRule.onNodeWithText("Active · GOOD").assertIsDisplayed()
    }
}
