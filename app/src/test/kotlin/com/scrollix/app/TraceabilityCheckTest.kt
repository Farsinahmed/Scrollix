package com.scrollix.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TraceabilityCheckTest {

    @Test
    fun `allTraceabilityRowsReferenceExistingCodeAndTests`() {
        val rootDir = listOf(File("."), File(".."))
            .map { it.canonicalFile }
            .first { File(it, "docs/TRACEABILITY.md").exists() }

        val traceFile = File(rootDir, "docs/TRACEABILITY.md")
        val rows = traceFile.readLines()
            .filter { it.trim().startsWith("|") }
            .drop(2) // header + separator

        assertTrue("Expected traceability rows", rows.size >= 15)

        val allTestContents = rootDir.walkTopDown()
            .filter {
                it.isFile && it.extension == "kt" &&
                    (it.path.replace('\\', '/').contains("/src/test") ||
                        it.path.replace('\\', '/').contains("/src/androidTest"))
            }
            .associate { it.nameWithoutExtension to it.readText() }

        rows.forEach { row ->
            val cols = row.trim().trim('|').split('|').map { it.trim() }
            assertTrue("Row must have 4 columns: $row", cols.size == 4)
            val requirement = cols[0]
            val specSection = cols[1]
            val codeCol = cols[2]
            val testCol = cols[3]

            assertFalse("Empty requirement in $row", requirement.isBlank())
            assertFalse("Empty spec section in $row", specSection.isBlank())
            assertFalse("Empty code location in $row", codeCol.isBlank())
            assertFalse("Empty test reference in $row", testCol.isBlank())

            val codePaths = codeCol.split(',').map { it.trim().trim('`') }.filter { it.isNotBlank() }
            assertTrue("No code paths in $row", codePaths.isNotEmpty())
            codePaths.forEach { rel ->
                val f = File(rootDir, rel)
                assertTrue("Code file does not exist: $rel (for '$requirement')", f.exists())
            }

            val testRefs = testCol.split(',').map { it.trim().trim('`') }.filter { it.isNotBlank() }
            assertTrue("No test refs in $row", testRefs.isNotEmpty())
            testRefs.forEach { ref ->
                val parts = ref.split('#')
                assertTrue("Test ref must be Class#method: $ref", parts.size == 2)
                val simpleClass = parts[0].substringAfterLast('.')
                val methodName = parts[1]
                val fileContent = allTestContents[simpleClass]
                assertTrue("Test class not found: $simpleClass (in $ref)", fileContent != null)
                assertTrue(
                    "Test method '$methodName' not found in $simpleClass",
                    fileContent!!.contains("fun $methodName(") || fileContent.contains("fun `$methodName`("),
                )
            }
        }
    }
}
