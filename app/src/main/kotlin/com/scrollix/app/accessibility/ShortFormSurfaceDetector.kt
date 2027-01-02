package com.scrollix.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.scrollix.core.model.AppCatalog

/**
 * Determines whether a scroll event inside Instagram or YouTube is occurring in a short-form
 * player (Instagram Reels / YouTube Shorts) rather than Home Feed or a Comments sheet.
 *
 * Inspects ONLY structural view resource IDs, visibility bounds, selection flags, and EditText class
 * checks. Never reads, stores, or logs any text or content descriptions.
 */
object ShortFormSurfaceDetector {

    private val YOUTUBE_BLOCKER_IDS = listOf(
        "com.google.android.youtube:id/engagement_panel_wrapper",
        "com.google.android.youtube:id/comment_composer",
        "com.google.android.youtube:id/comment_composer_box",
        "com.google.android.youtube:id/comments_container",
        "com.google.android.youtube:id/modern_bottom_sheet_container",
        "com.google.android.youtube:id/bottom_sheet_container",
        "com.google.android.youtube:id/anchored_panel",
        "com.google.android.youtube:id/reel_description_panel",
        "com.google.android.youtube:id/reel_pivot_page_container",
        "com.google.android.youtube:id/elements_dialog_fragment_container",
    )

    private val YOUTUBE_SHORTS_IDS = listOf(
        "com.google.android.youtube:id/reel_recycler",
        "com.google.android.youtube:id/reel_player_page_container",
        "com.google.android.youtube:id/reel_watch_player",
        "com.google.android.youtube:id/reel_main_container",
        "com.google.android.youtube:id/reel_vod_player",
        "com.google.android.youtube:id/reel_like_button",
        "com.google.android.youtube:id/reel_comment_button",
        "com.google.android.youtube:id/shorts_player_view",
    )

    private val YOUTUBE_SHORTS_TAB_IDS = listOf(
        "com.google.android.youtube:id/pivot_shorts",
        "com.google.android.youtube:id/shorts_tab",
    )

    private val INSTAGRAM_BLOCKER_IDS = listOf(
        "com.instagram.android:id/layout_comment_thread_container",
        "com.instagram.android:id/layout_comment_composer_edittext",
        "com.instagram.android:id/comment_composer",
        "com.instagram.android:id/bottom_sheet_container_view",
        "com.instagram.android:id/bottom_sheet_drag_handle",
        "com.instagram.android:id/igds_bottom_sheet_layout",
        "com.instagram.android:id/action_bar_search_edit_text",
        "com.instagram.android:id/direct_share_sheet_gridview",
        "com.instagram.android:id/layout_dialog",
    )

    private val INSTAGRAM_REELS_IDS = listOf(
        "com.instagram.android:id/clips_viewer_view_pager",
        "com.instagram.android:id/clips_video_container",
        "com.instagram.android:id/clips_swipe_refresh_container",
        "com.instagram.android:id/clips_right_action_column",
        "com.instagram.android:id/clips_ufi_component",
        "com.instagram.android:id/clips_media_component",
    )

    private val INSTAGRAM_REELS_TAB_IDS = listOf(
        "com.instagram.android:id/clips_tab",
    )

    fun requiresShortFormFiltering(packageName: String?): Boolean =
        packageName == AppCatalog.INSTAGRAM_PACKAGE || packageName == AppCatalog.YOUTUBE_PACKAGE

    fun activeWindowPackage(service: AccessibilityService): String? =
        runCatching { service.rootInActiveWindow?.packageName?.toString() }.getOrNull()

    fun inspectYouTubeShortsStructure(service: AccessibilityService): YouTubeShortsStructureSnapshot {
        val roots = collectCandidateRoots(service, AppCatalog.YOUTUBE_PACKAGE)
        if (roots.isEmpty()) {
            return YouTubeShortsStructureSnapshot(
                hasPlayer = false,
                hasBlocker = false,
                recyclerTop = 0,
                recyclerBottom = 0,
                childCount = 0,
                firstChildTop = 0,
                firstChildBottom = 0,
            )
        }
        val hasBlocker = roots.any { hasAnyVisibleId(it, YOUTUBE_BLOCKER_IDS) || hasVisibleEditText(it) }
        val hasPlayer = !hasBlocker && roots.any { hasAnyVisibleId(it, YOUTUBE_SHORTS_IDS) }
        val recycler = if (hasPlayer) {
            roots.firstNotNullOfOrNull { root ->
                runCatching { root.findAccessibilityNodeInfosByViewId(AppCatalog.YOUTUBE_SHORTS_RECYCLER_VIEW_ID) }
                    .getOrNull()
                    ?.firstOrNull { isTrulyVisible(it) }
            }
        } else {
            null
        }
        val recyclerRect = Rect()
        if (recycler != null) {
            runCatching { recycler.getBoundsInScreen(recyclerRect) }
        }
        val childCount = runCatching { recycler?.childCount ?: 0 }.getOrDefault(0)
        val firstChildRect = Rect()
        if (recycler != null && childCount > 0) {
            val child = runCatching { recycler.getChild(0) }.getOrNull()
            if (child != null) {
                runCatching { child.getBoundsInScreen(firstChildRect) }
            }
        }
        return YouTubeShortsStructureSnapshot(
            hasPlayer = hasPlayer,
            hasBlocker = hasBlocker,
            recyclerTop = recyclerRect.top,
            recyclerBottom = recyclerRect.bottom,
            childCount = childCount,
            firstChildTop = firstChildRect.top,
            firstChildBottom = firstChildRect.bottom,
        )
    }

    fun describeYouTubeShortsStructure(service: AccessibilityService): String =
        inspectYouTubeShortsStructure(service).toDebugSummary()

    fun isInShortFormPlayer(
        service: AccessibilityService,
        packageName: String,
    ): Boolean {
        if (!requiresShortFormFiltering(packageName)) return true

        val windowRoots = collectCandidateRoots(service, packageName)
        if (windowRoots.isEmpty()) return false
        return resolveSurfaceFromRoots(windowRoots, packageName)
    }

    internal fun resolveSurfaceFromRoots(
        roots: List<AccessibilityNodeInfo>,
        packageName: String,
    ): Boolean {
        if (!requiresShortFormFiltering(packageName)) return true
        val blockerIds = when (packageName) {
            AppCatalog.YOUTUBE_PACKAGE -> YOUTUBE_BLOCKER_IDS
            AppCatalog.INSTAGRAM_PACKAGE -> INSTAGRAM_BLOCKER_IDS
            else -> return true
        }

        // If any Comments sheet / bottom sheet / visible EditText composer is active, do not count scrolls.
        for (root in roots) {
            if (hasAnyVisibleId(root, blockerIds) || hasVisibleEditText(root)) {
                return false
            }
        }

        val positiveIds = when (packageName) {
            AppCatalog.YOUTUBE_PACKAGE -> YOUTUBE_SHORTS_IDS
            AppCatalog.INSTAGRAM_PACKAGE -> INSTAGRAM_REELS_IDS
            else -> return true
        }
        val selectedTabIds = when (packageName) {
            AppCatalog.YOUTUBE_PACKAGE -> YOUTUBE_SHORTS_TAB_IDS
            AppCatalog.INSTAGRAM_PACKAGE -> INSTAGRAM_REELS_TAB_IDS
            else -> emptyList()
        }

        return roots.any { root ->
            hasAnyVisibleId(root, positiveIds) || hasAnySelectedVisibleId(root, selectedTabIds)
        }
    }

    private fun collectCandidateRoots(
        service: AccessibilityService,
        targetPackage: String,
    ): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching { service.windows }.getOrNull()?.forEach { window ->
            val root = runCatching { window.root }.getOrNull() ?: return@forEach
            val rootPkg = runCatching { root.packageName?.toString() }.getOrNull()
            if (rootPkg == targetPackage) {
                roots.add(root)
            }
        }
        val activeRoot = runCatching { service.rootInActiveWindow }.getOrNull()
        if (activeRoot != null) {
            val activePkg = runCatching { activeRoot.packageName?.toString() }.getOrNull()
            if ((activePkg == null || activePkg == targetPackage) && roots.none { it === activeRoot }) {
                roots.add(activeRoot)
            }
        }
        return roots
    }

    private fun hasAnyVisibleId(
        root: AccessibilityNodeInfo,
        ids: List<String>,
    ): Boolean {
        for (id in ids) {
            val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(id) }.getOrNull().orEmpty()
            if (nodes.any { isTrulyVisible(it) }) return true
        }
        return false
    }

    private fun hasAnySelectedVisibleId(
        root: AccessibilityNodeInfo,
        ids: List<String>,
    ): Boolean {
        for (id in ids) {
            val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(id) }.getOrNull().orEmpty()
            if (nodes.any { isTrulyVisible(it) && it.isSelected }) return true
        }
        return false
    }

    private fun hasVisibleEditText(root: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_INSPECTED_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++
            val cls = runCatching { node.className?.toString() }.getOrNull()
            if (cls == EDIT_TEXT_CLASS && isTrulyVisible(node)) {
                return true
            }
            if (depth >= MAX_INSPECTED_DEPTH) continue
            val childCount = runCatching { node.childCount }.getOrDefault(0).coerceAtMost(MAX_CHILDREN_PER_NODE)
            for (i in 0 until childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child to (depth + 1))
            }
        }
        return false
    }

    private fun isTrulyVisible(node: AccessibilityNodeInfo): Boolean {
        val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
        if (!visible) return false
        val rect = Rect()
        runCatching { node.getBoundsInScreen(rect) }
        return rect.width() > 0 && rect.height() > 0
    }

    private const val EDIT_TEXT_CLASS = "android.widget.EditText"
    private const val MAX_INSPECTED_DEPTH = 12
    private const val MAX_INSPECTED_NODES = 120
    private const val MAX_CHILDREN_PER_NODE = 24
}
