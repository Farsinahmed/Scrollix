package com.scrollix.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebHostMatcherTest {

    @Test
    fun `matchesYoutubeAndInstagramUrlsOnly`() {
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, WebHostMatcher.matchTrackedAppForUrl("youtube.com/shorts/abc123"))
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, WebHostMatcher.matchTrackedAppForUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, WebHostMatcher.matchTrackedAppForUrl("https://www.youtube.com"))
        assertEquals(AppCatalog.YOUTUBE_PACKAGE, WebHostMatcher.matchTrackedAppForUrl("youtu.be/abc"))

        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, WebHostMatcher.matchTrackedAppForUrl("instagram.com/reels/xyz"))
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, WebHostMatcher.matchTrackedAppForUrl("https://www.instagram.com/"))
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, WebHostMatcher.matchTrackedAppForUrl("https://m.instagram.com/p/123"))
    }

    @Test
    fun `shortFormWebUrlMatchesOnlyYoutubeShortsAndInstagramReels`() {
        assertTrue(WebHostMatcher.isShortFormWebUrl("https://m.youtube.com/shorts/abc123"))
        assertTrue(WebHostMatcher.isShortFormWebUrl("youtube.com/shorts"))
        assertTrue(WebHostMatcher.isShortFormWebUrl("https://www.instagram.com/reels/xyz"))
        assertTrue(WebHostMatcher.isShortFormWebUrl("instagram.com/reel/abc/"))

        assertFalse(WebHostMatcher.isShortFormWebUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(WebHostMatcher.isShortFormWebUrl("https://www.youtube.com/"))
        assertFalse(WebHostMatcher.isShortFormWebUrl("https://www.instagram.com/"))
        assertFalse(WebHostMatcher.isShortFormWebUrl("https://www.instagram.com/p/123"))
        assertFalse(WebHostMatcher.isShortFormWebUrl("https://youtube.com.evil.org/shorts/123"))
    }

    @Test
    fun `rejectsSpoofedLookalikeDomainsSchemesAndQueries`() {
        assertNull(WebHostMatcher.matchTrackedAppForUrl("https://youtube.com.evil.org/shorts"))
        assertNull(WebHostMatcher.matchTrackedAppForUrl("https://evil-instagram.com"))
        assertNull(WebHostMatcher.matchTrackedAppForUrl("https://google.com/search?q=youtube.com"))
        assertNull(WebHostMatcher.matchTrackedAppForUrl("javascript:youtube.com"))
        assertNull(WebHostMatcher.matchTrackedAppForUrl("youtube shorts"))
        assertNull(WebHostMatcher.matchTrackedAppForUrl("https://user@youtube.com@evil.com"))
        assertNull(WebHostMatcher.matchTrackedAppForUrl(""))
        assertNull(WebHostMatcher.matchTrackedAppForUrl(null))
    }
}
