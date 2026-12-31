package com.scrollix.core.model

/**
 * Fixed catalog of supported short-video apps in implementation and priority order.
 */
object AppCatalog {

    data class SupportedAppConfig(
        val packageName: String,
        val displayName: String,
        val priority: Int,
        val defaultTimeLimitMin: Int,
        val defaultScrollLimit: Int,
        val defaultThresholdConfig: ScrollThresholdConfig,
        val defaultReliability: ScrollReliability,
    )

    const val INSTAGRAM_PACKAGE = "com.instagram.android"
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val FACEBOOK_PACKAGE = "com.facebook.katana"
    const val SNAPCHAT_PACKAGE = "com.snapchat.android"

    val orderedApps: List<SupportedAppConfig> = listOf(
        SupportedAppConfig(
            packageName = INSTAGRAM_PACKAGE,
            displayName = "Instagram",
            priority = 1,
            defaultTimeLimitMin = 30,
            defaultScrollLimit = 150,
            defaultThresholdConfig = ScrollThresholdConfig(
                debounceMs = 450L,
                settleGapMs = 320L,
                minVerticalDeltaPx = 80,
                allowUnknownDirection = false,
                approximate = false,
            ),
            defaultReliability = ScrollReliability.GOOD,
        ),
        SupportedAppConfig(
            packageName = YOUTUBE_PACKAGE,
            displayName = "YouTube",
            priority = 2,
            defaultTimeLimitMin = 30,
            defaultScrollLimit = 150,
            defaultThresholdConfig = ScrollThresholdConfig(
                debounceMs = 450L,
                settleGapMs = 320L,
                minVerticalDeltaPx = 80,
                allowUnknownDirection = false,
                approximate = false,
            ),
            defaultReliability = ScrollReliability.GOOD,
        ),
        SupportedAppConfig(
            packageName = FACEBOOK_PACKAGE,
            displayName = "Facebook",
            priority = 3,
            defaultTimeLimitMin = 30,
            defaultScrollLimit = 150,
            defaultThresholdConfig = ScrollThresholdConfig(
                debounceMs = 450L,
                settleGapMs = 320L,
                minVerticalDeltaPx = 80,
                allowUnknownDirection = false,
                approximate = false,
            ),
            defaultReliability = ScrollReliability.GOOD,
        ),
        SupportedAppConfig(
            packageName = SNAPCHAT_PACKAGE,
            displayName = "Snapchat",
            priority = 4,
            defaultTimeLimitMin = 20,
            defaultScrollLimit = 100,
            // Snapchat Spotlight/feed uses custom surfaces that can emit sparse TYPE_VIEW_SCROLLED events.
            defaultThresholdConfig = ScrollThresholdConfig(
                settleGapMs = 320L,
                approximate = true,
            ),
            defaultReliability = ScrollReliability.APPROXIMATE,
        ),
    )

    val supportedPackages: Set<String> = orderedApps.map { it.packageName }.toSet()

    private val byPackage: Map<String, SupportedAppConfig> =
        orderedApps.associateBy { it.packageName }

    fun findByPackage(packageName: String?): SupportedAppConfig? =
        if (packageName == null) null else byPackage[packageName]

    fun isSupported(packageName: String?): Boolean =
        packageName != null && packageName in supportedPackages
}
