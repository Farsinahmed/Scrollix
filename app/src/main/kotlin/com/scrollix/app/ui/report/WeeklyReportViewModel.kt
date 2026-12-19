package com.scrollix.app.ui.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.MaintenanceRepository
import com.scrollix.core.data.repository.ReportRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.BaselineCalculator
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.domain.WallClock
import com.scrollix.core.domain.WeeklyReportCalculator
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.WeeklyReport
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DailyBarPoint(
    val dayLabel: String,
    val minutes: Float,
)

data class WeeklyReportUiState(
    val currentReport: WeeklyReport? = null,
    val previousReport: WeeklyReport? = null,
    val selectedPreviousWeek: Boolean = false,
    val observeOnly: Boolean = false,
    val baselineDayNumber: Int = 1,
    val dailyBars: List<DailyBarPoint> = emptyList(),
) {
    val activeReport: WeeklyReport?
        get() = if (selectedPreviousWeek) previousReport else currentReport
}

@HiltViewModel
class WeeklyReportViewModel @Inject constructor(
    private val reportRepository: ReportRepository,
    private val maintenanceRepository: MaintenanceRepository,
    private val usageRepository: UsageRepository,
    private val settingsDataStore: SettingsDataStore,
    private val wallClock: WallClock,
) : ViewModel() {

    private val selectedPrevious = MutableStateFlow(false)
    private val dailyBarsFlow = MutableStateFlow<List<DailyBarPoint>>(emptyList())

    val uiState: StateFlow<WeeklyReportUiState> = combine(
        reportRepository.observeLatestTwo(),
        settingsDataStore.settings,
        selectedPrevious,
        dailyBarsFlow,
    ) { reports, settings, isPrev, bars ->
        val zone = wallClock.zone()
        val today = DateKeyUtils.dateKeyFromEpochMillis(wallClock.nowMs(), zone)
        val currentWeekStart = DateKeyUtils.weekStartMonday(today)
        val current = reports.firstOrNull { it.weekStart == currentWeekStart } ?: reports.firstOrNull()
        val prev = reports.firstOrNull { it.weekStart != current?.weekStart }
        val observeOnly = BaselineCalculator.isObserveOnly(
            today, settings.installDateKey, settings.installTimestampMs, settings.skipObserveBaseline, zone,
        )
        val dayNum = if (settings.installDateKey.isNotBlank()) {
            BaselineCalculator.collectingDayNumber(today, settings.installDateKey, settings.installTimestampMs, zone)
        } else {
            1
        }
        WeeklyReportUiState(
            currentReport = current,
            previousReport = prev,
            selectedPreviousWeek = isPrev,
            observeOnly = observeOnly,
            baselineDayNumber = dayNum,
            dailyBars = bars,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), WeeklyReportUiState())

    init {
        refreshReport()
    }

    fun selectWeek(previous: Boolean) {
        selectedPrevious.value = previous
        loadBarsForWeek()
    }

    fun refreshReport() {
        viewModelScope.launch {
            runCatching { maintenanceRepository.getOrGenerateCurrentWeekReport() }
            loadBarsForWeek()
        }
    }

    private fun loadBarsForWeek() {
        viewModelScope.launch {
            val today = DateKeyUtils.dateKeyFromEpochMillis(wallClock.nowMs(), wallClock.zone())
            val curStart = DateKeyUtils.weekStartMonday(today)
            val weekStart = if (selectedPrevious.value) DateKeyUtils.minusDays(curStart, 7) else curStart
            val weekEnd = DateKeyUtils.weekEndSunday(weekStart)
            val rows = usageRepository.getUsageRange(weekStart, weekEnd)
            val labels = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
            val byDate = rows.groupBy { it.date }
            dailyBarsFlow.value = (0L..6L).map { offset ->
                val d = DateKeyUtils.plusDays(weekStart, offset)
                val min = (byDate[d]?.sumOf { EffectiveUsageCalculator.effectiveForegroundMs(it) } ?: 0L) / 60_000f
                DailyBarPoint(labels[offset.toInt()], min)
            }
        }
    }
}
