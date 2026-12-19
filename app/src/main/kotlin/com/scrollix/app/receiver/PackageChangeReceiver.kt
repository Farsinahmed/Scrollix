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
        if (intent == null) return
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (AppCatalog.isSupported(pkg)) {
            trackingEngine.onLimitsOrSettingsChanged()
        }
    }
}
