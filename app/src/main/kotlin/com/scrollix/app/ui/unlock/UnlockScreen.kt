package com.scrollix.app.ui.unlock

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.components.AppBrandIcon
import com.scrollix.app.ui.components.FocusShieldSticker
import com.scrollix.app.ui.components.ScrollixBrandTopBar
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.model.UnlockFlowState
import com.scrollix.core.model.UnlockReasonType

@Composable
fun UnlockScreen(
    viewModel: UnlockViewModel,
    onCancelToHome: () -> Unit,
    onUnlockedLaunchApp: (String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()

    var selectedReason by remember { mutableStateOf<UnlockReasonType?>(null) }
    var otherNote by remember { mutableStateOf("") }
    var authPromptActive by remember { mutableStateOf(false) }
    val latestFlowState by rememberUpdatedState(state.flowState)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP &&
                !authPromptActive &&
                latestFlowState != UnlockFlowState.UNLOCKED
            ) {
                viewModel.discardOnLeave()
                onCancelToHome()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.recheckSecurity()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler {
        viewModel.discardOnLeave()
        onCancelToHome()
    }

    Scaffold(
        containerColor = ScrollixColors.CrispBackground,
        topBar = {
            ScrollixBrandTopBar(
                title = "Unlock ${state.appLabel}",
                subtitle = "Mindful Unlock Check",
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, ScrollixColors.BorderMint),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AppBrandIcon(packageName = state.packageName, size = 48.dp)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(state.appLabel, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = ScrollixColors.InkDark)
                        Text("Today's time: ${state.usedMinutesToday} min", color = ScrollixColors.InkDark)
                        Text("Today's scrolls: ${state.scrollsToday} scrolls (approx.)", color = ScrollixColors.InkMuted)
                    }
                    FocusShieldSticker(size = 42.dp)
                }
            }

            if (!state.deviceSecure) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Screen lock required", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        Text("Enable a device PIN, pattern, password, or biometric in Android Settings to unlock apps.")
                        Button(onClick = { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }) {
                            Text("Open Security Settings")
                        }
                        OutlinedButton(onClick = onCancelToHome) { Text("Close") }
                    }
                }
                return@Column
            }

            when (state.flowState) {
                UnlockFlowState.AUTH_PENDING,
                UnlockFlowState.AUTH_FAILED,
                null,
                -> {
                    if (state.authFailedHint) {
                        Text("Authentication attempt failed. Try again.", color = MaterialTheme.colorScheme.error)
                    }
                    Button(
                        onClick = {
                            if (activity != null) {
                                authPromptActive = true
                                DeviceAuthHelper.authenticate(
                                    activity = activity,
                                    title = "Unlock ${state.appLabel}",
                                    subtitle = "Confirm device credential to continue",
                                    onSuccess = {
                                        authPromptActive = false
                                        viewModel.onAuthSucceeded()
                                    },
                                    onFailed = { viewModel.onAuthFailed() },
                                    onCancelled = {
                                        authPromptActive = false
                                        viewModel.onAuthCancelled()
                                        onCancelToHome()
                                    },
                                    onLockedOut = { msg ->
                                        authPromptActive = false
                                        viewModel.onAuthLockedOut(msg)
                                    },
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Authenticate")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.onAuthCancelled()
                            onCancelToHome()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Cancel")
                    }
                }

                UnlockFlowState.AUTH_LOCKED_OUT -> {
                    Text(
                        state.lockoutMessage ?: "Too many failed attempts. Try again later.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(onClick = onCancelToHome, modifier = Modifier.fillMaxWidth()) {
                        Text("Close")
                    }
                }

                UnlockFlowState.REASON_PENDING -> {
                    Text("Why do you want to open this app?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    UnlockReasonType.entries.forEach { reason ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            RadioButton(
                                selected = selectedReason == reason,
                                onClick = { selectedReason = reason },
                            )
                            Text(reason.label)
                        }
                    }
                    if (selectedReason == UnlockReasonType.OTHER) {
                        OutlinedTextField(
                            value = otherNote,
                            onValueChange = { otherNote = it.take(120) },
                            label = { Text("Optional short note") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Button(
                        enabled = selectedReason != null,
                        onClick = {
                            val r = selectedReason ?: return@Button
                            viewModel.submitReasonAndUnlock(r, otherNote, onUnlockedLaunchApp)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Unlock App")
                    }
                }

                UnlockFlowState.AUTH_CANCELLED,
                UnlockFlowState.AUTH_OK,
                UnlockFlowState.UNLOCKED,
                -> Unit
            }
        }
    }
}
