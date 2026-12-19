package com.scrollix.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ReleaseManifestHygieneTest {

    private fun releaseManifestFile(): File = listOf(
        File("build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"),
        File("app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"),
    ).first { it.exists() }

    private fun debugManifestFile(): File = listOf(
        File("build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"),
        File("app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"),
    ).first { it.exists() }

    private fun parseDoc(file: File) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).apply {
            documentElement.normalize()
        }

    @Test
    fun `releaseMergedManifestHasOnlyAllowlistedPermissionsAndExportedComponents`() {
        val doc = parseDoc(releaseManifestFile())
        val manifestEl = doc.documentElement
        val releasePackage = manifestEl.getAttribute("package")
        assertTrue(releasePackage.isNotBlank())

        // Explicit permission allowlist: 5 declared + documented AndroidX library permissions.
        val allowedPermissions = setOf(
            // Declared in app/src/main/AndroidManifest.xml:
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.PACKAGE_USAGE_STATS",
            // Added by androidx.work:work-runtime-ktx:
            "android.permission.WAKE_LOCK",
            "android.permission.ACCESS_NETWORK_STATE",
            // Added by androidx.biometric:biometric:
            "android.permission.USE_BIOMETRIC",
            "android.permission.USE_FINGERPRINT",
            // Added by androidx.core:core-ktx for API 33+ internal receivers:
            "$releasePackage.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        )

        val forbiddenAlways = setOf(
            "android.permission.INTERNET",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.QUERY_ALL_PACKAGES",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        )

        val usesPerms = doc.getElementsByTagName("uses-permission")
        val actualPerms = mutableSetOf<String>()
        for (i in 0 until usesPerms.length) {
            val el = usesPerms.item(i) as Element
            val name = el.getAttribute("android:name")
            assertFalse("Forbidden permission found in release manifest: $name", name in forbiddenAlways)
            assertTrue("Unexpected permission outside allowlist: $name", name in allowedPermissions)
            actualPerms.add(name)
        }
        assertTrue("android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in actualPerms)
        assertTrue("android.permission.PACKAGE_USAGE_STATS" in actualPerms)

        // Check backup exclusion
        val appEl = doc.getElementsByTagName("application").item(0) as Element
        assertEquals("false", appEl.getAttribute("android:allowBackup"))
        assertEquals("false", appEl.getAttribute("android:fullBackupContent"))
        assertTrue(appEl.getAttribute("android:dataExtractionRules").isNotBlank())

        // Exact exported=true allowlist: 3 Scrollix components + 3 system-permission-gated AndroidX components.
        val expectedExportedTrue = setOf(
            "com.scrollix.app.MainActivity",
            "com.scrollix.app.ScrollixAccessibilityService",
            "com.scrollix.app.receiver.BootReceiver",
            // Added by androidx.work:work-runtime-ktx (BIND_JOB_SERVICE / DUMP):
            "androidx.work.impl.background.systemjob.SystemJobService",
            "androidx.work.impl.diagnostics.DiagnosticsReceiver",
            // Added by androidx.profileinstaller (DUMP):
            "androidx.profileinstaller.ProfileInstallReceiver",
        )
        val actualExportedTrue = mutableSetOf<String>()
        val componentTags = listOf("activity", "activity-alias", "service", "receiver", "provider")
        for (tag in componentTags) {
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                val name = el.getAttribute("android:name")
                val exported = el.getAttribute("android:exported")
                assertTrue("Component $name must declare android:exported explicitly", exported == "true" || exported == "false")
                assertFalse("Release manifest must not include spike component: $name", name.contains(".spike.") || name.contains("SpikeAccessibilityService"))
                if (exported == "true") {
                    actualExportedTrue.add(name)
                }
            }
        }
        assertEquals(expectedExportedTrue, actualExportedTrue)
    }

    @Test
    fun `debugManifestAddsOnlySpikeAndDebugToolingComponentsAndNoExtraPermissions`() {
        val relDoc = parseDoc(releaseManifestFile())
        val dbgDoc = parseDoc(debugManifestFile())
        val relPkg = relDoc.documentElement.getAttribute("package")
        val dbgPkg = dbgDoc.documentElement.getAttribute("package")

        fun permsOf(doc: org.w3c.dom.Document, pkg: String): Set<String> {
            val nodes = doc.getElementsByTagName("uses-permission")
            val out = mutableSetOf<String>()
            for (i in 0 until nodes.length) {
                val n = (nodes.item(i) as Element).getAttribute("android:name")
                    .replace(pkg, "{APP_ID}")
                out.add(n)
            }
            return out
        }

        fun componentsOf(doc: org.w3c.dom.Document): Set<String> {
            val out = mutableSetOf<String>()
            listOf("activity", "activity-alias", "service", "receiver", "provider").forEach { tag ->
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    out.add((nodes.item(i) as Element).getAttribute("android:name"))
                }
            }
            return out
        }

        assertEquals(permsOf(relDoc, relPkg), permsOf(dbgDoc, dbgPkg))

        val extraInDebug = componentsOf(dbgDoc) - componentsOf(relDoc)
        assertEquals(
            setOf(
                "com.scrollix.app.spike.SpikeAccessibilityService",
                "com.scrollix.app.spike.DebugSpikeActivity",
                // Added by debugImplementation(androidx.compose.ui:ui-tooling / ui-test-manifest):
                "androidx.compose.ui.tooling.PreviewActivity",
                "androidx.activity.ComponentActivity",
            ),
            extraInDebug,
        )
    }
}
