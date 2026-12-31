package com.anvret.androidnotes.data.merge

import com.anvret.androidnotes.data.HiddenInk
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.UUID_BYTE_ORDER
import java.util.EnumSet
import java.util.UUID

/*
 * The rules that make one notebook of two copies (ADR 0001, 0005 and 0007). Pure functions.
 *
 * Every rule gives the same result in any order, in any grouping, and when it is repeated: each
 * value is the greatest of an order that does not depend on which copy it comes from. For two
 * changes made at the same time that order looks at the values themselves, because the `deviceId`
 * of a stroke, a page or a notebook is that of its creator, the same in both copies.
 *
 * A deletion made at the same time as another change always loses: ink too many can be erased
 * again, ink deleted by mistake cannot be found again.
 */

/** A page as one copy of its notebook knows it. */
internal data class PageState(val page: Page, val content: PageContent)

/** All the strokes of both copies, in drawing order, the deleted ones included. */
internal fun mergeStrokes(a: List<Stroke>, b: List<Stroke>): List<Stroke> =
    union(a, b, { it.id }, ::mergeStroke).sortedWith(Stroke.DRAWING_ORDER)

/** The strokes and the images of both copies, in drawing order, the deleted ones included. */
internal fun mergeContents(a: PageContent, b: PageContent) =
    PageContent(
        mergeStrokes(a.strokes, b.strokes),
        union(a.images, b.images, { it.id }) { x, y -> maxOf(x, y, IMAGE_ORDER) }
            .sortedWith(PageImage.DRAWING_ORDER),
    )

/**
 * Two copies of one page. For what the user chose, the newest `updatedAt` wins, with two exceptions
 * that keep ink on screen:
 * - **The paper** (format, orientation, size) can only change before a page receives ink. So a copy
 *   without ink does not change that of a copy with ink, which would then go past the edge. If both
 *   have ink, the larger paper wins.
 * - **The deletion** is cancelled by any ink newer than it. It does not count at all when it was
 *   made on a copy without any ink, like the empty last pages that the app removes: nobody wanted
 *   to delete the ink of the other copy.
 */
internal fun mergePages(a: PageState, b: PageState): PageState {
    val content = mergeContents(a.content, b.content)
    val newest = maxOf(a.page, b.page, PAGE_ORDER)
    val papers =
        when {
            a.content.isEmpty && !b.content.isEmpty -> listOf(b.page)
            b.content.isEmpty && !a.content.isEmpty -> listOf(a.page)
            !a.content.isEmpty -> listOf(a.page, b.page)
            // Without ink the paper is a choice like the others.
            else -> listOf(a.page, b.page).filter { it.updatedAt == newest.updatedAt }
        }
    val paper = papers.maxWith(PAPER_ORDER)
    fun deletedAt(copy: PageState) =
        copy.page.deletedAt.takeIf { !copy.content.isEmpty || content.isEmpty }
    val deletedAt = mergeDeletions(a.page.updatedAt, deletedAt(a), b.page.updatedAt, deletedAt(b))
    val page =
        newest.copy(
            format = paper.format,
            orientation = paper.orientation,
            size = paper.size,
            deletedAt = deletedAt.unlessInkSince(content.lastChangeAt),
        )
    return PageState(page, content)
}

/**
 * Two rows of one notebook: the newest wins.
 *
 * @param lastInkAt the greatest [lastChangeAt] of its pages, once merged. Ink newer than the
 *   deletion brings the notebook back.
 */
internal fun mergeNotebooks(a: Notebook, b: Notebook, lastInkAt: Long?): Notebook =
    maxOf(a, b, NOTEBOOK_ORDER)
        .copy(
            deletedAt =
                mergeDeletions(a.updatedAt, a.deletedAt, b.updatedAt, b.deletedAt)
                    .unlessInkSince(lastInkAt),
        )

/**
 * When the ink or an image last changed, or null if the page never received any. A stroke drawn,
 * erased or restored counts, and so does an image added, changed or deleted: all of them say that
 * someone was using the page then.
 */
internal val PageContent.lastChangeAt: Long?
    get() =
        listOfNotNull(strokes.maxOfOrNull { it.updatedAt }, images.maxOfOrNull { it.updatedAt })
            .maxOrNull()

/**
 * What does not show of the ink of a merged page.
 *
 * @param papers the sizes that the page had in the copies
 */
internal fun PageState.hiddenInk(papers: List<PageSize>): Set<HiddenInk> {
    val strokes = content.strokes.filter { it.deletedAt == null && it.points.size > 0 }
    val images = content.images.filter { it.deletedAt == null }
    val hidden = EnumSet.noneOf(HiddenInk::class.java)
    if (page.deletedAt != null && (strokes.isNotEmpty() || images.isNotEmpty())) {
        hidden += HiddenInk.ON_DELETED_PAGE
    }
    // A stroke can cross the edge of its own page: only what showed on a copy counts.
    val others = papers.filter { it != page.size }
    fun isCut(points: StrokePoints): Boolean {
        val indexes = 0 until points.size
        return indexes.none { page.size.contains(points.x(it), points.y(it)) } ||
            others.any { paper ->
                indexes.any {
                    paper.contains(points.x(it), points.y(it)) &&
                        !page.size.contains(points.x(it), points.y(it))
                }
            }
    }
    if (
        strokes.any { isCut(it.points) } ||
            images.any { !page.size.contains(it.centerX, it.centerY) }
    ) {
        hidden += HiddenInk.PAST_THE_EDGE
    }
    return hidden
}

/** @param x in micrometers, like [y] */
private fun PageSize.contains(x: Int, y: Int): Boolean =
    x >= 0 && y >= 0 && x <= widthMm * 1_000 && y <= heightMm * 1_000

/** Whether the page never received any ink. Deleted strokes count as ink. */
internal val PageContent.isEmpty: Boolean
    get() = strokes.isEmpty() && images.isEmpty()

/** Whether only the deletion of the stroke can differ. */
internal fun Stroke.hasSameInkAs(other: Stroke): Boolean =
    this == other.copy(updatedAt = updatedAt, deletedAt = deletedAt)

/**
 * The deletion is the only thing that changes in a stroke: the newest wins. The ink should be the
 * same on both sides. If it is not, one of them is damaged: the ink with the most points is kept,
 * whatever the dates say.
 */
private fun mergeStroke(a: Stroke, b: Stroke): Stroke {
    if (a == b) return a
    val merged =
        maxOf(a, b, INK_ORDER)
            .copy(
                updatedAt = maxOf(a.updatedAt, b.updatedAt),
                deletedAt = mergeDeletions(a.updatedAt, a.deletedAt, b.updatedAt, b.deletedAt),
            )
    // The same object if nothing changed: it is quicker to compare.
    return if (merged == a) a else merged
}

/** The deletion that the newest change left. For two at the same time, none, or the first one. */
private fun mergeDeletions(
    updatedAtA: Long,
    deletedAtA: Long?,
    updatedAtB: Long,
    deletedAtB: Long?,
): Long? =
    when {
        updatedAtA > updatedAtB -> deletedAtA
        updatedAtA < updatedAtB -> deletedAtB
        deletedAtA == null || deletedAtB == null -> null
        else -> minOf(deletedAtA, deletedAtB)
    }

/** `updatedAt` stays as it is: a state that is not deleted wins over the same one deleted. */
private fun Long?.unlessInkSince(lastInkAt: Long?): Long? = takeIf {
    this == null || lastInkAt == null || lastInkAt <= this
}

private fun <T : Any> union(a: List<T>, b: List<T>, id: (T) -> UUID, merge: (T, T) -> T): List<T> {
    val result = LinkedHashMap<UUID, T>((a.size + b.size) * 2)
    for (value in a) result.merge(id(value), value, merge)
    for (value in b) result.merge(id(value), value, merge)
    return result.values.toList()
}

// The orders. Two values that one of them finds equal are the same, for what it is about.

/** What the user chose for a page, except its paper. */
private val PAGE_ORDER: Comparator<Page> =
    compareBy<Page> { it.updatedAt }
        .thenBy { it.orderKey }
        .thenBy { it.background }
        .thenBy { it.source?.hash?.value }
        .thenBy { it.source?.kind }
        .thenBy { it.source?.pageIndex }
        .thenBy { it.createdAt }
        .thenBy(UUID_BYTE_ORDER) { it.deviceId }

private val PAPER_ORDER: Comparator<Page> =
    compareBy<Page> { it.size.widthMm * it.size.heightMm }
        .thenBy { it.size.widthMm }
        .thenBy { it.size.heightMm }
        .thenBy { it.format }
        .thenBy { it.orientation }

private val NOTEBOOK_ORDER: Comparator<Notebook> =
    compareBy<Notebook> { it.updatedAt }
        .thenBy { it.title }
        .thenBy { it.defaultFormat }
        .thenBy { it.defaultOrientation }
        .thenBy { it.defaultBackground }
        .thenBy { it.createdAt }
        .thenBy(UUID_BYTE_ORDER) { it.deviceId }

/** Starts like [PageImage.isNewerThan]. The rest is for two states of one device and one date. */
private val IMAGE_ORDER: Comparator<PageImage> =
    compareBy<PageImage> { it.updatedAt }
        .thenBy(UUID_BYTE_ORDER) { it.deviceId }
        .thenBy { it.deletedAt == null }
        .thenBy { it.deletedAt }
        .thenBy { it.orderKey }
        .thenBy { it.assetHash.value }
        .thenBy { it.centerX }
        .thenBy { it.centerY }
        .thenBy { it.width }
        .thenBy { it.height }
        .thenBy { it.rotation }
        .thenBy { it.crop.left }
        .thenBy { it.crop.top }
        .thenBy { it.crop.right }
        .thenBy { it.crop.bottom }
        .thenBy { it.isLocked }
        .thenBy { it.createdAt }

private val POINTS_ORDER: Comparator<StrokePoints> = Comparator { a, b ->
    var result = a.size.compareTo(b.size)
    if (result == 0) result = a.hasPressure.compareTo(b.hasPressure)
    if (result == 0) result = a.hasTilt.compareTo(b.hasTilt)
    if (result == 0) result = a.hasOrientation.compareTo(b.hasOrientation)
    var index = 0
    while (result == 0 && index < a.size) {
        result = a.x(index).compareTo(b.x(index))
        if (result == 0) result = a.y(index).compareTo(b.y(index))
        if (result == 0) result = a.t(index).compareTo(b.t(index))
        if (result == 0 && a.hasPressure) result = a.pressure(index).compareTo(b.pressure(index))
        if (result == 0 && a.hasTilt) result = a.tilt(index).compareTo(b.tilt(index))
        if (result == 0 && a.hasOrientation) {
            result = a.orientation(index).compareTo(b.orientation(index))
        }
        index++
    }
    result
}

/** Everything in a stroke, except its deletion. */
private val INK_ORDER: Comparator<Stroke> =
    compareBy<Stroke, StrokePoints>(POINTS_ORDER) { it.points }
        .thenBy { it.orderKey }
        .thenBy { it.tool }
        .thenBy { it.brushVersion }
        .thenBy { it.color }
        .thenBy { it.width }
        .thenBy { it.opacity }
        .thenBy { it.createdAt }
        .thenBy(UUID_BYTE_ORDER) { it.deviceId }
