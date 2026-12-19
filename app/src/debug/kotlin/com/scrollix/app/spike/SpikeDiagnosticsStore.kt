package com.scrollix.app.spike

import android.os.SystemClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.ScrollDirection
import com.scrollix.core.model.ScrollSample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

data class SpikeAppStats(
    val packageName: String,
    val displayName: String,
    val windowStateEvents: Int = 0,
    val scrollEventsTotal: Int = 0,
    val scrollEventsLastMinute: Int = 0,
    val verticalCount: Int = 0,
    val horizontalCount: Int = 0,
    val diagonalCount: Int = 0,
    val unknownCount: Int = 0,
    val minAbsDy: Int? = null,
    val maxAbsDy: Int? = null,
)

data class SpikeUiState(
    val serviceConnected: Boolean = false,
    val scrollEventsEnabled: Boolean = false,
    val activePackage: String? = null,
    val overlayVisible: Boolean = false,
    val perApp: Map<String, SpikeAppStats> = AppCatalog.orderedApps.associate {
        it.packageName to SpikeAppStats(it.packageName, it.displayName)
    },
)

object SpikeDiagnosticsStore {

    private val recentScrollTimestampsByPkg = mutableMapOf<String, ArrayDeque<Long>>()
    private val _state = MutableStateFlow(SpikeUiState())
    val state: StateFlow<SpikeUiState> = _state.asStateFlow()

    fun setServiceConnected(connected: Boolean) {
        _state.update { it.copy(serviceConnected = connected) }
    }

    fun setScrollEventsEnabled(enabled: Boolean) {
        _state.update { it.copy(scrollEventsEnabled = enabled) }
    }

    fun setOverlayVisible(visible: Boolean) {
        _state.update { it.copy(overlayVisible = visible) }
    }

    fun recordWindowState(packageName: String) {
        _state.update { current ->
            val updatedMap = current.perApp.toMutableMap()
            val existing = updatedMap[packageName]
            if (existing != null) {
                updatedMap[packageName] = existing.copy(
                    windowStateEvents = existing.windowStateEvents + 1,
                )
            }
            current.copy(
                activePackage = packageName,
                perApp = updatedMap,
            )
        }
    }

    fun recordScrollSample(sample: ScrollSample) {
        if (!AppCatalog.isSupported(sample.packageName)) return
        val now = SystemClock.elapsedRealtime()
        val direction = classify(sample.dx, sample.dy)
        val absDy = abs(sample.dy)

        val queue = recentScrollTimestampsByPkg.getOrPut(sample.packageName) { ArrayDeque() }
        queue.addLast(now)
        val cutoff = now - 60_000L
        while (queue.isNotEmpty() && queue.first() < cutoff) {
            queue.removeFirst()
        }
        val perMinute = queue.size

        _state.update { current ->
            val updatedMap = current.perApp.toMutableMap()
            val existing = updatedMap[sample.packageName]
                ?: SpikeAppStats(sample.packageName, sample.packageName)
            val newMin = if (absDy > 0) {
                existing.minAbsDy?.let { minOf(it, absDy) } ?: absDy
            } else {
                existing.minAbsDy
            }
            val newMax = if (absDy > 0) {
                existing.maxAbsDy?.let { maxOf(it, absDy) } ?: absDy
            } else {
                existing.maxAbsDy
            }
            updatedMap[sample.packageName] = existing.copy(
                scrollEventsTotal = existing.scrollEventsTotal + 1,
                scrollEventsLastMinute = perMinute,
                verticalCount = existing.verticalCount + if (direction == ScrollDirection.VERTICAL) 1 else 0,
                horizontalCount = existing.horizontalCount + if (direction == ScrollDirection.HORIZONTAL) 1 else 0,
                diagonalCount = existing.diagonalCount + if (direction == ScrollDirection.DIAGONAL) 1 else 0,
                unknownCount = existing.unknownCount + if (direction == ScrollDirection.UNKNOWN) 1 else 0,
                minAbsDy = newMin,
                maxAbsDy = newMax,
            )
            current.copy(perApp = updatedMap)
        }
    }

    fun reset() {
        recentScrollTimestampsByPkg.clear()
        _state.update { current ->
            current.copy(
                perApp = AppCatalog.orderedApps.associate {
                    it.packageName to SpikeAppStats(it.packageName, it.displayName)
                },
            )
        }
    }

    fun formatSummary(overlayLaunchVerified: Boolean): String {
        val snapshot = _state.value
        val sb = StringBuilder()
        sb.appendLine("Scrollix Spike Summary (in-memory session)")
        sb.appendLine("serviceConnected=${snapshot.serviceConnected}, scrollEventsEnabled=${snapshot.scrollEventsEnabled}, overlayLaunchVerified=$overlayLaunchVerified")
        AppCatalog.orderedApps.forEach { app ->
            val stats = snapshot.perApp[app.packageName] ?: return@forEach
            sb.appendLine(
                "${stats.displayName} (${stats.packageName}): " +
                    "windowEvents=${stats.windowStateEvents}, " +
                    "scrollsTotal=${stats.scrollEventsTotal}, " +
                    "scrollsPerMin=${stats.scrollEventsLastMinute}, " +
                    "V=${stats.verticalCount}, H=${stats.horizontalCount}, D=${stats.diagonalCount}, U=${stats.unknownCount}, " +
                    "minAbsDy=${stats.minAbsDy ?: "-"}, maxAbsDy=${stats.maxAbsDy ?: "-"}",
            )
        }
        return sb.toString().trim()
    }

    private fun classify(dx: Int, dy: Int): ScrollDirection {
        val ax = abs(dx)
        val ay = abs(dy)
        return when {
            ax == 0 && ay == 0 -> ScrollDirection.UNKNOWN
            ay > 0 && ay >= 2 * ax -> ScrollDirection.VERTICAL
            ax > 0 && ax > 2 * ay -> ScrollDirection.HORIZONTAL
            else -> ScrollDirection.DIAGONAL
        }
    }
}
