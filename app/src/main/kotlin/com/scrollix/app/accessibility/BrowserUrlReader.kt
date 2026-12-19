package com.scrollix.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import com.scrollix.core.model.WebBrowserCatalog
import com.scrollix.core.model.WebHostMatcher

/**
 * Inspects ONLY the URL/address-bar AccessibilityNodeInfo of known browser packages in memory
 * to detect youtube.com or instagram.com web browsing. Never logs or stores URLs or page content.
 */
object BrowserUrlReader {

    fun resolveTrackedWebPackage(
        service: AccessibilityService,
        browserPackage: String?,
    ): String? {
        if (!WebBrowserCatalog.isBrowser(browserPackage)) return null
        val pkg = browserPackage ?: return null
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return null
        return resolveTrackedWebPackageFromRoot(root, pkg)
    }

    internal fun resolveTrackedWebPackageFromRoot(
        root: AccessibilityNodeInfo,
        browserPackage: String,
    ): String? {
        if (!WebBrowserCatalog.isBrowser(browserPackage)) return null
        val urlBarIds = WebBrowserCatalog.urlBarIdsFor(browserPackage)
        for (viewId in urlBarIds) {
            val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull().orEmpty()
            for (node in nodes) {
                val text = runCatching { node.text?.toString() }.getOrNull()
                val matched = WebHostMatcher.matchTrackedAppForUrl(text)
                if (matched != null) return matched
            }
        }
        return null
    }
}
