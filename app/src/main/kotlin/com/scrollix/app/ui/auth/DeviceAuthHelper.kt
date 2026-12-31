package com.scrollix.app.ui.auth

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.SettingsGate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsGateHolder @Inject constructor(
    elapsedClock: ElapsedClock,
) {
    val gate = SettingsGate(elapsedClock)
}

object DeviceAuthHelper {

    fun isDeviceSecure(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailed: () -> Unit,
        onCancelled: () -> Unit,
        onLockedOut: (String) -> Unit,
    ) {
        if (!isDeviceSecure(activity)) {
            onLockedOut("Set a screen lock (PIN, pattern, or password) in Android Settings first.")
            return
        }

        val canUseBiometricPromptCredential =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                BiometricManager.from(activity).canAuthenticate(
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                ) == BiometricManager.BIOMETRIC_SUCCESS

        if (canUseBiometricPromptCredential) {
            val executor = ContextCompat.getMainExecutor(activity)
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onFailed()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    when (errorCode) {
                        BiometricPrompt.ERROR_LOCKOUT,
                        BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
                        -> onLockedOut(errString.toString())
                        else -> onCancelled()
                    }
                }
            }

            val prompt = BiometricPrompt(activity, executor, callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
            prompt.authenticate(info)
            return
        }

        // Fallback for Android 10 (API 29) and below or devices where DEVICE_CREDENTIAL BiometricPrompt is unavailable.
        launchConfirmCredentialFallback(
            activity = activity,
            title = title,
            subtitle = subtitle,
            onSuccess = onSuccess,
            onCancelled = onCancelled,
            onUnavailable = {
                onLockedOut("Set a screen lock (PIN, pattern, or password) in Android Settings first.")
            },
        )
    }

    private fun launchConfirmCredentialFallback(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onCancelled: () -> Unit,
        onUnavailable: () -> Unit,
    ) {
        val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        @Suppress("DEPRECATION")
        val intent = km?.createConfirmDeviceCredentialIntent(title, subtitle)
        if (intent == null) {
            onUnavailable()
            return
        }
        val fm = activity.supportFragmentManager
        val existing = fm.findFragmentByTag(FRAGMENT_TAG) as? ConfirmCredentialFragment
        val frag = existing ?: ConfirmCredentialFragment().also {
            fm.beginTransaction().add(it, FRAGMENT_TAG).commitNowAllowingStateLoss()
        }
        frag.launch(intent, onSuccess, onCancelled)
    }

    private const val FRAGMENT_TAG = "scrollix_confirm_credential_fragment"

    class ConfirmCredentialFragment : Fragment() {
        private var pendingSuccess: (() -> Unit)? = null
        private var pendingCancel: (() -> Unit)? = null
        private var launcher: ActivityResultLauncher<Intent>? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                val ok = pendingSuccess
                val cancel = pendingCancel
                pendingSuccess = null
                pendingCancel = null
                if (result.resultCode == Activity.RESULT_OK) {
                    ok?.invoke()
                } else {
                    cancel?.invoke()
                }
            }
        }

        fun launch(
            intent: Intent,
            onSuccess: () -> Unit,
            onCancelled: () -> Unit,
        ) {
            pendingSuccess = onSuccess
            pendingCancel = onCancelled
            launcher?.launch(intent) ?: onCancelled()
        }
    }
}
