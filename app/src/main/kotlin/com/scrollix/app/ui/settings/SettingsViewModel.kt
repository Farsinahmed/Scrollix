package com.scrollix.app.ui.settings

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.ScrollixAccessibilityService
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.auth.SettingsGateHolder
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.export.DataExportManager
import com.scrollix.core.data.export.ExportFormat
import com.scrollix.core.data.repository.MaintenanceRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.ClockGuard
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.GateDecision
import com.scrollix.core.domain.ProtectedAction
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.AppSettings
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.FlushCheckpoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val accessibilityEnabled: Boolean = false,
    val statusMessage: String? = null,
    val blockedNoDeviceLock: Boolean = false,
    val promptNotifications: Boolean = false,
    val promptShortcutAccessibility: Boolean = false,
    val pendingAuthCallback: (() -> Unit)? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsDataStore: SettingsDataStore,
    private val maintenanceRepository: MaintenanceRepository,
    private val usageRepository: UsageRepository,
    private val dataExportManager: DataExportManager,
    private val trackingEngine: TrackingEngine,
    private val notificationHelper: NotificationHelper,
    private val settingsGateHolder: SettingsGateHolder,
    private val wallClock: WallClock,
    private val elapsedClock: ElapsedClock,
    private val bootInfo: BootInfo,
) : ViewModel() {

    private val messageFlow = MutableStateFlow<String?>(null)
    private val blockedFlow = MutableStateFlow(false)
    private val promptNotificationsFlow = MutableStateFlow(false)
    private val promptShortcutAccessibilityFlow = MutableStateFlow(false)
    private val authTick = MutableStateFlow(0)
    private var pendingEnableShortcutAfterPermission = false
    private var pendingAction: ProtectedAction? = null
    private var pendingBlock: (suspend () -> Unit)? = null

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsDataStore.settings,
        messageFlow,
        blockedFlow,
        promptNotificationsFlow,
        combine(promptShortcutAccessibilityFlow, authTick) { promptA11y, tick -> promptA11y to tick },
    ) { settings, msg, blocked, promptNotifs, (promptA11y, _) ->
        val callback: (() -> Unit)? = pendingBlock?.let { block ->
            val act = pendingAction ?: ProtectedAction.CHANGE_UNLOCK_DURATION
            {
                viewModelScope.launch {
                    settingsGateHolder.gate.grantSession()
                    val res = settingsGateHolder.gate.executeProtected(
                        act,
                        DeviceAuthHelper.isDeviceSecure(context),
                    ) { block() }
                    pendingBlock = null
                    pendingAction = null
                    authTick.value += 1
                    if (res.isSuccess) {
                        trackingEngine.onLimitsOrSettingsChanged()
                    }
                }
            }
        }
        SettingsUiState(
            settings = settings,
            accessibilityEnabled = isAccessibilityEnabled(),
            statusMessage = msg,
            blockedNoDeviceLock = blocked,
            promptNotifications = promptNotifs,
            promptShortcutAccessibility = promptA11y,
            pendingAuthCallback = callback,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SettingsUiState())

    fun setUnlockDuration(minutes: Int) {
        executeGated(ProtectedAction.CHANGE_UNLOCK_DURATION) {
            settingsDataStore.setUnlockDurationMin(minutes)
            messageFlow.value = "Unlock duration updated to ${minutes.coerceIn(1, 60)} min"
        }
    }

    fun toggleFloatingShortcut(enabled: Boolean) {
        if (!enabled) {
            pendingEnableShortcutAfterPermission = false
            promptShortcutAccessibilityFlow.value = false
            viewModelScope.launch {
                settingsDataStore.setFloatingShortcutEnabled(false)
                messageFlow.value = "Quick usage shortcut turned off"
            }
            return
        }
        if (isAccessibilityEnabled()) {
            pendingEnableShortcutAfterPermission = false
            promptShortcutAccessibilityFlow.value = false
            viewModelScope.launch {
                settingsDataStore.setFloatingShortcutEnabled(true)
                messageFlow.value = "Quick usage shortcut enabled"
            }
        } else {
            pendingEnableShortcutAfterPermission = true
            promptShortcutAccessibilityFlow.value = true
        }
    }

    fun onResumeRefresh() {
        val enabled = isAccessibilityEnabled()
        if (pendingEnableShortcutAfterPermission && enabled) {
            pendingEnableShortcutAfterPermission = false
            promptShortcutAccessibilityFlow.value = false
            viewModelScope.launch {
                settingsDataStore.setFloatingShortcutEnabled(true)
                messageFlow.value = "Quick usage shortcut enabled"
            }
        }
        authTick.value += 1
    }

    fun dismissShortcutAccessibilityPrompt() {
        promptShortcutAccessibilityFlow.value = false
    }

    fun cancelPendingShortcutPermission() {
        pendingEnableShortcutAfterPermission = false
        promptShortcutAccessibilityFlow.value = false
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

    fun setBreakReminder(minutes: Int) {
        viewModelScope.launch {
            settingsDataStore.setBreakReminderMin(minutes)
            messageFlow.value = "Break interval saved"
            if (!notificationHelper.areNotificationsAllowed()) {
                promptNotificationsFlow.value = true
            }
        }
    }

    fun setWarningThresholds(raw: String) {
        val parsed = raw.split(',').mapNotNull { it.trim().toIntOrNull() }
        viewModelScope.launch {
            settingsDataStore.setWarningThresholds(parsed)
            messageFlow.value = "Warning thresholds saved"
            if (!notificationHelper.areNotificationsAllowed()) {
                promptNotificationsFlow.value = true
            }
        }
    }

    fun setPerAppDebounce(packageName: String, debounceMs: Long) {
        viewModelScope.launch {
            settingsDataStore.setPerAppScrollDebounce(packageName, debounceMs.coerceIn(100L, 2_000L))
            messageFlow.value = "Scroll sensitivity updated"
        }
    }

    fun setPerAppCountingMode(packageName: String, mode: CountingMode) {
        viewModelScope.launch {
            settingsDataStore.setPerAppCountingMode(packageName, mode)
            trackingEngine.onLimitsOrSettingsChanged()
            messageFlow.value = "Counting mode updated"
        }
    }

    fun startEnforcingNow() {
        viewModelScope.launch {
            maintenanceRepository.startEnforcingNow()
            trackingEngine.onLimitsOrSettingsChanged()
            messageFlow.value = "Enforcement enabled"
        }
    }

    fun resyncDateTracking() {
        executeGated(ProtectedAction.RESYNC_DATE_TRACKING) {
            val guard = ClockGuard(wallClock, elapsedClock, bootInfo)
            val newState = guard.resyncToWallClock()
            val prev = usageRepository.getCheckpoint()
            val cp = (prev ?: FlushCheckpoint(
                lastSeenWallMs = newState.lastSeenWallMs,
                lastSeenElapsedMs = newState.lastSeenElapsedMs,
                lastSeenDate = newState.lastSeenDate,
                lastSeenBootCount = newState.lastSeenBootCount,
                heartbeatElapsedMs = newState.lastSeenElapsedMs,
            )).copy(
                lastSeenWallMs = newState.lastSeenWallMs,
                lastSeenElapsedMs = newState.lastSeenElapsedMs,
                lastSeenDate = newState.lastSeenDate,
                lastSeenBootCount = newState.lastSeenBootCount,
                clockSuspect = false,
                lastMaintenanceSkipReason = null,
            )
            usageRepository.upsertCheckpoint(cp)
            messageFlow.value = "Date tracking re-synced to ${newState.lastSeenDate}"
        }
    }

    fun deleteAllDataNow() {
        executeGated(ProtectedAction.DELETE_ALL_DATA) {
            maintenanceRepository.deleteAllData()
            dataExportManager.cleanupTempExports()
            trackingEngine.onLimitsOrSettingsChanged()
            messageFlow.value = "All local data deleted"
        }
    }

    fun exportData(format: ExportFormat, onShareIntentReady: (Intent) -> Unit) {
        viewModelScope.launch {
            val file = dataExportManager.exportToTempFile(format)
            val uri = dataExportManager.uriForExportFile(file)
            val mime = if (format == ExportFormat.JSON) "application/json" else "text/csv"
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Scrollix Export", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onShareIntentReady(Intent.createChooser(shareIntent, "Export Scrollix Data"))
        }
    }

    private fun executeGated(action: ProtectedAction, block: suspend () -> Unit) {
        val secure = DeviceAuthHelper.isDeviceSecure(context)
        when (settingsGateHolder.gate.requireAuth(action, secure)) {
            GateDecision.Allowed -> viewModelScope.launch {
                settingsGateHolder.gate.executeProtected(action, secure) { block() }
                trackingEngine.onLimitsOrSettingsChanged()
            }
            GateDecision.RequiresBiometric -> {
                pendingAction = action
                pendingBlock = block
                authTick.value += 1
            }
            GateDecision.BlockedNoDeviceLock -> {
                blockedFlow.value = true
            }
        }
    }

    fun clearAuthRequest() {
        pendingAction = null
        pendingBlock = null
        authTick.value += 1
    }

    fun dismissBlocked() {
        blockedFlow.value = false
    }

    fun dismissNotificationsPrompt() {
        promptNotificationsFlow.value = false
    }

    fun onLeaveScreen() {
        settingsGateHolder.gate.invalidateSession()
        pendingAction = null
        pendingBlock = null
    }
}
