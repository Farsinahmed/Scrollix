package com.scrollix.app.ui.limits

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.auth.SettingsGateHolder
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.CalibrationClassifier
import com.scrollix.core.domain.GateDecision
import com.scrollix.core.domain.ProtectedAction
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.AppSettings
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.TrackedApp
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppLimitRowState(
    val app: TrackedApp,
    val effectiveCountingMode: CountingMode,
)

data class AppLimitsUiState(
    val rows: List<AppLimitRowState> = emptyList(),
    val statusMessage: String? = null,
    val requiresAuthFor: (() -> Unit)? = null,
    val blockedNoDeviceLock: Boolean = false,
)

@HiltViewModel
class AppLimitsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usageRepository: UsageRepository,
    private val settingsDataStore: SettingsDataStore,
    private val trackingEngine: TrackingEngine,
    private val settingsGateHolder: SettingsGateHolder,
) : ViewModel() {

    private val messageFlow = MutableStateFlow<String?>(null)
    private val blockedFlow = MutableStateFlow(false)
    private var pendingAction: ProtectedAction? = null
    private var pendingProtectedBlock: (suspend () -> Unit)? = null
    private val authRequestCounter = MutableStateFlow(0)

    val uiState: StateFlow<AppLimitsUiState> = combine(
        usageRepository.observeTrackedApps(),
        settingsDataStore.settings,
        messageFlow,
        blockedFlow,
        authRequestCounter,
    ) { apps, settings, msg, blocked, _ ->
        val rows = apps.map { app ->
            val rel = settings.perAppReliability[app.packageName]
                ?: AppCatalog.findByPackage(app.packageName)?.defaultReliability
                ?: ScrollReliability.GOOD
            val mode = CalibrationClassifier.resolveCountingMode(
                settings.perAppCountingMode[app.packageName] ?: CountingMode.AUTO,
                rel,
            )
            AppLimitRowState(app, mode)
        }
        val pendingAuthCallback: (() -> Unit)? = pendingProtectedBlock?.let { block ->
            val act = pendingAction ?: ProtectedAction.RAISE_LIMIT
            {
                viewModelScope.launch {
                    settingsGateHolder.gate.grantSession()
                    val res = settingsGateHolder.gate.executeProtected(
                        act,
                        DeviceAuthHelper.isDeviceSecure(context),
                    ) { block() }
                    pendingProtectedBlock = null
                    pendingAction = null
                    authRequestCounter.value += 1
                    if (res.isSuccess) {
                        trackingEngine.onLimitsOrSettingsChanged()
                        messageFlow.value = "Saved"
                    }
                }
            }
        }
        AppLimitsUiState(rows, msg, pendingAuthCallback, blocked)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), AppLimitsUiState())

    fun saveLimits(app: TrackedApp, newTimeMin: Int, newScrollLimit: Int) {
        val safeTime = newTimeMin.coerceIn(1, 720)
        val safeScroll = newScrollLimit.coerceIn(1, 10_000)
        val isRaising = safeTime > app.timeLimitMin || safeScroll > app.scrollLimit

        val writeAction: suspend () -> Unit = {
            usageRepository.updateLimits(app.packageName, safeTime, safeScroll)
            trackingEngine.onLimitsOrSettingsChanged()
        }

        if (!isRaising) {
            viewModelScope.launch {
                settingsGateHolder.gate.executeProtected(ProtectedAction.LOWER_LIMIT, true) {
                    writeAction()
                }
                messageFlow.value = "Limit lowered"
            }
            return
        }

        executeGated(ProtectedAction.RAISE_LIMIT, writeAction)
    }

    fun setAppEnabled(app: TrackedApp, enabled: Boolean) {
        val writeAction: suspend () -> Unit = {
            usageRepository.setAppEnabled(app.packageName, enabled)
            trackingEngine.onLimitsOrSettingsChanged()
        }
        if (enabled) {
            viewModelScope.launch { writeAction() }
        } else {
            executeGated(ProtectedAction.DISABLE_APP, writeAction)
        }
    }

    private fun executeGated(action: ProtectedAction, writeBlock: suspend () -> Unit) {
        val secure = DeviceAuthHelper.isDeviceSecure(context)
        when (settingsGateHolder.gate.requireAuth(action, secure)) {
            GateDecision.Allowed -> viewModelScope.launch {
                settingsGateHolder.gate.executeProtected(action, secure) { writeBlock() }
                messageFlow.value = "Saved"
            }
            GateDecision.RequiresBiometric -> {
                pendingAction = action
                pendingProtectedBlock = writeBlock
                authRequestCounter.value += 1
            }
            GateDecision.BlockedNoDeviceLock -> {
                blockedFlow.value = true
            }
        }
    }

    fun clearAuthRequest() {
        pendingAction = null
        pendingProtectedBlock = null
        authRequestCounter.value += 1
    }

    fun dismissBlocked() {
        blockedFlow.value = false
    }

    fun onLeaveScreen() {
        settingsGateHolder.gate.invalidateSession()
        pendingProtectedBlock = null
    }
}
