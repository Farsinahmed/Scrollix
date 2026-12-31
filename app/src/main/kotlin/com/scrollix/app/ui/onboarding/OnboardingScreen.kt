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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.scrollix.app.ui.components.FocusShieldSticker
import com.scrollix.app.ui.components.ScrollixBrandTopBar
import com.scrollix.app.ui.components.WellDoneSproutSticker
import com.scrollix.app.ui.theme.ScrollixColors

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
                subtitle = "Step ${state.stepIndex + 1} of ${OnboardingViewModel.TOTAL_STEPS}",
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LinearProgressIndicator(
                progress = { (state.stepIndex + 1).toFloat() / OnboardingViewModel.TOTAL_STEPS },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = ScrollixColors.EmeraldPrimary,
                trackColor = ScrollixColors.MintSoft,
            )

            if (state.stepIndex == 0) {
                DisclosureStep(onAccept = { viewModel.acceptDisclosure() })
            } else {
                PermissionsChecklistStep(
                    state = state,
                    onAllowAccessibility = {
                        viewModel.markAccessibilityRequested()
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenRestrictedAppInfo = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            },
                        )
                    },
                    onAllowNotifications = {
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
                    onAllowDeviceLock = {
                        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    },
                    onAllowUsageAccess = {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    },
                    onAllowBattery = {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    },
                    onFinish = { viewModel.completeOnboarding(onFinished) },
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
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
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(id = R.drawable.scrollix_brand_logo),
                contentDescription = "Scrollix brand logo",
                modifier = Modifier.size(84.dp),
                contentScale = ContentScale.Fit,
            )
            Text(
                text = "Mindful Focus & Privacy",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = ScrollixColors.InkDark,
            )
            Text(
                text = "Android delivers window-change events from all apps. Scrollix reads only the app's package name and ignores everything from apps it does not track. No screen content is read.",
                style = MaterialTheme.typography.bodyMedium,
                color = ScrollixColors.InkDark,
            )
            Text(
                text = "Scrollix checks scroll deltas and package events for Instagram, YouTube, Facebook, Snapchat, plus in-memory browser address matching for youtube.com and instagram.com. Raw URLs, feeds, and personal content are never read or saved.",
                style = MaterialTheme.typography.bodySmall,
                color = ScrollixColors.InkMuted,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                WellDoneSproutSticker(size = 28.dp)
                Text(
                    text = "100% offline. All data stays on this device.",
                    fontWeight = FontWeight.Medium,
                    color = ScrollixColors.EmeraldPrimary,
                )
            }
            Button(
                onClick = onAccept,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Continue")
            }
        }
    }
}

@Composable
private fun PermissionsChecklistStep(
    state: OnboardingUiState,
    onAllowAccessibility: () -> Unit,
    onOpenRestrictedAppInfo: () -> Unit,
    onAllowNotifications: () -> Unit,
    onAllowDeviceLock: () -> Unit,
    onAllowUsageAccess: () -> Unit,
    onAllowBattery: () -> Unit,
    onFinish: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = ScrollixColors.MintSoft),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, ScrollixColors.BorderMint),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FocusShieldSticker(size = 42.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Essential Permissions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ScrollixColors.InkDark,
                    )
                    Text(
                        text = "Grant access now or later whenever a feature needs it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrollixColors.InkMuted,
                    )
                }
            }
        }

        PermissionChecklistRow(
            title = "Accessibility Service",
            reason = "Counts short-video scrolling and shows Focus lock popups. Turn on \"Use Scrollix\" only — leave Android's \"Scrollix shortcut\" toggle off.",
            granted = state.accessibilityEnabled,
            actionLabel = "Allow",
            onAction = onAllowAccessibility,
            helperContent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.accessibilityEnabled && state.showRestrictedHelp) {
                {
                    TextButton(
                        onClick = onOpenRestrictedAppInfo,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) {
                        Text(
                            text = "Greyed out from APK? Open App Info > Allow restricted settings",
                            style = MaterialTheme.typography.labelSmall,
                            color = ScrollixColors.EmeraldPrimary,
                        )
                    }
                }
            } else {
                null
            },
        )

        PermissionChecklistRow(
            title = "Notifications",
            reason = "Delivers usage warnings, break nudges, and unlock alerts.",
            granted = state.notificationsGranted,
            actionLabel = "Allow",
            onAction = onAllowNotifications,
        )

        PermissionChecklistRow(
            title = "Device Screen Lock",
            reason = "Verifies your phone PIN, pattern, or biometric before unlocking.",
            granted = state.deviceSecure,
            actionLabel = "Set Lock",
            onAction = onAllowDeviceLock,
        )

        PermissionChecklistRow(
            title = "Unrestricted Battery",
            reason = "Recommended so background tracking stays uninterrupted.",
            granted = state.batteryUnrestricted,
            actionLabel = "Allow",
            onAction = onAllowBattery,
        )

        PermissionChecklistRow(
            title = "Usage Access (Optional)",
            reason = "Improves foreground screen-time accuracy across tracked apps.",
            granted = state.usageAccessGranted,
            actionLabel = "Allow",
            onAction = onAllowUsageAccess,
        )

        Spacer(modifier = Modifier.height(2.dp))

        Button(
            onClick = onFinish,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text("Finish Setup", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun PermissionChecklistRow(
    title: String,
    reason: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    helperContent: (@Composable () -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(
            width = 1.dp,
            color = if (granted) ScrollixColors.MintAccent else ScrollixColors.BorderMint,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = ScrollixColors.InkDark,
                        )
                        Surface(
                            color = if (granted) ScrollixColors.MintSoft else Color(0xFFF3F4F6),
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                text = if (granted) "Allowed" else "Pending",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (granted) ScrollixColors.EmeraldPrimary else ScrollixColors.InkMuted,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrollixColors.InkMuted,
                    )
                }
                if (!granted) {
                    Button(
                        onClick = onAction,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ScrollixColors.EmeraldPrimary,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(actionLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            helperContent?.invoke()
        }
    }
}
