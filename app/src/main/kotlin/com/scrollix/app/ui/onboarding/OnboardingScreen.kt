package com.scrollix.app.ui.onboarding

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scrollix.app.R
import com.scrollix.app.ui.components.ScrollixBrandTopBar
import com.scrollix.app.ui.components.WellDoneSproutSticker
import com.scrollix.app.ui.theme.ScrollixColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshPermissions()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = ScrollixColors.CrispBackground,
        topBar = {
            ScrollixBrandTopBar(
                title = "Welcome to Scrollix",
                subtitle = "Setup ${state.stepIndex + 1} of ${OnboardingViewModel.TOTAL_STEPS}",
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LinearProgressIndicator(
                progress = { (state.stepIndex + 1).toFloat() / OnboardingViewModel.TOTAL_STEPS },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(50)),
                color = ScrollixColors.EmeraldPrimary,
                trackColor = ScrollixColors.MintSoft,
            )

            when (state.stepIndex) {
                0 -> DisclosureStep(onAccept = { viewModel.acceptDisclosure() })
                1 -> RestrictedSettingsStep(
                    onOpenAppInfo = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            },
                        )
                    },
                    onNext = { viewModel.setStep(2) },
                )
                2 -> AccessibilityStep(
                    enabled = state.accessibilityEnabled,
                    showGreyedOutHelp = state.showGreyedOutHelp,
                    onOpenAccessibility = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenAppInfo = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            },
                        )
                    },
                    onContinue = {
                        viewModel.markAccessibilityAttempted()
                        viewModel.setStep(3)
                    },
                )
                3 -> UsageAccessStep(
                    granted = state.usageAccessGranted,
                    onOpenUsageAccess = {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    },
                    onNext = { viewModel.setStep(4) },
                )
                4 -> NotificationsStep(
                    granted = state.notificationsGranted,
                    onRequest = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                },
                            )
                        }
                    },
                    onNext = { viewModel.setStep(5) },
                )
                5 -> BatteryOptimizationStep(
                    unrestricted = state.batteryUnrestricted,
                    onOpenBattery = {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    },
                    onNext = { viewModel.setStep(6) },
                )
                6 -> KeepRunningStep(onNext = { viewModel.setStep(7) })
                7 -> DeviceLockStep(
                    isSecure = state.deviceSecure,
                    onOpenSecurity = {
                        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    },
                    onRecheck = { viewModel.refreshPermissions() },
                    onFinish = { viewModel.completeOnboarding(onFinished) },
                )
            }

            if (state.stepIndex > 0) {
                OutlinedButton(
                    onClick = { viewModel.setStep(state.stepIndex - 1) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Back")
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun DisclosureStep(onAccept: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, ScrollixColors.BorderMint),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(id = R.drawable.scrollix_brand_logo),
                contentDescription = "Scrollix brand logo",
                modifier = Modifier.size(88.dp),
                contentScale = ContentScale.Fit,
            )
            Text(
                text = "Mindful Focus & Privacy Disclosure",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = ScrollixColors.InkDark,
            )
            Text(
                "Android delivers window-change events from all apps. Scrollix reads only the app's package name and ignores everything from apps it does not track. No screen content is read.",
                color = ScrollixColors.InkDark,
            )
            Text(
                "What Scrollix reads: eventType, packageName, eventTime, scrollDeltaX, and scrollDeltaY for Instagram, YouTube, Facebook, and Snapchat. In supported web browsers only, Scrollix checks the address bar in memory to detect youtube.com or instagram.com.",
                color = ScrollixColors.InkMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "What Scrollix NEVER collects: non-browser screen content, other websites' URLs, browsing history, usernames, videos watched, or network traffic. Raw URLs are never saved or logged. Without reading feed content, all vertical scrolling in tracked apps is counted as approximate scrolls.",
                color = ScrollixColors.InkMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                WellDoneSproutSticker(size = 28.dp)
                Text("All data stays offline on this device.", fontWeight = FontWeight.Medium, color = ScrollixColors.EmeraldPrimary)
            }
            Button(onClick = onAccept, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Text("I understand and accept")
            }
        }
    }
}

@Composable
private fun RestrictedSettingsStep(onOpenAppInfo: () -> Unit, onNext: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Android 13+ Restricted Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "On Android 13 and later, apps installed from an APK file are blocked from using Accessibility until you allow it. Open App info > three-dot menu > Allow restricted settings, then return here.",
            )
            Button(onClick = onOpenAppInfo, modifier = Modifier.fillMaxWidth()) {
                Text("Open App Info")
            }
            OutlinedButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
                Text("Continue to Accessibility")
            }
        }
    }
}

@Composable
private fun AccessibilityStep(
    enabled: Boolean,
    showGreyedOutHelp: Boolean,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onContinue: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("1. Accessibility Service", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Status: ${if (enabled) "Enabled" else "Not enabled"}")
            Button(onClick = onOpenAccessibility, modifier = Modifier.fillMaxWidth()) {
                Text("Open Accessibility Settings")
            }
            if (showGreyedOutHelp || !enabled) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Is Scrollix greyed out?", fontWeight = FontWeight.SemiBold)
                        Text("On Android 13 and later, apps installed from an APK file are blocked from using Accessibility until you allow it. Open App info > three-dot menu > Allow restricted settings, then return here.")
                        OutlinedButton(onClick = onOpenAppInfo) { Text("Open App Info") }
                    }
                }
            }
            Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
                Text("Next: Usage Access")
            }
        }
    }
}

@Composable
private fun UsageAccessStep(granted: Boolean, onOpenUsageAccess: () -> Unit, onNext: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("2. Usage Access (Optional)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Status: ${if (granted) "Granted (Enhanced time accuracy)" else "Not granted (Standard time accuracy)"}")
            Text("Optional: allows Scrollix to reconcile foreground time for the 4 tracked apps only. If skipped, Scrollix still tracks time using accessibility events.")
            Button(onClick = onOpenUsageAccess, modifier = Modifier.fillMaxWidth()) {
                Text("Open Usage Access Settings")
            }
            OutlinedButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
                Text(if (granted) "Next: Notifications" else "Skip for now")
            }
        }
    }
}

@Composable
private fun NotificationsStep(granted: Boolean, onRequest: () -> Unit, onNext: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("3. Notifications", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Status: ${if (granted) "Allowed" else "Not allowed"}")
            Text("Used for 50/80/90/100% usage warnings, 15-minute break reminders, Sunday weekly reports, and fallback unlock alerts.")
            Button(onClick = onRequest, modifier = Modifier.fillMaxWidth()) {
                Text("Allow Notifications")
            }
            OutlinedButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
                Text("Next: Battery Optimization")
            }
        }
    }
}

@Composable
private fun BatteryOptimizationStep(unrestricted: Boolean, onOpenBattery: () -> Unit, onNext: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("4. Battery Optimization", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Status: ${if (unrestricted) "Unrestricted" else "Optimized (recommended to set Unrestricted)"}")
            Button(onClick = onOpenBattery, modifier = Modifier.fillMaxWidth()) {
                Text("Open Battery Settings")
            }
            OutlinedButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
                Text("Next: Keep Scrollix Running")
            }
        }
    }
}

@Composable
private fun KeepRunningStep(onNext: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Keep Scrollix running", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Some phone brands stop background services by default. For reliable tracking and focus locks:")
            Text("• Set Scrollix battery usage to \"No restrictions\" or \"Unrestricted\".")
            Text("• Allow Auto-start / Background activity if your phone offers it.")
            Text("• Lock Scrollix in the Recents screen if your device supports app pinning/locking.")
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
                Text("Next: Lock Screen Check")
            }
        }
    }
}

@Composable
private fun DeviceLockStep(
    isSecure: Boolean,
    onOpenSecurity: () -> Unit,
    onRecheck: () -> Unit,
    onFinish: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("5. Device Lock Screen Check", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (!isSecure) {
                Text(
                    "No device lock screen detected. Scrollix uses your phone's PIN, pattern, password, or biometric to unlock apps and stores no PIN of its own. Enable a screen lock in Android Settings to continue.",
                    color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenSecurity) { Text("Security Settings") }
                    OutlinedButton(onClick = onRecheck) { Text("Re-check") }
                }
            } else {
                Text("Screen lock verified. You are ready to start!")
                Button(onClick = onFinish, modifier = Modifier.fillMaxWidth()) {
                    Text("Finish Setup")
                }
            }
        }
    }
}
