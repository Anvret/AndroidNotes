package com.anvret.androidnotes.data.merge

import com.anvret.androidnotes.data.HiddenInk
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CASES = 20_000

class MergeRulesTest {
    // Properties, on many generated copies.

    @Test
    fun `copies of a page merge the same in any order, any grouping, and again`() {
        val copies = RandomCopies(Random(87))
        repeat(CASES) {
            val isDamaged = it % 2 == 0
            assertSameInAnyOrder(
                copies.pageState(isDamaged = isDamaged),
                copies.pageState(isDamaged = isDamaged),
                copies.pageState(isDamaged = isDamaged),
                ::mergePages,
            )
        }
    }

    @Test
    fun `the row of a page is what the ADR says of all its copies`() {
        val copies = RandomCopies(Random(91))
        repeat(CASES) {
            val states = List(3) { copies.pageState() }
            val rows = states.map { it.page }
            val merged = states.reduce(::mergePages).page
            assertEquals(
                expectedDeletedAt(
                    rows.map { it.updatedAt to it.deletedAt },
                    states.flatMap { it.content.dates },
                ),
                merged.deletedAt,
            )
            val newest = rows.maxOf { it.updatedAt }
            assertEquals(newest, merged.updatedAt)
            val papers =
                rows
                    .filter { it.updatedAt == newest }
                    .map { Triple(it.format, it.orientation, it.size) }
            assertTrue(Triple(merged.format, merged.orientation, merged.size) in papers)
        }
    }

    @Test
    fun `rows of a notebook merge the same in any order, any grouping, and again`() {
        val copies = RandomCopies(Random(88))
        val random = Random(89)
        repeat(CASES) {
            // The ink that each copy knows only grows when they are merged.
            fun state() = copies.notebook() to random.nextLong(8).takeIf { it > 0 }
            assertSameInAnyOrder(state(), state(), state()) { a, b ->
                val lastInkAt = listOfNotNull(a.second, b.second).maxOrNull()
                mergeNotebooks(a.first, b.first, lastInkAt) to lastInkAt
            }
        }
    }

    @Test
    fun `no stroke is lost, nor hidden without a newer deletion`() {
        val copies = RandomCopies(Random(90))
        repeat(CASES) {
            val a = copies.pageState()
            val b = copies.pageState()
            val merged = mergePages(a, b)
            val strokes = merged.content.strokes.associateBy { it.id }
            for ((one, other) in listOf(a to b, b to a)) {
                val others = other.content.strokes.associateBy { it.id }
                for (stroke in one.content.strokes) {
                    val result = assertNotNullStroke(strokes[stroke.id])
                    if (stroke.deletedAt != null || result.deletedAt == null) continue
                    val winner = assertNotNullStroke(others[stroke.id])
                    assertTrue(winner.deletedAt != null && winner.updatedAt > stroke.updatedAt)
                }
                if (one.page.deletedAt == null && merged.page.deletedAt != null) {
                    assertTrue(other.page.updatedAt > one.page.updatedAt)
                    val ink = one.content.lastChangeAt ?: continue
                    assertTrue(checkNotNull(other.page.deletedAt) >= ink)
                }
            }
        }
    }

    private fun <T> assertSameInAnyOrder(a: T, b: T, c: T, merge: (T, T) -> T) {
        val ab = merge(a, b)
        assertEquals("commutative: $a, $b", ab, merge(b, a))
        assertEquals("associative: $a, $b, $c", merge(ab, c), merge(a, merge(b, c)))
        assertEquals("idempotent: $a, $b", ab, merge(ab, ab))
        assertEquals("repeated: $a, $b", ab, merge(ab, a))
        assertEquals("repeated: $a, $b", ab, merge(ab, b))
    }

    private fun assertNotNullStroke(stroke: Stroke?): Stroke {
        assertNotNull(stroke)
        return checkNotNull(stroke)
    }

    // Strokes and images.

    @Test
    fun `the strokes of both copies are kept, in drawing order`() {
        assertEquals(
            listOf(stroke(0), stroke(1), stroke(2)),
            mergeStrokes(listOf(stroke(2), stroke(0)), listOf(stroke(1), stroke(0))),
        )
    }

    @Test
    fun `the newest deletion or restoration of a stroke wins`() {
        val erased = stroke(0).withDeletedAt(5_000, now = 5_000)
        val restored = erased.withDeletedAt(null, now = 6_000)

        assertEquals(erased, mergeStrokes(listOf(stroke(0)), listOf(erased)).single())
        assertEquals(restored, mergeStrokes(listOf(restored), listOf(erased)).single())
    }

    @Test
    fun `a stroke deleted and restored at the same time stays visible`() {
        val erased = stroke(0).copy(updatedAt = 5_000, deletedAt = 5_000)
        val restored = erased.copy(deletedAt = null)

        assertEquals(restored, mergeStrokes(listOf(erased), listOf(restored)).single())
    }

    @Test
    fun `if the ink of a stroke differs, the most complete is kept with the newest deletion`() {
        val full = stroke(0)
        val cut =
            full.copy(
                points =
                    StrokePoints(
                        IntArray(0),
                        IntArray(0),
                        IntArray(0),
                    ),
                updatedAt = 9_000,
                deletedAt = 9_000,
            )

        val expected = full.copy(updatedAt = 9_000, deletedAt = 9_000)
        assertEquals(expected, mergeStrokes(listOf(full), listOf(cut)).single())
        assertEquals(expected, mergeStrokes(listOf(cut), listOf(full)).single())
    }

    @Test
    fun `the newest state of an image wins, then the greater device`() {
        val old = image(0)
        val moved = old.copy(updatedAt = 2_000, centerX = 1)
        val movedElsewhere = moved.copy(deviceId = UUID(-1, -1), centerX = 2)

        fun merge(a: PageImage, b: PageImage) =
            mergeContents(
                    PageContent(emptyList(), listOf(a)),
                    PageContent(emptyList(), listOf(b)),
                )
                .images
                .single()

        assertEquals(moved, merge(old, moved))
        assertEquals(movedElsewhere, merge(moved, movedElsewhere))
        assertEquals(movedElsewhere, merge(movedElsewhere, moved))
    }

    @Test
    fun `an image deleted on one side and changed on the other follows the last change`() {
        val image = image(0)
        val deleted = image.copy(updatedAt = 3_000, deletedAt = 3_000)
        val locked = image.copy(updatedAt = 2_000, isLocked = true)
        val croppedLater =
            image.copy(updatedAt = 4_000, crop = ImageCrop(0f, 0f, 0.5f, 1f), width = 40_000)

        fun merge(a: PageImage, b: PageImage) =
            mergeImages(listOf(a), listOf(b)).single().also {
                assertEquals("in any order", it, mergeImages(listOf(b), listOf(a)).single())
            }

        assertEquals(deleted, merge(deleted, locked))
        assertEquals(croppedLater, merge(deleted, croppedLater))
        // Same device, same date: the deletion loses, like for strokes.
        val sameTime = image.copy(updatedAt = 3_000, centerX = 1)
        assertEquals(sameTime, merge(deleted, sameTime))
    }

    @Test
    fun `images of both copies are all kept, in drawing order`() {
        val mine = image(1)
        val theirs = image(0)
        assertEquals(listOf(theirs, mine), mergeImages(listOf(mine), listOf(theirs)))
        assertEquals(listOf(mine), mergeImages(listOf(mine), emptyList()))
    }

    // Pages.

    @Test
    fun `a page moved here and deleted there follows the last of the two`() {
        val moved = PAGE.copy(orderKey = FractionalIndex("a5"), updatedAt = 5_000)
        val deleted = PAGE.copy(updatedAt = 6_000, deletedAt = 6_000)
        val ink = PageContent(listOf(stroke(0)))

        assertEquals(deleted, merge(moved, ink, deleted, ink))
        val movedLater = moved.copy(updatedAt = 7_000)
        assertEquals(movedLater, merge(movedLater, ink, deleted, ink))
    }

    @Test
    fun `any change of the ink newer than the deletion brings the page back`() {
        val deleted = PAGE.copy(updatedAt = 5_000, deletedAt = 5_000)
        val before = PageContent(listOf(stroke(0)))
        val drawn = PageContent(listOf(stroke(0), stroke(1).copy(updatedAt = 5_001)))
        val erased = PageContent(listOf(stroke(0).withDeletedAt(5_001, now = 5_001)))
        val image = image(0).copy(updatedAt = 5_001)
        val changed = PageContent(listOf(stroke(0)), listOf(image))

        for (after in listOf(drawn, erased, changed)) {
            assertEquals(deleted.copy(deletedAt = null), merge(deleted, before, PAGE, after))
        }
        val sameTime = PageContent(listOf(stroke(0), stroke(1).copy(updatedAt = 5_000)))
        assertEquals("not newer", deleted, merge(deleted, before, PAGE, sameTime))
    }

    @Test
    fun `the deletion of a page that was empty there hides the older ink of here`() {
        // An empty last page, removed by the app when its notebook was left.
        val removed = PAGE.copy(updatedAt = 9_000, deletedAt = 9_000)
        val ink = PageContent(listOf(stroke(0)))

        assertEquals(removed, merge(PAGE, ink, removed, PageContent(emptyList())))
    }

    @Test
    fun `a page deleted in both copies keeps the newest deletion`() {
        val deletedWithInk = PAGE.copy(updatedAt = 5, deletedAt = 5)
        val deletedEmpty = PAGE.copy(updatedAt = 9, deletedAt = 9)
        fun inkFrom(time: Long) = PageContent(listOf(stroke(0).copy(updatedAt = time)))
        val empty = PageContent(emptyList())

        assertEquals(9L, merge(deletedWithInk, inkFrom(1), deletedEmpty, empty).deletedAt)
        assertEquals(
            "newer than one",
            9L,
            merge(deletedWithInk, inkFrom(7), deletedEmpty, empty).deletedAt,
        )
        assertNull(
            "newer than both",
            merge(deletedWithInk, inkFrom(10), deletedEmpty, empty).deletedAt,
        )
        val sameTime = deletedEmpty.copy(deletedAt = 4)
        assertEquals("the first", 4L, merge(sameTime, empty, deletedEmpty, empty).deletedAt)
    }

    @Test
    fun `the newest paper wins, then the larger one`() {
        val smaller = PAGE.withFormat(PageFormat.A5).copy(updatedAt = 9_000)
        val ink = PageContent(listOf(stroke(0)))

        assertEquals(smaller, merge(PAGE, ink, smaller, PageContent(emptyList())))
        val sameTime = smaller.copy(updatedAt = PAGE.updatedAt)
        assertEquals(PAGE, merge(PAGE, PageContent(emptyList()), sameTime, ink))
    }

    @Test
    fun `ink that does not show is told, but not what crosses the edge of its own page`() {
        fun line(vararg xMm: Int) =
            stroke(
                0,
                points =
                    StrokePoints(
                        IntArray(xMm.size) { xMm[it] * 1_000 },
                        IntArray(xMm.size) { 50_000 },
                        IntArray(xMm.size),
                    ),
            )
        fun hidden(page: Page, stroke: Stroke, image: PageImage? = null) =
            PageState(page, PageContent(listOf(stroke), listOfNotNull(image)))
                .hiddenInk(listOf(PAGE.size, page.size))
        val a5 = PAGE.withFormat(PageFormat.A5)
        val deleted = PAGE.copy(deletedAt = 5)
        val none = emptySet<HiddenInk>()
        val cut = setOf(HiddenInk.PAST_THE_EDGE)

        assertEquals("crosses the edge", none, hidden(PAGE, line(100, 230)))
        assertEquals("crosses that of both", none, hidden(a5, line(100, 230)))
        assertEquals("showed on A4", cut, hidden(a5, line(100, 160)))
        assertEquals("entirely out, on any paper", cut, hidden(PAGE, line(220, 230)))
        assertEquals("erased", none, hidden(a5, line(160).withDeletedAt(5, now = 5)))
        assertEquals(setOf(HiddenInk.ON_DELETED_PAGE), hidden(deleted, line(1)))
        assertEquals(none, hidden(deleted, line(1).withDeletedAt(5, now = 5)))
    }

    @Test
    fun `the part of an image that showed on the other paper is told`() {
        // 40 x 20 mm in the middle of the height of an A5 page, 148 mm wide.
        fun imageAt(xMm: Int, change: PageImage.() -> PageImage = { this }) =
            image(0)
                .copy(centerX = xMm * 1_000, centerY = 100_000, width = 40_000, height = 20_000)
                .change()
        fun isCut(image: PageImage, page: Page = PAGE.withFormat(PageFormat.A5)): Boolean =
            PageState(page, PageContent(emptyList(), listOf(image)))
                .hiddenInk(listOf(PAGE.size, page.size)) == setOf(HiddenInk.PAST_THE_EDGE)
        val quarterTurn = (Math.PI / 2).toFloat()

        assertFalse("exactly to the edge", isCut(imageAt(128)))
        assertTrue("its center still shows", isCut(imageAt(140)))
        assertTrue("entirely out", isCut(imageAt(180)))
        assertFalse("erased", isCut(imageAt(180) { copy(deletedAt = 5) }))
        assertFalse("crosses the edge of its only paper", isCut(imageAt(200), PAGE))
        assertTrue("only touches its paper", isCut(imageAt(230), PAGE))
        assertFalse("crosses the left of both", isCut(imageAt(0)))
        // 20 mm wide once turned.
        assertFalse("turned", isCut(imageAt(138) { copy(rotation = quarterTurn) }))
        assertTrue("turned too close", isCut(imageAt(139) { copy(rotation = quarterTurn) }))
        assertFalse("cropped", isCut(imageAt(148) { copy(crop = ImageCrop(0f, 0f, 0.5f, 1f)) }))
        assertTrue(
            "the wrong side cropped",
            isCut(imageAt(148) { copy(crop = ImageCrop(0.5f, 0f, 1f, 1f)) }),
        )
        // The left half goes to the top: from 80 to 100 mm down.
        val turnedCrop = { yMm: Int ->
            imageAt(74) {
                copy(
                    centerY = yMm * 1_000,
                    rotation = quarterTurn,
                    crop = ImageCrop(0f, 0f, 0.5f, 1f),
                )
            }
        }
        assertFalse("cropped, then turned clockwise", isCut(turnedCrop(210)))
        assertTrue(isCut(turnedCrop(211)))
    }

    // Notebooks.

    @Test
    fun `the last title wins, and newer ink takes the notebook out of the trash`() {
        val renamed = NOTEBOOK.copy(title = "Physics", updatedAt = 3)
        val deleted = NOTEBOOK.copy(updatedAt = 5, deletedAt = 5)

        assertEquals(renamed, mergeNotebooks(NOTEBOOK, renamed, lastInkAt = null))
        assertEquals(deleted, mergeNotebooks(renamed, deleted, lastInkAt = 5))
        assertEquals(
            deleted.copy(deletedAt = null),
            mergeNotebooks(renamed, deleted, lastInkAt = 6),
        )
    }

    private fun merge(a: Page, inkOfA: PageContent, b: Page, inkOfB: PageContent): Page {
        val merged = mergePages(PageState(a, inkOfA), PageState(b, inkOfB)).page
        assertEquals(merged, mergePages(PageState(b, inkOfB), PageState(a, inkOfA)).page)
        return merged
    }
}
