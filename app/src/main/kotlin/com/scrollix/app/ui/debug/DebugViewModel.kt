package com.scrollix.app.ui.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.di.DebugWarningProvider
import com.scrollix.app.tracking.EventDiagnosticsSnapshot
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.CalibrationClassifier
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.AppSettings
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.ScrollThresholdConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DebugUiState(
    val dualServiceDebugWarning: String? = null,
    val scrollEventsEnabled: Boolean = false,
    val deliveredScrollEventsPerMin: Int = 0,
    val selectedPackage: String = AppCatalog.INSTAGRAM_PACKAGE,
    val settings: AppSettings = AppSettings(),
    val calibrationRunning: Boolean = false,
    val calibrationSecondsLeft: Int = 0,
    val calibrationCountedDelta: Int? = null,
    val calibrationResult: ScrollReliability? = null,
    val diagnosticsSecondsLeft: Int = 0,
    val diagnostics: EventDiagnosticsSnapshot = EventDiagnosticsSnapshot(),
)

@HiltViewModel
class DebugViewModel @Inject constructor(
    private val trackingEngine: TrackingEngine,
    private val settingsDataStore: SettingsDataStore,
    private val usageRepository: UsageRepository,
    private val debugWarningProvider: DebugWarningProvider,
    private val wallClock: WallClock,
) : ViewModel() {

    private val selectedPackageFlow = MutableStateFlow(AppCatalog.INSTAGRAM_PACKAGE)
    private val calRunningFlow = MutableStateFlow(false)
    private val calSecFlow = MutableStateFlow(0)
    private val calCountedDeltaFlow = MutableStateFlow<Int?>(null)
    private val calResultFlow = MutableStateFlow<ScrollReliability?>(null)
    private val diagSecFlow = MutableStateFlow(0)

    private var calibrationJob: Job? = null
    private var diagnosticsJob: Job? = null
    private var calStartScrolls: Int = 0

    val uiState: StateFlow<DebugUiState> = combine(
        trackingEngine.liveState,
        settingsDataStore.settings,
        selectedPackageFlow,
        calRunningFlow,
        calSecFlow,
        calCountedDeltaFlow,
        calResultFlow,
        diagSecFlow,
    ) { values ->
        val live = values[0] as com.scrollix.app.tracking.TrackingLiveState
        val settings = values[1] as AppSettings
        val pkg = values[2] as String
        val calRunning = values[3] as Boolean
        val calSec = values[4] as Int
        val calDelta = values[5] as Int?
        val calRes = values[6] as ScrollReliability?
        val diagSec = values[7] as Int

        DebugUiState(
            dualServiceDebugWarning = debugWarningProvider.getDualServiceWarning(),
            scrollEventsEnabled = live.scrollEventsEnabled,
            deliveredScrollEventsPerMin = live.deliveredScrollEventsPerMin,
            selectedPackage = pkg,
            settings = settings,
            calibrationRunning = calRunning,
            calibrationSecondsLeft = calSec,
            calibrationCountedDelta = calDelta,
            calibrationResult = calRes,
            diagnosticsSecondsLeft = diagSec,
            diagnostics = live.diagnostics,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), DebugUiState())

    fun selectPackage(packageName: String) {
        selectedPackageFlow.value = packageName
    }

    fun updateThresholdControls(minDy: Int, allowUnknown: Boolean) {
        val pkg = selectedPackageFlow.value
        viewModelScope.launch {
            settingsDataStore.setPerAppMinVerticalDelta(pkg, minDy.coerceIn(1, 500))
            settingsDataStore.setPerAppAllowUnknownDirection(pkg, allowUnknown)
        }
    }

    fun resetThresholds() {
        val pkg = selectedPackageFlow.value
        viewModelScope.launch {
            settingsDataStore.resetPerAppScrollThresholds(pkg)
        }
    }

    fun simulateScrolls(count: Int) {
        trackingEngine.simulateScrollBurst(selectedPackageFlow.value, count)
    }

    fun startCalibration() {
        val pkg = selectedPackageFlow.value
        calibrationJob?.cancel()
        calResultFlow.value = null
        calCountedDeltaFlow.value = null
        calRunningFlow.value = true
        calSecFlow.value = 20

        calibrationJob = viewModelScope.launch {
            val today = DateKeyUtils.dateKeyFromEpochMillis(wallClock.nowMs(), wallClock.zone())
            val startRow = usageRepository.getUsageForDate(today).firstOrNull { it.packageName == pkg }
            calStartScrolls = (startRow?.scrollCount ?: 0) + (trackingEngine.liveState.value.liveScrollCounts[pkg] ?: 0)

            for (sec in 20 downTo 1) {
                calSecFlow.value = sec
                delay(1_000L)
            }
            calSecFlow.value = 0
            calRunningFlow.value = false

            val endRow = usageRepository.getUsageForDate(today).firstOrNull { it.packageName == pkg }
            val endScrolls = (endRow?.scrollCount ?: 0) + (trackingEngine.liveState.value.liveScrollCounts[pkg] ?: 0)
            calCountedDeltaFlow.value = (endScrolls - calStartScrolls).coerceAtLeast(0)
        }
    }

    fun submitRealCalibrationCount(realCount: Int) {
        val counted = calCountedDeltaFlow.value ?: return
        val pkg = selectedPackageFlow.value
        val classification = CalibrationClassifier.classify(counted, realCount)
        calResultFlow.value = classification
        viewModelScope.launch {
            settingsDataStore.setPerAppReliability(pkg, classification)
            trackingEngine.onLimitsOrSettingsChanged()
        }
    }

    fun startEventDiagnostics() {
        val pkg = selectedPackageFlow.value
        diagnosticsJob?.cancel()
        trackingEngine.startEventDiagnostics(pkg)
        diagSecFlow.value = 20
        diagnosticsJob = viewModelScope.launch {
            for (sec in 20 downTo 1) {
                diagSecFlow.value = sec
                delay(1_000L)
            }
            diagSecFlow.value = 0
            trackingEngine.stopEventDiagnostics()
        }
    }
}
