package com.scrollix.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AccessibilityEventPolicyTest {

    @Test
    fun `serviceOnlyReadsAllowedAccessibilityEventGetters`() {
        val roots = listOf(File("src/main"), File("app/src/main"), File("src/debug"), File("app/src/debug"))
            .filter { it.exists() }
        assertTrue(roots.isNotEmpty())

        val allowedEventProperties = setOf(
            "eventType",
            "packageName",
            "eventTime",
            "scrollDeltaX",
            "scrollDeltaY",
            "TYPE_WINDOW_STATE_CHANGED",
            "TYPE_VIEW_SCROLLED",
            "CONTENT_CHANGE_TYPE_UNDEFINED",
        )
        val forbiddenMethods = listOf(
            "getSource",
            "source",
            "getText",
            "getContentDescription",
            "contentDescription",
            "getClassName",
            "className",
            "getContentChangeTypes",
            "contentChangeTypes",
            "getFromIndex",
            "fromIndex",
            "getToIndex",
            "toIndex",
            "getItemCount",
            "itemCount",
        )

        val serviceFiles = roots.flatMap { it.walkTopDown().filter { f -> f.isFile && f.name.endsWith("AccessibilityService.kt") }.toList() }
        assertTrue(serviceFiles.isNotEmpty())

        val eventAccessorRegex = Regex("""\bevent\.([A-Za-z_][A-Za-z0-9_]*)""")
        serviceFiles.forEach { file ->
            val text = file.readText()
            eventAccessorRegex.findAll(text).forEach { match ->
                val prop = match.groupValues[1]
                assertTrue(
                    "Disallowed AccessibilityEvent accessor 'event.$prop' in ${file.path}",
                    prop in allowedEventProperties,
                )
            }
            forbiddenMethods.forEach { forbidden ->
                assertFalse(
                    "Forbidden AccessibilityEvent API 'event.$forbidden' found in ${file.path}",
                    text.contains("event.$forbidden"),
                )
            }
        }
    }

    @Test
    fun `noHardcodedApplicationIdInMainSourceSets`() {
        val mainDirs = listOf(
            File("src/main"),
            File("app/src/main"),
            File("../core/model/src/main"),
            File("../core/database/src/main"),
            File("../core/domain/src/main"),
            File("../core/data/src/main"),
            File("core/model/src/main"),
            File("core/database/src/main"),
            File("core/domain/src/main"),
            File("core/data/src/main"),
        ).filter { it.exists() }.distinctBy { it.canonicalPath }

        assertTrue(mainDirs.isNotEmpty())
        val literalAppIdRegex = Regex(""""com\.scrollix\.app(\.debug)?(\.[^"]*)?"""")
        mainDirs.forEach { dir ->
            dir.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
                .forEach { file ->
                    val text = file.readText()
                    assertFalse(
                        "Hardcoded applicationId literal 'com.scrollix.app.debug' found in ${file.path}",
                        text.contains("com.scrollix.app.debug"),
                    )
                    literalAppIdRegex.findAll(text).forEach { match ->
                        val value = match.value.trim('"')
                        assertFalse(
                            "Hardcoded applicationId string '$value' found in ${file.path}",
                            value == "com.scrollix.app" || value.startsWith("com.scrollix.app.fileprovider"),
                        )
                    }
                }
        }
    }

    @Test
    fun `browserUrlReaderRestrictsInspectionToKnownBrowsers`() {
        val files = listOf(
            File("src/main/kotlin/com/scrollix/app/accessibility/BrowserUrlReader.kt"),
            File("app/src/main/kotlin/com/scrollix/app/accessibility/BrowserUrlReader.kt"),
        ).filter { it.exists() }
        assertTrue(files.isNotEmpty())
        val text = files.first().readText()
        assertTrue(text.contains("WebBrowserCatalog.isBrowser"))
        assertTrue(text.contains("WebHostMatcher.matchTrackedAppForUrl"))
        assertFalse("BrowserUrlReader must never log URLs", text.contains("android.util.Log"))
    }
}
