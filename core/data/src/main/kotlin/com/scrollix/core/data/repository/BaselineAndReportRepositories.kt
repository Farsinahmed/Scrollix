package com.scrollix.core.data.repository

import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.database.entity.BaselineEntity
import com.scrollix.core.database.entity.WeeklyReportEntity
import com.scrollix.core.model.Baseline
import com.scrollix.core.model.WeeklyReport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BaselineRepository @Inject constructor(
    private val database: ScrollixDatabase,
) {
    private val baselineDao = database.baselineDao()

    fun observeBaselines(): Flow<List<Baseline>> =
        baselineDao.observeAll().map { list -> list.map { it.toModel() } }

    suspend fun getBaselines(): List<Baseline> =
        baselineDao.getAll().map { it.toModel() }

    suspend fun saveBaselines(baselines: List<Baseline>) {
        if (baselines.isEmpty()) return
        baselineDao.upsertAll(baselines.map { BaselineEntity.fromModel(it) })
    }
}

@Singleton
class ReportRepository @Inject constructor(
    private val database: ScrollixDatabase,
) {
    private val weeklyReportDao = database.weeklyReportDao()

    fun observeLatestTwo(): Flow<List<WeeklyReport>> =
        weeklyReportDao.observeLatestTwo().map { list -> list.map { it.toModel() } }

    suspend fun getLatestTwo(): List<WeeklyReport> =
        weeklyReportDao.getLatestTwo().map { it.toModel() }

    suspend fun getAll(): List<WeeklyReport> =
        weeklyReportDao.getAll().map { it.toModel() }

    suspend fun getByWeekStart(weekStart: String): WeeklyReport? =
        weeklyReportDao.getByWeekStart(weekStart)?.toModel()

    suspend fun saveAndTrim(report: WeeklyReport) {
        weeklyReportDao.upsert(WeeklyReportEntity.fromModel(report))
        weeklyReportDao.trimToLatestTwo()
    }
}
