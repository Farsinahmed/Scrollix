package com.scrollix.core.data.export

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.scrollix.core.data.repository.BaselineRepository
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.ReportRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.model.Baseline
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.UnlockReason
import com.scrollix.core.model.WeeklyReport
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class ExportPayload(
    val dailyUsage: List<DailyUsage>,
    val unlockReasons: List<UnlockReason>,
    val baselines: List<Baseline>,
    val weeklyReports: List<WeeklyReport>,
    val appLabelsByPackage: Map<String, String> = emptyMap(),
)

@Singleton
class DataExportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usageRepository: UsageRepository,
    private val lockRepository: LockRepository,
    private val baselineRepository: BaselineRepository,
    private val reportRepository: ReportRepository,
) {
    private val json = Json { prettyPrint = true }

    private fun exportDir(): File = File(context.cacheDir, "exports").apply { mkdirs() }

    fun cleanupTempExports() {
        val dir = File(context.cacheDir, "exports")
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    suspend fun exportToTempFile(format: ExportFormat): File {
        cleanupTempExports()
        val appLabels = usageRepository.getTrackedApps().associate { it.packageName to it.label }
        val payload = ExportPayload(
            dailyUsage = usageRepository.getAllUsage(),
            unlockReasons = lockRepository.getAllUnlockReasons(),
            baselines = baselineRepository.getBaselines(),
            weeklyReports = reportRepository.getAll(),
            appLabelsByPackage = appLabels,
        )
        val ext = if (format == ExportFormat.JSON) "json" else "csv"
        val file = File(exportDir(), "scrollix_export.$ext")
        val content = when (format) {
            ExportFormat.JSON -> json.encodeToString(payload)
            ExportFormat.CSV -> formatCsv(payload)
        }
        file.writeText(content)
        return file
    }

    fun uriForExportFile(file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    internal fun formatCsv(payload: ExportPayload): String {
        val sb = StringBuilder()
        sb.appendLine("report_type,date,app,screen_time_min,scrolls_approx,focus_min,saved_min,unlock_reason,note")
        payload.dailyUsage.forEach { u ->
            val effMin = EffectiveUsageCalculator.effectiveForegroundMs(u) / 60_000L
            val appName = payload.appLabelsByPackage[u.packageName]
                ?: com.scrollix.core.model.AppCatalog.findByPackage(u.packageName)?.displayName
                ?: u.packageName
            val appCell = escapeCsvCell("$appName (${u.packageName})")
            sb.appendLine(
                "daily_summary,${escapeCsvCell(u.date)},$appCell,$effMin,${u.scrollCount},,,,",
            )
        }
        payload.unlockReasons.forEach { r ->
            val appName = payload.appLabelsByPackage[r.packageName]
                ?: com.scrollix.core.model.AppCatalog.findByPackage(r.packageName)?.displayName
                ?: r.packageName
            val appCell = escapeCsvCell("$appName (${r.packageName})")
            sb.appendLine(
                "unlock_log,${escapeCsvCell(r.date)},$appCell,,,,,,${escapeCsvCell(r.reason.label)},${escapeCsvCell(r.note ?: "")}",
            )
        }
        payload.weeklyReports.forEach { w ->
            val savedMin = w.savedMs?.let { it / 60_000L }?.toString() ?: ""
            sb.appendLine(
                "weekly_summary,${escapeCsvCell(w.weekStart)},All Tracked Apps,${w.totalMs / 60_000L},${w.scrollsAvoided ?: ""},${w.focusMs / 60_000L},$savedMin,,",
            )
        }
        return sb.toString()
    }

    internal fun escapeCsvCell(raw: String): String {
        val singleLine = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ')
        val trimmedLeading = singleLine.trimStart()
        val neutralized = if (trimmedLeading.isNotEmpty() && trimmedLeading[0] in FORMULA_TRIGGER_CHARS) {
            "'$singleLine"
        } else {
            singleLine
        }
        val escaped = neutralized.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    companion object {
        private val FORMULA_TRIGGER_CHARS = setOf('=', '+', '-', '@', '\t', '\r')
    }
}

enum class ExportFormat {
    CSV,
    JSON,
}
