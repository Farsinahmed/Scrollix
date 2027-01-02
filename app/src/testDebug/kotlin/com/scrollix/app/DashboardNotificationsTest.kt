package com.scrollix.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.scrollix.app.ui.dashboard.DashboardNotificationBellButton
import com.scrollix.app.ui.notifications.NotificationsPageContent
import com.scrollix.app.ui.theme.ScrollixTheme
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.AppNotificationEntry
import com.scrollix.core.model.NotificationCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DashboardNotificationsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `bellButtonShowsCountBadgeWhenNonEmptyAndHandlesClick`() {
        var clickedZero = false
        var clickedPopulated = false
        composeRule.setContent {
            ScrollixTheme {
                androidx.compose.foundation.layout.Row {
                    DashboardNotificationBellButton(count = 0, onClick = { clickedZero = true })
                    DashboardNotificationBellButton(count = 4, onClick = { clickedPopulated = true })
                }
            }
        }

        composeRule.onNodeWithText("4").assertIsDisplayed()
        composeRule.onNodeWithText("4").performClick()
        assertTrue(clickedPopulated)
        assertTrue(!clickedZero)
    }

    @Test
    fun `emptyNotificationsPageShowsHeaderBackAndEmptyPlaceholder`() {
        var backClicked = false
        composeRule.setContent {
            ScrollixTheme {
                NotificationsPageContent(
                    notifications = emptyList(),
                    onBack = { backClicked = true },
                    onSnoozeBreak = {},
                    onDismiss = {},
                    onClearAll = {},
                )
            }
        }

        composeRule.onNodeWithText("Notifications").assertIsDisplayed()
        composeRule.onNodeWithText("No notifications yet").assertIsDisplayed()
        composeRule.onAllNodesWithText("Clear all").assertCountEquals(0)
        composeRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backClicked)
    }

    @Test
    fun `populatedNotificationsPageSupportsSnoozeDismissClearAndBack`() {
        val entries = listOf(
            AppNotificationEntry(
                id = "n4",
                title = "YouTube locked",
                body = "Daily time limit reached.",
                packageName = AppCatalog.YOUTUBE_PACKAGE,
                category = NotificationCategory.LIMIT_LOCKED,
                timestampMs = 4_000_000L,
            ),
            AppNotificationEntry(
                id = "n3",
                title = "Take a short break",
                body = "You've been scrolling Instagram continuously.",
                packageName = AppCatalog.INSTAGRAM_PACKAGE,
                category = NotificationCategory.BREAK_REMINDER,
                timestampMs = 3_000_000L,
                isBreakReminder = true,
            ),
            AppNotificationEntry(
                id = "n2",
                title = "Instagram limit at 80%",
                body = "You've already completed 80% of your Instagram limit.",
                packageName = AppCatalog.INSTAGRAM_PACKAGE,
                category = NotificationCategory.USAGE_WARNING,
                timestampMs = 2_000_000L,
            ),
        )

        var snoozed = false
        val dismissed = mutableListOf<String>()
        var cleared = false
        var backed = false

        composeRule.setContent {
            ScrollixTheme {
                NotificationsPageContent(
                    notifications = entries,
                    onBack = { backed = true },
                    onSnoozeBreak = { snoozed = true },
                    onDismiss = { dismissed.add(it) },
                    onClearAll = { cleared = true },
                )
            }
        }

        composeRule.onNodeWithText("Notifications").assertIsDisplayed()
        composeRule.onNodeWithText("3").assertIsDisplayed()
        composeRule.onNodeWithText("YouTube locked").assertIsDisplayed()

        composeRule.onNodeWithText("Snooze 10m").performClick()
        assertTrue(snoozed)

        composeRule.onAllNodesWithText("Dismiss")[0].performClick()
        assertEquals(listOf("n4"), dismissed)

        composeRule.onNodeWithText("Clear all").performClick()
        assertTrue(cleared)

        composeRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backed)
    }
}
