package com.scrollix.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class AppCatalogAndDateKeyTest {

    @Test
    fun `app catalog lists exact four apps in priority order`() {
        assertEquals(
            listOf(
                "com.instagram.android",
                "com.google.android.youtube",
                "com.facebook.katana",
                "com.snapchat.android",
            ),
            AppCatalog.orderedApps.map { it.packageName },
        )
        assertTrue(AppCatalog.isSupported("com.instagram.android"))
        assertFalse(AppCatalog.isSupported("com.tiktok.android"))
        assertEquals(ScrollReliability.APPROXIMATE, AppCatalog.findByPackage(AppCatalog.SNAPCHAT_PACKAGE)?.defaultReliability)
    }

    @Test
    fun `scroll threshold defaults and scroll sample match spec`() {
        val config = ScrollThresholdConfig()
        assertEquals(400L, config.debounceMs)
        assertEquals(40, config.minVerticalDeltaPx)
        assertTrue(config.allowUnknownDirection)
        val sample = ScrollSample("com.instagram.android", 1000L, dx = 2, dy = 120)
        assertEquals(120, sample.dy)
    }

    @Test
    fun `neutral window config matches systemui ime and dialogs`() {
        assertTrue(NeutralWindowConfig.isNeutralPackage("com.android.systemui", "com.google.android.inputmethod.latin"))
        assertTrue(NeutralWindowConfig.isNeutralPackage("com.google.android.inputmethod.latin", "com.google.android.inputmethod.latin"))
        assertTrue(NeutralWindowConfig.isNeutralPackage("android", null))
        assertFalse(NeutralWindowConfig.isNeutralPackage("com.google.android.youtube", "com.google.android.inputmethod.latin"))
    }

    @Test
    fun `date key utils computes monday week start and day differences`() {
        val zone = ZoneId.of("UTC")
        val sunday = "2026-12-20"
        assertEquals("2026-12-14", DateKeyUtils.weekStartMonday(sunday))
        assertEquals("2026-12-20", DateKeyUtils.weekEndSunday("2026-12-14"))
        assertEquals(7L, DateKeyUtils.daysBetween("2026-12-13", sunday))
        assertEquals("2026-12-20", DateKeyUtils.maxDateKey("2026-12-19", sunday))
        assertEquals(18, DateKeyUtils.localHourFromEpochMillis(DateKeyUtils.startOfDayEpochMillis(sunday, zone) + 18 * 3_600_000L, zone))
    }
}
