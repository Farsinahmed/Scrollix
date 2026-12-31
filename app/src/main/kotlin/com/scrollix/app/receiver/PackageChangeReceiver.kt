package com.scrollix.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.core.model.AppCatalog
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class PackageChangeReceiver : BroadcastReceiver() {

    @Inject
    lateinit var trackingEngine: TrackingEngine

    override fun onReceive(context: Context?, intent: Intent?) {
        handlePackageChangeIntent(
            intent = intent,
            isTrackedPackage = { pkg -> trackingEngine.isPackageTracked(pkg) },
        ) {
            trackingEngine.onLimitsOrSettingsChanged()
        }
    }

    internal fun handlePackageChangeIntent(
        intent: Intent?,
        isTrackedPackage: (String) -> Boolean = AppCatalog::isSupported,
        onSupportedPackageChanged: () -> Unit,
    ) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action != Intent.ACTION_PACKAGE_REMOVED && action != Intent.ACTION_PACKAGE_FULLY_REMOVED) return
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (isTrackedPackage(pkg)) {
            onSupportedPackageChanged()
        }
    }
}
