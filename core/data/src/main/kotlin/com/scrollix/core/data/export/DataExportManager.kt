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
        val payload = ExportPayload(
            dailyUsage = usageRepository.getAllUsage(),
            unlockReasons = lockRepository.getAllUnlockReasons(),
            baselines = baselineRepository.getBaselines(),
            weeklyReports = reportRepository.getAll(),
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
        sb.appendLine("section,date,package_name,effective_ms,accessibility_ms,system_ms,scroll_count,tracking_gap_ms,reason,note")
        payload.dailyUsage.forEach { u ->
            val eff = EffectiveUsageCalculator.effectiveForegroundMs(u)
            sb.appendLine(
                "daily_usage,${escapeCsvCell(u.date)},${escapeCsvCell(u.packageName)},$eff,${u.accessibilityMs},${u.systemMs ?: ""},${u.scrollCount},${u.trackingGapMs},,",
            )
        }
        payload.unlockReasons.forEach { r ->
            val safeNote = escapeCsvCell(r.note ?: "")
            sb.appendLine(
                "unlock_reason,${escapeCsvCell(r.date)},${escapeCsvCell(r.packageName)},,,,,,${escapeCsvCell(r.reason.name)},$safeNote",
            )
        }
        payload.baselines.forEach { b ->
            sb.appendLine(
                "baseline,${escapeCsvCell(b.finalizedOn)},${escapeCsvCell(b.packageName)},${b.avgDailyMs},,,${b.avgDailyScrolls},,,unavailable=${b.unavailable}",
            )
        }
        payload.weeklyReports.forEach { w ->
            sb.appendLine(
                "weekly_report,${escapeCsvCell(w.weekStart)},,${w.totalMs},,,${w.scrollsAvoided ?: ""},,focusMs=${w.focusMs},savedMs=${w.savedMs ?: ""}",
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
