package com.anvret.androidnotes.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageBudgetTest {
    @Test
    fun `images that fit are not reduced`() {
        val budget = ImageBudget(pages = 2, bytes = 100)
        assertEquals(1f, budget.scaleOfPage(50), 0f)
        assertEquals(1f, budget.scaleOfPage(50), 0f)
    }

    @Test
    fun `a page that needs too much is reduced to its share`() {
        val budget = ImageBudget(pages = 4, bytes = 400)
        assertEquals("a quarter of the pixels", 0.5f, budget.scaleOfPage(400), 1e-6f)
        assertEquals("the others keep theirs", 1f, budget.scaleOfPage(100), 0f)
    }

    @Test
    fun `what a page leaves goes to the next ones`() {
        val budget = ImageBudget(pages = 3, bytes = 300)
        budget.scaleOfPage(0)
        assertEquals(1f, budget.scaleOfPage(150), 0f)
        assertEquals(1f, budget.scaleOfPage(150), 0f)
    }

    @Test
    fun `the total is never exceeded`() {
        val budget = ImageBudget(pages = 100, bytes = 1_000)
        val used =
            (1..100).sumOf { 77 * it * budget.scaleOfPage(77L * it).toDouble().let { s -> s * s } }
        assertTrue(used <= 1_000.1)
    }
}
