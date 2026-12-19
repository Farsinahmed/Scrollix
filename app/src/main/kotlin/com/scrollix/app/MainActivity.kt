package com.scrollix.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import com.scrollix.app.spike.SpikeBridge
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    private var launchedFromOverlay by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchedFromOverlay = intent?.getBooleanExtra(EXTRA_FROM_SPIKE_OVERLAY, false) == true
        setContent {
            MaterialTheme {
                SpikeBridge.SpikeContent(onLaunchUnlockFromOverlay = launchedFromOverlay)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchedFromOverlay = intent.getBooleanExtra(EXTRA_FROM_SPIKE_OVERLAY, false)
    }

    companion object {
        const val EXTRA_FROM_SPIKE_OVERLAY = "extra_from_spike_overlay"
    }
}
