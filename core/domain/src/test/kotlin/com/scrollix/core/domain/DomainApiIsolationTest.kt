package com.scrollix.core.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DomainApiIsolationTest {

    @Test
    fun `domainModuleHasNoDirectSystemClockCalls`() {
        val domainMainDir = listOf(
            File("src/main"),
            File("core/domain/src/main"),
        ).first { it.exists() }

        val forbidden = listOf(
            "System.currentTimeMillis",
            "SystemClock",
            "Settings.Global",
            "TimeZone.getDefault",
        )

        val files = domainMainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(files.isNotEmpty())
        files.forEach { file ->
            val text = file.readText()
            forbidden.forEach { api ->
                assertFalse(
                    "Forbidden direct API '$api' found in ${file.path}",
                    text.contains(api),
                )
            }
        }
    }
}
