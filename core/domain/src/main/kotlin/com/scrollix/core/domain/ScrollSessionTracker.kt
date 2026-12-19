package com.scrollix.core.domain

import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.ScrollSession

/**
 * Groups continuous scroll or foreground activity and triggers 15-minute break reminders with 10-minute snooze.
 */
class ScrollSessionTracker {

    private var openPackage: String? = null
    private var openDateKey: String? = null
    private var sessionStartWallTs: Long = 0L
    private var sessionStartElapsedMs: Long = 0L
    private var lastActivityElapsedMs: Long = 0L
    private var sessionScrolls: Int = 0
    private var snoozedUntilElapsedMs: Long = 0L

    data class SessionTickResult(
        val triggerBreakReminder: Boolean = false,
        val closedSession: ScrollSession? = null,
    )

    fun onActivity(
        packageName: String,
        dateKey: String,
        nowWallTs: Long,
        nowElapsedMs: Long,
        countedScrolls: Int,
        gapThresholdMs: Long,
        breakIntervalMs: Long,
    ): SessionTickResult {
        var closed: ScrollSession? = null
        if (openPackage != null && openPackage != packageName) {
            closed = closeSession(nowWallTs)
        }

        if (openPackage != null && (nowElapsedMs - lastActivityElapsedMs) > gapThresholdMs) {
            closed = closeSession(nowWallTs)
        }

        if (openPackage == null) {
            openPackage = packageName
            openDateKey = dateKey
            sessionStartWallTs = nowWallTs
            sessionStartElapsedMs = nowElapsedMs
            sessionScrolls = 0
        }

        lastActivityElapsedMs = nowElapsedMs
        sessionScrolls += countedScrolls

        val duration = nowElapsedMs - sessionStartElapsedMs
        val shouldWarn = duration >= breakIntervalMs && nowElapsedMs >= snoozedUntilElapsedMs
        return SessionTickResult(
            triggerBreakReminder = shouldWarn,
            closedSession = closed,
        )
    }

    fun checkForegroundDurationBreak(
        nowElapsedMs: Long,
        breakIntervalMs: Long,
    ): Boolean {
        if (openPackage == null) return false
        val duration = nowElapsedMs - sessionStartElapsedMs
        return duration >= breakIntervalMs && nowElapsedMs >= snoozedUntilElapsedMs
    }

    fun snoozeBreak(nowElapsedMs: Long, snoozeMin: Int) {
        snoozedUntilElapsedMs = nowElapsedMs + snoozeMin * 60_000L
    }

    fun closeSession(endWallTs: Long): ScrollSession? {
        val pkg = openPackage ?: return null
        val date = openDateKey ?: return null
        val result = if (endWallTs >= sessionStartWallTs) {
            ScrollSession(
                packageName = pkg,
                date = date,
                startTs = sessionStartWallTs,
                endTs = endWallTs,
                scrollCount = sessionScrolls,
            )
        } else {
            null
        }
        discardOpenSession()
        return result
    }

    fun discardOpenSession() {
        openPackage = null
        openDateKey = null
        sessionStartWallTs = 0L
        sessionStartElapsedMs = 0L
        lastActivityElapsedMs = 0L
        sessionScrolls = 0
    }

    fun snapshotOpenPackage(): String? = openPackage
    fun snapshotStartWallTs(): Long = sessionStartWallTs
    fun snapshotStartElapsedMs(): Long = sessionStartElapsedMs
    fun snapshotScrolls(): Int = sessionScrolls
}

object CalibrationClassifier {
    fun classify(countedScrolls: Int, realScrolls: Int): ScrollReliability {
        if (realScrolls <= 0) return ScrollReliability.UNRELIABLE
        val ratio = countedScrolls.toDouble() / realScrolls.toDouble()
        return when {
            ratio < 0.5 || ratio > 2.0 -> ScrollReliability.UNRELIABLE
            ratio < 0.8 || ratio > 1.25 -> ScrollReliability.APPROXIMATE
            else -> ScrollReliability.GOOD
        }
    }

    fun resolveCountingMode(
        configuredMode: CountingMode,
        reliability: ScrollReliability,
    ): CountingMode = when (configuredMode) {
        CountingMode.SCROLL_AND_TIME -> CountingMode.SCROLL_AND_TIME
        CountingMode.TIME_ONLY -> CountingMode.TIME_ONLY
        CountingMode.AUTO ->
            if (reliability == ScrollReliability.UNRELIABLE) CountingMode.TIME_ONLY else CountingMode.SCROLL_AND_TIME
    }

    fun effectiveReliability(
        calibratedReliability: ScrollReliability?,
        allowUnknownDirection: Boolean,
        sawUnknownSamples: Boolean,
        defaultReliability: ScrollReliability,
    ): ScrollReliability {
        if (calibratedReliability != null) return calibratedReliability
        if (allowUnknownDirection && sawUnknownSamples) return ScrollReliability.APPROXIMATE
        return defaultReliability
    }
}
