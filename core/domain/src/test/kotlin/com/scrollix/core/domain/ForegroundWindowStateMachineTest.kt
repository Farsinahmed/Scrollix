package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.BootstrapHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundWindowStateMachineTest {

    private val ime = "com.google.android.inputmethod.latin"

    @Test
    fun `service connects while supported app in foreground with hint present`() {
        val sm = ForegroundWindowStateMachine()
        val r = sm.applyBootstrapHint(BootstrapHint.Supported(AppCatalog.INSTAGRAM_PACKAGE))
        assertTrue(r.scrollEventsEnabled)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, r.activeSupportedPackage)
        assertTrue(r.resolvedFromUnknown)
    }

    @Test
    fun `unknown state resolves on first scroll event and counts it`() {
        val sm = ForegroundWindowStateMachine()
        val r = sm.onScrollEventPackage(AppCatalog.YOUTUBE_PACKAGE)
        assertTrue(r.resolvedFromUnknown)
        assertTrue(r.countThisScroll)
        assertTrue(r.scrollEventsEnabled)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, r.activeSupportedPackage)
    }

    @Test
    fun `user present while other app foreground with hint disables scroll events`() {
        val sm = ForegroundWindowStateMachine()
        sm.enterUnknown()
        val r = sm.applyBootstrapHint(BootstrapHint.OtherApp)
        assertFalse(r.scrollEventsEnabled)
        assertNull(r.activeSupportedPackage)
        assertTrue(r.resolvedFromUnknown)
    }

    @Test
    fun `stale or missing hint leaves state unknown`() {
        val sm = ForegroundWindowStateMachine()
        val r = sm.applyBootstrapHint(BootstrapHint.None)
        assertEquals(ForegroundWindowStateMachine.State.Unknown, r.state)
        assertTrue(r.scrollEventsEnabled)
    }

    @Test
    fun `unknown receives neutral window event and stays unknown`() {
        val sm = ForegroundWindowStateMachine()
        val r = sm.onWindowStateChanged("com.android.systemui", ime, nowElapsed = 1_000L)
        assertEquals(ForegroundWindowStateMachine.State.Unknown, r.state)
        assertTrue(r.scrollEventsEnabled)
    }

    @Test
    fun `home recents switch and popup under 600ms behave correctly`() {
        val sm = ForegroundWindowStateMachine()
        sm.onWindowStateChanged(AppCatalog.INSTAGRAM_PACKAGE, ime, nowElapsed = 1_000L)

        // Shade pulled down or keyboard shown -> neutral, session continues
        val shade = sm.onWindowStateChanged("com.android.systemui", ime, nowElapsed = 2_000L)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, shade.activeSupportedPackage)
        val kb = sm.onWindowStateChanged(ime, ime, nowElapsed = 2_500L)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, kb.activeSupportedPackage)

        // Short-lived popup from another package under 600ms -> cancelled by returning to Instagram
        sm.onWindowStateChanged("com.google.android.gms", ime, nowElapsed = 3_000L)
        assertTrue(sm.hasPendingExit())
        val earlyTick = sm.onTick(3_400L)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, earlyTick.activeSupportedPackage)
        val backToIg = sm.onWindowStateChanged(AppCatalog.INSTAGRAM_PACKAGE, ime, nowElapsed = 3_500L)
        assertFalse(sm.hasPendingExit())
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, backToIg.activeSupportedPackage)

        // Switch to Home -> confirmed after 600ms
        sm.onWindowStateChanged("com.android.launcher3", ime, nowElapsed = 4_000L)
        val ended = sm.onTick(4_600L)
        assertFalse(ended.scrollEventsEnabled)
        assertNull(ended.activeSupportedPackage)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, ended.endedSupportedPackage)
    }

    @Test
    fun `switch between two supported apps and split screen transition work cleanly`() {
        val sm = ForegroundWindowStateMachine()
        sm.onWindowStateChanged(AppCatalog.INSTAGRAM_PACKAGE, ime, nowElapsed = 1_000L)
        val switched = sm.onWindowStateChanged(AppCatalog.YOUTUBE_PACKAGE, ime, nowElapsed = 2_000L)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, switched.activeSupportedPackage)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, switched.endedSupportedPackage)
        assertTrue(switched.scrollEventsEnabled)

        // Split-screen focus switches briefly to another app (<600ms) then back to YouTube
        sm.onWindowStateChanged("com.android.chrome", ime, nowElapsed = 3_000L)
        val back = sm.onWindowStateChanged(AppCatalog.YOUTUBE_PACKAGE, ime, nowElapsed = 3_300L)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, back.activeSupportedPackage)
        assertTrue(sm.onScrollEventPackage(AppCatalog.YOUTUBE_PACKAGE).countThisScroll)
        assertFalse(sm.onScrollEventPackage(AppCatalog.INSTAGRAM_PACKAGE).countThisScroll)
    }

    @Test
    fun `browser url resolves web youtube and instagram and clears on navigation away`() {
        val sm = ForegroundWindowStateMachine()
        val chrome = "com.android.chrome"

        val ytStart = sm.onWindowStateChanged(chrome, ime, 1_000L, resolvedWebTargetPackage = AppCatalog.YOUTUBE_PACKAGE)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, ytStart.activeSupportedPackage)
        assertTrue(ytStart.scrollEventsEnabled)
        assertTrue(ytStart.browserContentEventsEnabled)

        val chromeScroll = sm.onScrollEventPackage(chrome)
        assertTrue(chromeScroll.countThisScroll)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, sm.resolveAttributedPackage(chrome))

        // Navigate tab in Chrome to Instagram Web
        val igWeb = sm.onBrowserUrlTargetChanged(chrome, AppCatalog.INSTAGRAM_PACKAGE)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, igWeb.activeSupportedPackage)
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, igWeb.endedSupportedPackage)

        // Navigate tab away to unrelated site
        val otherSite = sm.onBrowserUrlTargetChanged(chrome, null)
        assertNull(otherSite.activeSupportedPackage)
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, otherSite.endedSupportedPackage)
        assertFalse(otherSite.scrollEventsEnabled)
        assertTrue(otherSite.browserContentEventsEnabled)
    }
}
