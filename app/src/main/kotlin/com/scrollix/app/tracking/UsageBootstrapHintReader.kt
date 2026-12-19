package com.scrollix.app.tracking

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import com.scrollix.core.domain.RawUsageEvent
import com.scrollix.core.domain.RawUsageEventType
import com.scrollix.core.domain.UsageStatsReconciler
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.BootstrapHint
import com.scrollix.core.model.DateKeyUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UsageBootstrapHintReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val wallClock: WallClock,
) {
    fun hasUsageAccessPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    @Suppress("DEPRECATION")
    private fun isForegroundUsageEvent(type: Int): Boolean =
        type == UsageEvents.Event.ACTIVITY_RESUMED || type == UsageEvents.Event.MOVE_TO_FOREGROUND

    @Suppress("DEPRECATION")
    private fun isBackgroundUsageEvent(type: Int): Boolean =
        type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.MOVE_TO_BACKGROUND

    /**
     * Queries only the last 60 minutes in memory to identify the current foreground package on UNKNOWN bootstrap.
     * Any non-supported package name is discarded immediately and never stored or logged.
     */
    fun readBootstrapHint(): BootstrapHint {
        if (!hasUsageAccessPermission()) return BootstrapHint.None
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return BootstrapHint.None

        val now = wallClock.nowMs()
        val start = (now - BOOTSTRAP_LOOKBACK_MS).coerceAtLeast(0L)
        val usageEvents = runCatching { usm.queryEvents(start, now) }.getOrNull() ?: return BootstrapHint.None

        val event = UsageEvents.Event()
        var lastPkgSupported: String? = null
        var lastIsForeground = false
        var lastTs = -1L

        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val type = event.eventType
            val isFg = isForegroundUsageEvent(type)
            val isBg = isBackgroundUsageEvent(type)
            if (!isFg && !isBg) continue

            if (event.timeStamp >= lastTs) {
                lastTs = event.timeStamp
                lastIsForeground = isFg
                val pkg = event.packageName
                lastPkgSupported = if (AppCatalog.isSupported(pkg)) pkg else null
            }
        }

        if (!lastIsForeground || lastTs < 0L) return BootstrapHint.None
        val supported = lastPkgSupported
        return if (supported != null) {
            BootstrapHint.Supported(supported)
        } else {
            BootstrapHint.OtherApp
        }
    }

    fun queryDailyForegroundMs(
        effectiveDate: String,
        clockSuspect: Boolean,
    ): Map<String, Long> {
        if (clockSuspect || !hasUsageAccessPermission()) return emptyMap()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyMap()

        val zone = wallClock.zone()
        val windowStart = DateKeyUtils.startOfDayEpochMillis(effectiveDate, zone)
        val now = wallClock.nowMs()
        if (now <= windowStart) return emptyMap()

        val usageEvents = runCatching { usm.queryEvents(windowStart, now) }.getOrNull() ?: return emptyMap()
        val collected = mutableListOf<RawUsageEvent>()
        val event = UsageEvents.Event()
        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val pkg = event.packageName ?: continue
            // Drop everything outside the 4 supported packages immediately.
            if (!AppCatalog.isSupported(pkg)) continue
            val rawType = when {
                isForegroundUsageEvent(event.eventType) -> RawUsageEventType.FOREGROUND
                isBackgroundUsageEvent(event.eventType) -> RawUsageEventType.BACKGROUND
                else -> continue
            }
            collected.add(RawUsageEvent(pkg, rawType, event.timeStamp))
        }
        return UsageStatsReconciler.computeForegroundMsByPackage(
            events = collected,
            windowStartMs = windowStart,
            windowEndMs = now,
            clockSuspect = false,
        )
    }

    companion object {
        const val BOOTSTRAP_LOOKBACK_MS = 60 * 60_000L
    }
}
