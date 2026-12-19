package com.scrollix.app

import android.content.Intent
import android.net.Uri
import com.scrollix.app.receiver.PackageChangeReceiver
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.GateDecision
import com.scrollix.core.domain.ProtectedAction
import com.scrollix.core.domain.SettingsGate
import com.scrollix.core.domain.UnlockTokenManager
import com.scrollix.core.model.AppCatalog
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityHardeningTest {

    @Test
    fun `packageChangeReceiverIgnoresUnexpectedIntentActions`() {
        val receiver = PackageChangeReceiver()
        var triggered = 0

        val spoofed = Intent("com.evil.SPOOFED_ACTION").apply {
            data = Uri.parse("package:${AppCatalog.INSTAGRAM_PACKAGE}")
        }
        receiver.handlePackageChangeIntent(spoofed) { triggered++ }
        assertEquals(0, triggered)

        val unsupportedPkg = Intent(Intent.ACTION_PACKAGE_REMOVED).apply {
            data = Uri.parse("package:com.example.other")
        }
        receiver.handlePackageChangeIntent(unsupportedPkg) { triggered++ }
        assertEquals(0, triggered)

        val valid = Intent(Intent.ACTION_PACKAGE_REMOVED).apply {
            data = Uri.parse("package:${AppCatalog.INSTAGRAM_PACKAGE}")
        }
        receiver.handlePackageChangeIntent(valid) { triggered++ }
        assertEquals(1, triggered)
    }

    @Test
    fun `unlockTokenRejectsReplayExpiredAndUnsupportedPackage`() {
        var nowMs = 1_000L
        val clock = object : ElapsedClock {
            override fun nowMs(): Long = nowMs
        }
        var seq = 0
        val mgr = UnlockTokenManager(clock) { "nonce-${++seq}" }

        // Single-use & replay prevention
        val tok1 = mgr.createToken(AppCatalog.INSTAGRAM_PACKAGE)
        assertEquals(
            AppCatalog.INSTAGRAM_PACKAGE,
            mgr.consumeAndBeginAuth(tok1.nonce) { true },
        )
        assertNull(mgr.consumeAndBeginAuth(tok1.nonce) { true })

        // Expired after 60s
        val tok2 = mgr.createToken(AppCatalog.YOUTUBE_PACKAGE)
        nowMs += UnlockTokenManager.TOKEN_TTL_MS + 1L
        assertNull(mgr.consumeAndBeginAuth(tok2.nonce) { true })

        // Unsupported package rejected
        val tok3 = mgr.createToken("com.android.chrome")
        assertNull(mgr.consumeAndBeginAuth(tok3.nonce) { true })
    }

    @Test
    fun `settingsGateRejectsProtectedActionsWhenNoDeviceLockOrSession`() = runTest {
        val gate = SettingsGate(object : ElapsedClock {
            override fun nowMs(): Long = 10_000L
        })
        assertEquals(
            GateDecision.BlockedNoDeviceLock,
            gate.requireAuth(ProtectedAction.DISABLE_APP, isDeviceSecure = false),
        )
        assertEquals(
            GateDecision.RequiresBiometric,
            gate.requireAuth(ProtectedAction.DISABLE_APP, isDeviceSecure = true),
        )
        assertTrue(gate.executeProtected(ProtectedAction.DISABLE_APP, isDeviceSecure = true) { Unit }.isFailure)
        assertTrue(gate.executeProtected(ProtectedAction.DELETE_ALL_DATA, isDeviceSecure = false) { Unit }.isFailure)
    }
}
