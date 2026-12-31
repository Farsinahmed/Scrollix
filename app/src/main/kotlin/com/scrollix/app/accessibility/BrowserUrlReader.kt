package com.scrollix.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import com.scrollix.core.model.WebBrowserCatalog
import com.scrollix.core.model.WebHostMatcher

data class BrowserWebMatch(
    val trackedPackage: String?,
    val isShortFormScrollSurface: Boolean,
)

/**
 * Inspects ONLY the URL/address-bar AccessibilityNodeInfo of known browser packages in memory
 * to detect youtube.com or instagram.com web browsing. Never logs or stores URLs or page content.
 */
object BrowserUrlReader {

    fun resolveTrackedWebPackage(
        service: AccessibilityService,
        browserPackage: String?,
    ): String? = resolveTrackedWebMatch(service, browserPackage).trackedPackage

    fun resolveTrackedWebMatch(
        service: AccessibilityService,
        browserPackage: String?,
    ): BrowserWebMatch {
        if (!WebBrowserCatalog.isBrowser(browserPackage)) return BrowserWebMatch(null, false)
        val pkg = browserPackage ?: return BrowserWebMatch(null, false)
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return BrowserWebMatch(null, false)
        return resolveTrackedWebMatchFromRoot(root, pkg)
    }

    internal fun resolveTrackedWebPackageFromRoot(
        root: AccessibilityNodeInfo,
        browserPackage: String,
    ): String? = resolveTrackedWebMatchFromRoot(root, browserPackage).trackedPackage

    internal fun resolveTrackedWebMatchFromRoot(
        root: AccessibilityNodeInfo,
        browserPackage: String,
    ): BrowserWebMatch {
        if (!WebBrowserCatalog.isBrowser(browserPackage)) return BrowserWebMatch(null, false)
        val urlBarIds = WebBrowserCatalog.urlBarIdsFor(browserPackage)
        for (viewId in urlBarIds) {
            val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull().orEmpty()
            for (node in nodes) {
                val text = runCatching { node.text?.toString() }.getOrNull()
                val matched = WebHostMatcher.matchTrackedAppForUrl(text)
                if (matched != null) {
                    return BrowserWebMatch(
                        trackedPackage = matched,
                        isShortFormScrollSurface = WebHostMatcher.isShortFormWebUrl(text),
                    )
                }
            }
        }
        return BrowserWebMatch(null, false)
    }
}
