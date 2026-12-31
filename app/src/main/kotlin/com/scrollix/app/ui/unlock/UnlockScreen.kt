package com.scrollix.app.ui.unlock

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.components.AppBrandIcon
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.UnlockFlowState

private val LockScreenGrey = Color(0xFF2A2E35)
private val LockCardGrey = Color(0xFF343A43)
private val LockTextMuted = Color(0xFFD2D6DF)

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

    var authPromptActive by remember { mutableStateOf(false) }
    var autoTriggeredExt by remember(state.sessionNonce) { mutableStateOf(false) }
    val latestFlowState by rememberUpdatedState(state.flowState)

    val unitLabel = if (state.triggerReason == LimitTriggerReason.REELS) "reels" else "minutes"

    val launchExtensionAuth: (Int) -> Unit = { amount ->
        if (activity != null && !authPromptActive) {
            viewModel.selectExtensionMinutes(amount)
            authPromptActive = true
            DeviceAuthHelper.authenticate(
                activity = activity,
                title = "Extend ${state.appLabel} by +$amount $unitLabel",
                subtitle = "Confirm your phone PIN, pattern, or password to unlock",
                onSuccess = {
                    authPromptActive = false
                    viewModel.onExtensionAuthSucceeded(amount, onUnlockedLaunchApp)
                },
                onFailed = {
                    viewModel.onAuthFailed()
                },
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
    }

    LaunchedEffect(state.packageName, state.requestedExtensionMin, state.deviceSecure) {
        val ext = state.requestedExtensionMin
        if (!autoTriggeredExt &&
            ext != null &&
            state.packageName.isNotBlank() &&
            state.deviceSecure &&
            (state.flowState == UnlockFlowState.AUTH_PENDING || state.flowState == UnlockFlowState.AUTH_FAILED)
        ) {
            autoTriggeredExt = true
            launchExtensionAuth(ext)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP &&
                !authPromptActive &&
                latestFlowState != UnlockFlowState.UNLOCKED
            ) {
                viewModel.discardOnLeave()
                onCancelToHome()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                authPromptActive = false
                viewModel.recheckSecurity()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Back never unlocks the app; it closes back to the Home screen only.
    BackHandler {
        viewModel.discardOnLeave()
        onCancelToHome()
    }

    Scaffold(
        containerColor = LockScreenGrey,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppBrandIcon(
                packageName = state.packageName,
                size = 76.dp,
                greyscale = true,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "${state.appLabel} is locked",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Today: ${state.usedMinutesToday}m ${state.usedSecondsRemainder}s · ${state.scrollsToday} reels",
                style = MaterialTheme.typography.bodyMedium,
                color = LockTextMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))

            if (!state.deviceSecure) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = LockCardGrey),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Screen lock required",
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Text(
                            text = "Set a phone PIN, pattern, or password in Android Security Settings before extending time.",
                            color = LockTextMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Open Security Settings")
                        }
                        OutlinedButton(
                            onClick = onCancelToHome,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Close", color = Color.White)
                        }
                    }
                }
                return@Column
            }

            if (state.flowState == UnlockFlowState.AUTH_LOCKED_OUT) {
                Text(
                    text = state.lockoutMessage ?: "Too many failed attempts. Try again later.",
                    color = ScrollixColors.AlertRed,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onCancelToHome, modifier = Modifier.fillMaxWidth()) {
                    Text("Close")
                }
                return@Column
            }

            if (state.authFailedHint) {
                Text(
                    text = "Wrong PIN, pattern, or password. Try again.",
                    color = Color(0xFFFCA5A5),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            Button(
                onClick = { launchExtensionAuth(5) },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ScrollixColors.EmeraldPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text("Stay (+5 $unitLabel)", fontWeight = FontWeight.SemiBold, color = Color.White)
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = { launchExtensionAuth(10) },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF6B7280)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text("Stay (+10 $unitLabel)", fontWeight = FontWeight.SemiBold, color = Color.White)
            }

            Spacer(modifier = Modifier.height(12.dp))

            TextButton(
                onClick = {
                    viewModel.onAuthCancelled()
                    onCancelToHome()
                },
            ) {
                Text("Back", color = LockTextMuted)
            }
        }
    }
}
