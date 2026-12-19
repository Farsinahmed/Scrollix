package com.scrollix.app.di

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.scrollix.app.ScrollixAccessibilityService
import com.scrollix.app.spike.SpikeAccessibilityService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DebugWarningProviderImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DebugWarningProvider {

    override fun getDualServiceWarning(): String? {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
        return warningIfBothEnabled(enabled, context.packageName)
    }

    companion object {
        const val DUAL_SERVICE_WARNING =
            "Both the spike service and the real service are on. Turn one off to avoid double counting."

        fun warningIfBothEnabled(
            enabledServicesRaw: String?,
            packageName: String,
        ): String? {
            if (enabledServicesRaw.isNullOrBlank()) return null
            val realShort = ComponentName(packageName, ScrollixAccessibilityService::class.java.name).flattenToShortString()
            val realFull = ComponentName(packageName, ScrollixAccessibilityService::class.java.name).flattenToString()
            val spikeShort = ComponentName(packageName, SpikeAccessibilityService::class.java.name).flattenToShortString()
            val spikeFull = ComponentName(packageName, SpikeAccessibilityService::class.java.name).flattenToString()

            val entries = enabledServicesRaw.split(':').map { it.trim() }.toSet()
            val realOn = realShort in entries || realFull in entries
            val spikeOn = spikeShort in entries || spikeFull in entries
            return if (realOn && spikeOn) DUAL_SERVICE_WARNING else null
        }
    }
}
