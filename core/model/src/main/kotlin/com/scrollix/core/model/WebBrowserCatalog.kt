package com.scrollix.core.model

/**
 * Supported Android web browsers and known address-bar view IDs for memory-only URL host matching.
 * Never logs or persists any visited URL.
 */
object WebBrowserCatalog {

    val supportedBrowserPackages: Set<String> = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "com.sec.android.app.sbrowser",
        "com.microsoft.emmx",
        "com.brave.browser",
        "com.opera.browser",
        "com.vivaldi.browser",
    )

    val urlBarResourceIdsByBrowser: Map<String, List<String>> = mapOf(
        "com.android.chrome" to listOf("com.android.chrome:id/url_bar", "com.android.chrome:id/origin"),
        "com.chrome.beta" to listOf("com.chrome.beta:id/url_bar", "com.chrome.beta:id/origin"),
        "com.chrome.dev" to listOf("com.chrome.dev:id/url_bar", "com.chrome.dev:id/origin"),
        "org.mozilla.firefox" to listOf(
            "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "org.mozilla.firefox:id/url_bar_title",
        ),
        "org.mozilla.firefox_beta" to listOf(
            "org.mozilla.firefox_beta:id/mozac_browser_toolbar_url_view",
            "org.mozilla.firefox_beta:id/url_bar_title",
        ),
        "com.sec.android.app.sbrowser" to listOf("com.sec.android.app.sbrowser:id/location_bar_edit_text"),
        "com.microsoft.emmx" to listOf("com.microsoft.emmx:id/url_bar"),
        "com.brave.browser" to listOf("com.brave.browser:id/url_bar", "com.brave.browser:id/origin"),
        "com.opera.browser" to listOf("com.opera.browser:id/url_field"),
        "com.vivaldi.browser" to listOf("com.vivaldi.browser:id/url_bar"),
    )

    fun isBrowser(packageName: String?): Boolean =
        packageName != null && packageName in supportedBrowserPackages

    fun urlBarIdsFor(packageName: String?): List<String> =
        if (packageName == null) emptyList() else urlBarResourceIdsByBrowser[packageName].orEmpty()
}

/**
 * Pure domain matcher mapping an in-memory browser URL bar string to a tracked AppCatalog package ID.
 */
object WebHostMatcher {

    private val BLOCKED_SCHEMES = listOf("javascript:", "data:", "file:", "intent:", "content:", "about:")

    fun matchTrackedAppForUrl(rawUrl: String?): String? {
        val candidate = rawUrl?.trim()?.lowercase() ?: return null
        if (candidate.isEmpty() || candidate.any { it.isWhitespace() }) return null
        if (BLOCKED_SCHEMES.any { candidate.startsWith(it) }) return null

        val withoutScheme = when {
            candidate.startsWith("https://") -> candidate.removePrefix("https://")
            candidate.startsWith("http://") -> candidate.removePrefix("http://")
            candidate.contains("://") -> return null
            else -> candidate
        }

        // Strip userinfo if any (user@host) and extract authority/host only.
        val authority = withoutScheme
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
        val host = authority.substringBefore(':').trimEnd('.')
        if (host.isEmpty() || !host.contains('.')) return null

        return when {
            isDomainOrSubdomain(host, "youtube.com") || host == "youtu.be" -> AppCatalog.YOUTUBE_PACKAGE
            isDomainOrSubdomain(host, "instagram.com") -> AppCatalog.INSTAGRAM_PACKAGE
            else -> null
        }
    }

    /**
     * Returns true only when [rawUrl] points to YouTube Shorts or Instagram Reels (not feeds/watch/comments).
     */
    fun isShortFormWebUrl(rawUrl: String?): Boolean {
        val candidate = rawUrl?.trim()?.lowercase() ?: return false
        if (candidate.isEmpty() || candidate.any { it.isWhitespace() }) return false
        if (BLOCKED_SCHEMES.any { candidate.startsWith(it) }) return false

        val withoutScheme = when {
            candidate.startsWith("https://") -> candidate.removePrefix("https://")
            candidate.startsWith("http://") -> candidate.removePrefix("http://")
            candidate.contains("://") -> return false
            else -> candidate
        }
        val pathStartIdx = withoutScheme.indexOf('/')
        if (pathStartIdx < 0) return false
        val authority = withoutScheme.substring(0, pathStartIdx).substringAfterLast('@')
        val host = authority.substringBefore(':').trimEnd('.')
        val path = withoutScheme.substring(pathStartIdx)
            .substringBefore('?')
            .substringBefore('#')

        return when {
            isDomainOrSubdomain(host, "youtube.com") ->
                path == "/shorts" || path.startsWith("/shorts/")
            isDomainOrSubdomain(host, "instagram.com") ->
                path == "/reels" || path.startsWith("/reels/") || path == "/reel" || path.startsWith("/reel/")
            else -> false
        }
    }

    private fun isDomainOrSubdomain(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")
}
