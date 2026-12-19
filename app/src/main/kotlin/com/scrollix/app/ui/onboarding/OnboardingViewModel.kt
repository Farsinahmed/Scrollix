package com.scrollix.app.ui.onboarding

import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.ScrollixAccessibilityService
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.tracking.UsageBootstrapHintReader
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.domain.WallClock
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OnboardingUiState(
    val stepIndex: Int = 0,
    val disclosureAccepted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val showGreyedOutHelp: Boolean = false,
    val usageAccessGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    val deviceSecure: Boolean = false,
)

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsDataStore: SettingsDataStore,
    private val usageBootstrapHintReader: UsageBootstrapHintReader,
    private val notificationHelper: NotificationHelper,
    private val wallClock: WallClock,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    init {
        refreshPermissions()
    }

    fun refreshPermissions() {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        _uiState.update {
            it.copy(
                accessibilityEnabled = isAccessibilityEnabled(),
                usageAccessGranted = usageBootstrapHintReader.hasUsageAccessPermission(),
                notificationsGranted = notificationHelper.areNotificationsAllowed(),
                batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false,
                deviceSecure = DeviceAuthHelper.isDeviceSecure(context),
            )
        }
    }

    fun acceptDisclosure() {
        _uiState.update { it.copy(disclosureAccepted = true, stepIndex = 1) }
    }

    fun setStep(step: Int) {
        _uiState.update { it.copy(stepIndex = step.coerceIn(0, TOTAL_STEPS - 1)) }
    }

    fun markAccessibilityAttempted() {
        refreshPermissions()
        if (!isAccessibilityEnabled()) {
            _uiState.update { it.copy(showGreyedOutHelp = true) }
        }
    }

    fun completeOnboarding(onCompleted: () -> Unit) {
        refreshPermissions()
        if (!DeviceAuthHelper.isDeviceSecure(context)) return
        viewModelScope.launch {
            settingsDataStore.ensureInstallInitialized(wallClock.nowMs(), wallClock.zone())
            settingsDataStore.setOnboardingCompleted(true)
            onCompleted()
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val expectedShort = ComponentName(context.packageName, ScrollixAccessibilityService::class.java.name).flattenToShortString()
        val expectedFull = ComponentName(context.packageName, ScrollixAccessibilityService::class.java.name).flattenToString()
        return enabled.split(':').any { it.trim() == expectedShort || it.trim() == expectedFull }
    }

    companion object {
        const val TOTAL_STEPS = 8
    }
}
