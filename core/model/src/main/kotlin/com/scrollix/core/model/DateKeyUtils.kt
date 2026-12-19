package com.scrollix.core.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Pure date-key utilities anchored to local calendar dates (`yyyy-MM-dd`).
 */
object DateKeyUtils {

    fun dateKeyFromEpochMillis(
        epochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate().toString()

    fun localHourFromEpochMillis(
        epochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int = Instant.ofEpochMilli(epochMillis).atZone(zoneId).hour

    fun parseDateKey(dateKey: String): LocalDate = LocalDate.parse(dateKey)

    fun formatDateKey(date: LocalDate): String = date.toString()

    fun plusDays(dateKey: String, days: Long): String =
        parseDateKey(dateKey).plusDays(days).toString()

    fun minusDays(dateKey: String, days: Long): String =
        parseDateKey(dateKey).minusDays(days).toString()

    fun daysBetween(startDateKey: String, endDateKey: String): Long =
        ChronoUnit.DAYS.between(parseDateKey(startDateKey), parseDateKey(endDateKey))

    fun weekStartMonday(dateKey: String): String =
        parseDateKey(dateKey)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .toString()

    fun weekEndSunday(weekStartDateKey: String): String =
        plusDays(weekStartDateKey, 6)

    fun maxDateKey(a: String, b: String): String =
        if (parseDateKey(a) >= parseDateKey(b)) a else b

    fun startOfDayEpochMillis(
        dateKey: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long = parseDateKey(dateKey).atStartOfDay(zoneId).toInstant().toEpochMilli()
}
