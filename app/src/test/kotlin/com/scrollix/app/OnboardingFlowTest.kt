package com.scrollix.app

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.tracking.UsageBootstrapHintReader
import com.scrollix.app.ui.onboarding.OnboardingViewModel
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.domain.WallClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnboardingFlowTest {

    private lateinit var mainDispatcher: ExecutorCoroutineDispatcher

    @Before
    fun setUp() {
        mainDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    private fun fakeClock(): WallClock = object : WallClock {
        override fun now(): Instant = Instant.ofEpochMilli(1_766_100_000_000L)
        override fun zone(): ZoneId = ZoneId.of("UTC")
    }

    @Test
    fun `onboardingIsConsolidatedToTwoPagesAndRestoresStepTwo`() {
        assertEquals(2, OnboardingViewModel.TOTAL_STEPS)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val dataStore = SettingsDataStore(context)
        val savedState = SavedStateHandle()
        val vm1 = OnboardingViewModel(
            context = context,
            savedStateHandle = savedState,
            settingsDataStore = dataStore,
            usageBootstrapHintReader = UsageBootstrapHintReader(context, fakeClock()),
            notificationHelper = NotificationHelper(context),
            wallClock = fakeClock(),
        )
        assertEquals(0, vm1.uiState.value.stepIndex)

        vm1.acceptDisclosure()
        assertEquals(1, vm1.uiState.value.stepIndex)

        // Simulating returning from System Settings after process recreation restores checklist step 2.
        val vm2 = OnboardingViewModel(
            context = context,
            savedStateHandle = savedState,
            settingsDataStore = dataStore,
            usageBootstrapHintReader = UsageBootstrapHintReader(context, fakeClock()),
            notificationHelper = NotificationHelper(context),
            wallClock = fakeClock(),
        )
        assertEquals(1, vm2.uiState.value.stepIndex)
    }

    @Test
    fun `completingOnboardingPersistsOneTimeFlagAcrossLaunchesAndDataReset`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dataStore = SettingsDataStore(context)
        assertFalse(dataStore.isOnboardingCompleteSync())

        val vm = OnboardingViewModel(
            context = context,
            savedStateHandle = SavedStateHandle(),
            settingsDataStore = dataStore,
            usageBootstrapHintReader = UsageBootstrapHintReader(context, fakeClock()),
            notificationHelper = NotificationHelper(context),
            wallClock = fakeClock(),
        )

        val completed = CompletableDeferred<Unit>()
        vm.completeOnboarding { completed.complete(Unit) }
        withTimeout(5_000L) { completed.await() }

        assertTrue(dataStore.isOnboardingCompleteSync())
        assertTrue(dataStore.settings.first().onboardingCompleted)

        // Clearing user usage stats preserves one-time onboarding state.
        dataStore.clearAllUserStatsPreferences()
        val freshInstance = SettingsDataStore(context)
        assertTrue(freshInstance.isOnboardingCompleteSync())
        assertTrue(freshInstance.settings.first().onboardingCompleted)
    }

    @Test
    fun `dashboardDoesNotAutoBannerPermissionsOnLaunch`() {
        val dashboardUi = listOf(
            File("src/main/kotlin/com/scrollix/app/ui/dashboard/DashboardScreen.kt"),
            File("app/src/main/kotlin/com/scrollix/app/ui/dashboard/DashboardScreen.kt"),
        ).first { it.exists() }.readText()

        assertFalse(dashboardUi.contains("Accessibility service disabled"))
        assertFalse(dashboardUi.contains("Notifications disabled"))
        assertFalse(dashboardUi.contains("Tracking paused by battery manager"))
        assertFalse(dashboardUi.contains("Device lock screen removed"))
    }
}
