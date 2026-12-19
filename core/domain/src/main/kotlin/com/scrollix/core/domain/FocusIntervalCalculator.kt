package com.scrollix.core.domain

import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.LockedInterval
import java.time.ZoneId

/**
 * Splits locked intervals at local midnight and merges overlapping intervals across apps for focus hours.
 */
object FocusIntervalCalculator {

    fun splitAcrossMidnight(
        packageName: String,
        startTs: Long,
        endTs: Long,
        zoneId: ZoneId,
    ): List<LockedInterval> {
        if (endTs <= startTs) return emptyList()
        val result = mutableListOf<LockedInterval>()
        var cursor = startTs
        while (cursor < endTs) {
            val dateKey = DateKeyUtils.dateKeyFromEpochMillis(cursor, zoneId)
            val nextDayKey = DateKeyUtils.plusDays(dateKey, 1)
            val nextMidnight = DateKeyUtils.startOfDayEpochMillis(nextDayKey, zoneId)
            val segmentEnd = minOf(endTs, nextMidnight)
            if (segmentEnd > cursor) {
                result.add(
                    LockedInterval(
                        packageName = packageName,
                        date = dateKey,
                        startTs = cursor,
                        endTs = segmentEnd,
                    ),
                )
            }
            cursor = segmentEnd
        }
        return result
    }

    fun computeDailyUnionFocusMs(
        intervals: List<LockedInterval>,
        dateKey: String,
        openIntervalClipTs: Long?,
        zoneId: ZoneId,
    ): Long {
        val dayStart = DateKeyUtils.startOfDayEpochMillis(dateKey, zoneId)
        val dayEnd = DateKeyUtils.startOfDayEpochMillis(DateKeyUtils.plusDays(dateKey, 1), zoneId)

        val ranges = intervals.mapNotNull { interval ->
            val rawEnd = if (interval.endTs == 0L) (openIntervalClipTs ?: return@mapNotNull null) else interval.endTs
            val clippedStart = maxOf(interval.startTs, dayStart)
            val clippedEnd = minOf(rawEnd, dayEnd)
            if (clippedEnd > clippedStart) clippedStart to clippedEnd else null
        }.sortedBy { it.first }

        if (ranges.isEmpty()) return 0L

        var totalMs = 0L
        var curStart = ranges.first().first
        var curEnd = ranges.first().second

        for (i in 1 until ranges.size) {
            val (nextStart, nextEnd) = ranges[i]
            if (nextStart <= curEnd) {
                curEnd = maxOf(curEnd, nextEnd)
            } else {
                totalMs += curEnd - curStart
                curStart = nextStart
                curEnd = nextEnd
            }
        }
        totalMs += curEnd - curStart
        return totalMs
    }
}
