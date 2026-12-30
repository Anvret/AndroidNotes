package com.anvret.androidnotes.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportNamesTest {
    private val names = ExportNames("Sans titre") { title, number -> "$title - page $number" }

    @Test
    fun `a file has the title of the notebook, and the page number if there is one`() {
        assertEquals("Été 2026.pdf", names.fileName("Été 2026", null))
        assertEquals("Maths - page 3.pdf", names.fileName("Maths", 3))
    }

    @Test
    fun `characters that a file system refuses are replaced`() {
        assertEquals("a b c.pdf", names.fileName("../a/b\\:*?\"<>|\n\u0000c. ", null))
        assertEquals("lone half.pdf", names.fileName("lone\uD83D half", null))
    }

    @Test
    fun `a title with nothing left is replaced`() {
        for (title in listOf("", "  ", "..", "///")) {
            assertEquals("Sans titre.pdf", names.fileName(title, null))
        }
    }

    @Test
    fun `a long title is cut between two characters`() {
        // 4 bytes and 2 chars each.
        val name = names.fileName("\uD83D\uDE00".repeat(300), 100)

        assertEquals("\uD83D\uDE00".repeat(50) + " - page 100.pdf", name)
        assertTrue(name.toByteArray().size < 255)
    }
}
