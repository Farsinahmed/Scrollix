package com.scrollix.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReadmeLimitationsTest {

    @Test
    fun `readmeContainsAllTenRequiredLimitations`() {
        val readmeFile = listOf(File("README.md"), File("../README.md")).first { it.exists() }
        val text = readmeFile.readText()
        assertTrue("README.md must have ## Limitations section", text.contains("## Limitations"))

        val limitationsSection = text.substringAfter("## Limitations").substringBefore("\n## ")
        val requiredKeywords = listOf(
            "home feed",
            "Instagram Lite",
            "web browser",
            "parental control",
            "Picture-in-picture",
            "audio focus",
            "UNKNOWN",
            "Phone brand battery settings",
            "Play Store",
            "in memory only",
        )
        requiredKeywords.forEach { keyword ->
            assertTrue(
                "README Limitations missing required item keyword '$keyword'",
                limitationsSection.contains(keyword, ignoreCase = true),
            )
        }
    }
}
