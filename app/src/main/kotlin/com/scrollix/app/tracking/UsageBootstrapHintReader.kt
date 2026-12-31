package com.scrollix.app.tracking

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import android.provider.Settings
import com.scrollix.core.domain.RawUsageEvent
import com.scrollix.core.domain.RawUsageEventType
import com.scrollix.core.domain.UsageStatsReconciler
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.BootstrapHint
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.NeutralWindowConfig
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
        type == UsageEvents.Event.ACTIVITY_PAUSED ||
            type == UsageEvents.Event.MOVE_TO_BACKGROUND ||
            type == UsageEvents.Event.ACTIVITY_STOPPED

    private fun isScreenOrLockCloseEvent(type: Int): Boolean =
        type == UsageEvents.Event.SCREEN_NON_INTERACTIVE ||
            type == UsageEvents.Event.KEYGUARD_SHOWN

    private fun resolveActiveImePackage(): String? =
        runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()?.substringBefore('/')?.takeIf { it.isNotBlank() }

    /**
     * Queries only the last 60 minutes in memory to identify the current foreground package on UNKNOWN bootstrap.
     * Any non-supported package name is discarded immediately and never stored or logged.
     */
    fun readBootstrapHint(
        trackedPackages: Set<String> = AppCatalog.supportedPackages,
    ): BootstrapHint {
        if (!hasUsageAccessPermission()) return BootstrapHint.None
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return BootstrapHint.None

        val now = wallClock.nowMs()
        val start = (now - BOOTSTRAP_LOOKBACK_MS).coerceAtLeast(0L)
        val usageEvents = runCatching { usm.queryEvents(start, now) }.getOrNull() ?: return BootstrapHint.None
        val activeIme = resolveActiveImePackage()

        val event = UsageEvents.Event()
        var lastPkgSupported: String? = null
        var lastIsForeground = false
        var lastTs = -1L

        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val type = event.eventType
            if (isScreenOrLockCloseEvent(type)) {
                if (event.timeStamp >= lastTs) {
                    lastTs = event.timeStamp
                    lastIsForeground = false
                    lastPkgSupported = null
                }
                continue
            }

            val isFg = isForegroundUsageEvent(type)
            val isBg = isBackgroundUsageEvent(type)
            if (!isFg && !isBg) continue

            val pkg = event.packageName
            if (NeutralWindowConfig.isNeutralPackage(pkg, activeIme)) continue

            if (event.timeStamp >= lastTs) {
                lastTs = event.timeStamp
                lastIsForeground = isFg
                lastPkgSupported = if (pkg != null && pkg in trackedPackages) pkg else null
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
        closeOpenAtWindowEnd: Boolean = true,
        trackedPackages: Set<String> = AppCatalog.supportedPackages,
    ): Map<String, Long> {
        if (clockSuspect || !hasUsageAccessPermission()) return emptyMap()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyMap()

        val zone = wallClock.zone()
        val windowStart = DateKeyUtils.startOfDayEpochMillis(effectiveDate, zone)
        val now = wallClock.nowMs()
        if (now <= windowStart) return emptyMap()

        val usageEvents = runCatching { usm.queryEvents(windowStart, now) }.getOrNull() ?: return emptyMap()
        val activeIme = resolveActiveImePackage()
        val collected = mutableListOf<RawUsageEvent>()
        val event = UsageEvents.Event()
        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val type = event.eventType
            val ts = event.timeStamp
            if (isScreenOrLockCloseEvent(type)) {
                collected.add(RawUsageEvent(UsageStatsReconciler.BOUNDARY_PACKAGE, RawUsageEventType.BOUNDARY_CLOSE, ts))
                continue
            }
            val pkg = event.packageName ?: continue
            if (pkg in trackedPackages) {
                val rawType = when {
                    isForegroundUsageEvent(type) -> RawUsageEventType.FOREGROUND
                    isBackgroundUsageEvent(type) -> RawUsageEventType.BACKGROUND
                    else -> continue
                }
                collected.add(RawUsageEvent(pkg, rawType, ts))
            } else if (isForegroundUsageEvent(type) && !NeutralWindowConfig.isNeutralPackage(pkg, activeIme)) {
                // Other non-neutral apps entering foreground end any active tracked session without keeping their package name.
                collected.add(RawUsageEvent(UsageStatsReconciler.BOUNDARY_PACKAGE, RawUsageEventType.BOUNDARY_CLOSE, ts))
            }
        }
        return UsageStatsReconciler.computeForegroundMsByPackage(
            events = collected,
            windowStartMs = windowStart,
            windowEndMs = now,
            clockSuspect = false,
            closeOpenAtWindowEnd = closeOpenAtWindowEnd,
            supportedPackages = trackedPackages,
        )
    }

    companion object {
        const val BOOTSTRAP_LOOKBACK_MS = 60 * 60_000L
    }
}
