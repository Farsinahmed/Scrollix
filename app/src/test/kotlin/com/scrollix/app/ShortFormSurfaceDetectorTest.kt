package com.scrollix.app

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.scrollix.app.accessibility.ShortFormSurfaceDetector
import com.scrollix.core.model.AppCatalog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShortFormSurfaceDetectorTest {

    private fun visibleNode(
        viewId: String? = null,
        className: String = "android.view.View",
        visible: Boolean = true,
        selected: Boolean = false,
        bounds: Rect = Rect(0, 0, 1080, 1920),
    ): AccessibilityNodeInfo {
        val node = Mockito.mock(AccessibilityNodeInfo::class.java)
        Mockito.`when`(node.viewIdResourceName).thenReturn(viewId)
        Mockito.`when`(node.className).thenReturn(className)
        Mockito.`when`(node.isVisibleToUser).thenReturn(visible)
        Mockito.`when`(node.isSelected).thenReturn(selected)
        Mockito.`when`(node.childCount).thenReturn(0)
        Mockito.doAnswer { inv ->
            val out = inv.getArgument<Rect>(0)
            out.set(bounds)
            null
        }.`when`(node).getBoundsInScreen(Mockito.any(Rect::class.java))
        return node
    }

    private fun mockTree(
        nodesByViewId: Map<String, List<AccessibilityNodeInfo>>,
        children: List<AccessibilityNodeInfo> = emptyList(),
    ): AccessibilityNodeInfo {
        val root = Mockito.mock(AccessibilityNodeInfo::class.java)
        Mockito.`when`(root.isVisibleToUser).thenReturn(true)
        Mockito.`when`(root.className).thenReturn("android.widget.FrameLayout")
        Mockito.`when`(root.childCount).thenReturn(children.size)
        children.forEachIndexed { idx, child ->
            Mockito.`when`(root.getChild(idx)).thenReturn(child)
        }
        Mockito.`when`(root.findAccessibilityNodeInfosByViewId(Mockito.anyString())).thenAnswer { inv ->
            val id = inv.getArgument<String>(0)
            nodesByViewId[id].orEmpty()
        }
        return root
    }

    @Test
    fun `instagramReelsCountsOnlyWhenClipsActiveAndNoCommentsOrFeed`() {
        val reelsRoot = mockTree(
            mapOf("com.instagram.android:id/clips_viewer_view_pager" to listOf(visibleNode("com.instagram.android:id/clips_viewer_view_pager"))),
        )
        assertTrue(ShortFormSurfaceDetector.resolveSurfaceFromRoots(listOf(reelsRoot), AppCatalog.INSTAGRAM_PACKAGE))

        val feedRoot = mockTree(emptyMap())
        assertFalse(ShortFormSurfaceDetector.resolveSurfaceFromRoots(listOf(feedRoot), AppCatalog.INSTAGRAM_PACKAGE))

        val commentsOverReels = mockTree(
            mapOf(
                "com.instagram.android:id/clips_viewer_view_pager" to listOf(visibleNode("com.instagram.android:id/clips_viewer_view_pager")),
                "com.instagram.android:id/layout_comment_composer_edittext" to listOf(visibleNode("com.instagram.android:id/layout_comment_composer_edittext")),
            ),
        )
        assertFalse(ShortFormSurfaceDetector.resolveSurfaceFromRoots(listOf(commentsOverReels), AppCatalog.INSTAGRAM_PACKAGE))

        val editTextComposerOverReels = mockTree(
            nodesByViewId = mapOf(
                "com.instagram.android:id/clips_viewer_view_pager" to listOf(visibleNode("com.instagram.android:id/clips_viewer_view_pager")),
            ),
            children = listOf(visibleNode(className = "android.widget.EditText")),
        )
        assertFalse(ShortFormSurfaceDetector.resolveSurfaceFromRoots(listOf(editTextComposerOverReels), AppCatalog.INSTAGRAM_PACKAGE))
    }

    @Test
    fun `youtubeShortsCountsOnlyWhenShortsActiveAndCommentsNotVisible`() {
        val hiddenSheet = visibleNode("com.google.android.youtube:id/engagement_panel_wrapper", visible = false)
        val shortsRoot = mockTree(
            mapOf(
                "com.google.android.youtube:id/reel_recycler" to listOf(visibleNode("com.google.android.youtube:id/reel_recycler")),
                "com.google.android.youtube:id/engagement_panel_wrapper" to listOf(hiddenSheet),
            ),
        )
        assertTrue(ShortFormSurfaceDetector.resolveSurfaceFromRoots(listOf(shortsRoot), AppCatalog.YOUTUBE_PACKAGE))

        val openCommentsOverShorts = mockTree(
            mapOf(
                "com.google.android.youtube:id/reel_recycler" to listOf(visibleNode("com.google.android.youtube:id/reel_recycler")),
                "com.google.android.youtube:id/engagement_panel_wrapper" to listOf(visibleNode("com.google.android.youtube:id/engagement_panel_wrapper", visible = true)),
            ),
        )
        assertFalse(ShortFormSurfaceDetector.resolveSurfaceFromRoots(listOf(openCommentsOverShorts), AppCatalog.YOUTUBE_PACKAGE))

        val homeFeedRoot = mockTree(emptyMap())
        assertFalse(ShortFormSurfaceDetector.resolveSurfaceFromRoots(listOf(homeFeedRoot), AppCatalog.YOUTUBE_PACKAGE))
    }
}
