package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.UnlockFlowState
import com.scrollix.core.model.UnlockReasonType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsGateAndUnlockTest {

    private class FakeElapsed(var ms: Long) : ElapsedClock {
        override fun nowMs(): Long = ms
    }

    @Test
    fun `protected write rejected without valid session and granted for 2 minutes and cleared on leave`() = runTest {
        val elapsed = FakeElapsed(1_000L)
        val gate = SettingsGate(elapsed)

        // Lowering limit needs no auth
        assertEquals(GateDecision.Allowed, gate.requireAuth(ProtectedAction.LOWER_LIMIT, isDeviceSecure = true))

        // Raising limit blocked if device insecure
        assertEquals(GateDecision.BlockedNoDeviceLock, gate.requireAuth(ProtectedAction.RAISE_LIMIT, isDeviceSecure = false))

        // Protected write rejected without valid session
        val rejected = gate.executeProtected(ProtectedAction.RAISE_LIMIT, isDeviceSecure = true) { "written" }
        assertTrue(rejected.isFailure)

        // Grant 2-min session
        gate.grantSession()
        assertTrue(gate.executeProtected(ProtectedAction.RAISE_LIMIT, isDeviceSecure = true) { "written" }.isSuccess)

        // Expires after 2 minutes
        elapsed.ms += 120_001L
        assertEquals(GateDecision.RequiresBiometric, gate.requireAuth(ProtectedAction.RAISE_LIMIT, isDeviceSecure = true))

        // Leaving screen invalidates immediately
        gate.grantSession()
        gate.invalidateSession()
        assertEquals(GateDecision.RequiresBiometric, gate.requireAuth(ProtectedAction.DELETE_ALL_DATA, isDeviceSecure = true))
    }

    @Test
    fun `valid token allows auth flow and expires after single use`() {
        val elapsed = FakeElapsed(10_000L)
        val mgr = UnlockTokenManager(elapsed) { "nonce-1" }
        val token = mgr.createToken(AppCatalog.INSTAGRAM_PACKAGE)

        val pkg = mgr.consumeAndBeginAuth(token.nonce) { true }
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, pkg)
        assertEquals(UnlockFlowState.AUTH_PENDING, mgr.flowState())

        // Reused token rejected
        assertNull(mgr.consumeAndBeginAuth(token.nonce) { true })

        mgr.onAuthFailed()
        assertEquals(UnlockFlowState.AUTH_FAILED, mgr.flowState())
        mgr.onAuthSucceeded()
        assertEquals(UnlockFlowState.REASON_PENDING, mgr.flowState())
        assertTrue(mgr.submitReason(UnlockReasonType.STUDY))
        assertEquals(UnlockFlowState.UNLOCKED, mgr.flowState())
    }

    @Test
    fun `expired unsupported unlocked tokens and leaving before reason discard state`() {
        val elapsed = FakeElapsed(10_000L)
        val mgr = UnlockTokenManager(elapsed) { "nonce-2" }

        // Expired (> 60s)
        mgr.createToken(AppCatalog.INSTAGRAM_PACKAGE)
        elapsed.ms += 61_000L
        assertNull(mgr.consumeAndBeginAuth("nonce-2") { true })

        // Unsupported package
        mgr.createToken("com.other.app")
        assertNull(mgr.consumeAndBeginAuth("nonce-2") { true })

        // Not locked
        mgr.createToken(AppCatalog.YOUTUBE_PACKAGE)
        assertNull(mgr.consumeAndBeginAuth("nonce-2") { false })

        // Leaving before selecting reason discards auth state
        mgr.createToken(AppCatalog.YOUTUBE_PACKAGE, requestedExtensionMin = 5)
        mgr.consumeAndBeginAuth("nonce-2") { true }
        assertEquals(5, mgr.activeExtensionMin())
        mgr.onAuthSucceeded()
        mgr.discard()
        assertNull(mgr.flowState())
        assertNull(mgr.activeUnlockPackage())
        assertNull(mgr.activeExtensionMin())
    }

    @Test
    fun `unlock launch strategy handles spike flag exception timeout and denied notifications`() {
        val pkg = AppCatalog.INSTAGRAM_PACKAGE
        assertEquals(
            UnlockLaunchDecision.BlockedNoClick,
            UnlockLaunchStrategy.decideInitial(pkg, "n1", spikeOverlayLaunchSupported = true, notificationsAllowed = true, hasUserClick = false),
        )
        assertTrue(
            UnlockLaunchStrategy.decideInitial(pkg, "n1", spikeOverlayLaunchSupported = true, notificationsAllowed = true, hasUserClick = true)
                is UnlockLaunchDecision.SendPendingIntent,
        )
        val spikeNo = UnlockLaunchStrategy.decideInitial(pkg, "n1", spikeOverlayLaunchSupported = false, notificationsAllowed = true, hasUserClick = true)
        assertTrue(spikeNo is UnlockLaunchDecision.FallbackNotification)
        assertEquals("n1", (spikeNo as UnlockLaunchDecision.FallbackNotification).nonce)

        // Notifications denied skips Strategy 2 and goes straight to Strategy 3 in-app hint
        val deniedFallback = UnlockLaunchStrategy.fallbackFromStrategy1(pkg, "n1", notificationsAllowed = false)
        assertTrue(deniedFallback is UnlockLaunchDecision.InAppFallbackOnly)
        assertEquals(UnlockLaunchDecision.IN_APP_HINT_TEXT, (deniedFallback as UnlockLaunchDecision.InAppFallbackOnly).primaryMessage)

        assertNull(UnlockLaunchStrategy.onResumedCheck(pkg, "n1", elapsedSinceSendMs = 1_400L, reachedResumed = false, notificationsAllowed = true))
        assertTrue(UnlockLaunchStrategy.onResumedCheck(pkg, "n1", elapsedSinceSendMs = 1_500L, reachedResumed = false, notificationsAllowed = true) is UnlockLaunchDecision.FallbackNotification)

        // Consecutive tokens yield distinct request codes
        assertTrue(UnlockToken.requestCodeForNonce("nonce-a") != UnlockToken.requestCodeForNonce("nonce-b"))
    }
}
