package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.merge.hasSameInkAs
import com.anvret.androidnotes.data.merge.mergeImages
import com.anvret.androidnotes.data.merge.mergeStrokes
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.PageImage
import java.util.UUID

/** How many changes a page remembers for the pictures drawn before them. */
private const val MAX_CHANGES = 256

/**
 * The ink of a loaded page at one moment. Immutable: an edit makes another one, so a worker thread
 * can draw from the one it was given while the main thread goes on.
 *
 * It remembers the last strokes that appeared or disappeared, so that a picture of an older
 * [version] can tell what it misses, and whether it is still right ([changesSince]).
 */
class PageInk
private constructor(
    /** In drawing order. The deleted strokes and the wet ones are there too. */
    val strokes: List<PageStroke>,
    /** Why the page must not be written on, or null when it can be. */
    val readOnly: ReadOnlyReason?,
    /** The same object for all the versions made from one loading of the page. */
    val origin: Any,
    /** Increases when what the dry layer shows changes. */
    val version: Int,
    private val changes: List<Change>,
    /** The oldest version [changes] can be counted from. */
    private val changesFrom: Int,
    /** The last changes of the edits that only add or only delete, see [addedAloneSince]. */
    private val aloneChanges: List<Change>,
    private val lastOrderKey: FractionalIndex?,
    /**
     * In drawing order, under all the strokes, the deleted ones too. They are not in the pictures
     * of the ink: a change of theirs is not another [version].
     */
    val images: List<PageImage>,
) {
    constructor(
        content: PageStrokes,
    ) : this(
        strokes =
            content.strokes
                .map { PageStroke(it, isWet = false) }
                .sortedWith(PageStroke.DRAWING_ORDER),
        readOnly = content.readOnly,
        origin = Any(),
        version = 0,
        changes = emptyList(),
        changesFrom = 0,
        aloneChanges = emptyList(),
        lastOrderKey = content.strokes.maxOfOrNull { it.orderKey },
        images = content.images,
    )

    /** A stroke that appeared or disappeared, as it is since [version]. */
    private class Change(val version: Int, val stroke: PageStroke)

    /**
     * The place of a new stroke, above all the others. The deleted ones count: once restored, they
     * must not share it.
     */
    fun nextOrderKey(): FractionalIndex = FractionalIndex.between(lastOrderKey, null)

    /** The same for a new image. */
    fun nextImageKey(): FractionalIndex =
        FractionalIndex.between(images.maxOfOrNull { it.orderKey }, null)

    /**
     * The page after [edit]. Applying an edit twice changes nothing: like in the files, the newest
     * version of a stroke wins. The added strokes that are in [wetIds] are wet.
     *
     * @param shapes those already computed for the added strokes, by stroke ID
     */
    fun with(
        edit: StrokeEdit,
        wetIds: Set<UUID> = emptySet(),
        shapes: Map<UUID, StrokeShape> = emptyMap(),
    ): PageInk {
        val images = if (edit.images.isEmpty()) images else images.mergedWith(edit.images)
        if (edit.added.isEmpty() && edit.deletionChanges.isEmpty()) {
            return changed(strokes, toggled = emptyList(), images)
        }
        val changesById = edit.deletionChanges.associateBy { it.strokeId }
        val addedById = edit.added.associateByTo(LinkedHashMap()) { it.id }
        val result = ArrayList<PageStroke>(strokes.size + edit.added.size)
        for (current in strokes) {
            var stroke = current.stroke
            addedById.remove(stroke.id)?.let { if (it.updatedAt > stroke.updatedAt) stroke = it }
            val change = changesById[stroke.id]
            if (change != null && change.updatedAt > stroke.updatedAt) {
                stroke = stroke.copy(deletedAt = change.deletedAt, updatedAt = change.updatedAt)
            }
            result += if (stroke === current.stroke) current else current.with(stroke = stroke)
        }
        val added =
            addedById.values.map {
                PageStroke(it, isWet = it.id in wetIds, shapes[it.id] ?: StrokeShape(it))
            }
        val toggled = result.filterIndexed { i, new -> new.isShown != strokes[i].isShown }
        val single = added.singleOrNull()
        if (single != null) {
            val place = result.binarySearch(single, PageStroke.DRAWING_ORDER)
            result.add(if (place >= 0) place else -place - 1, single)
        } else if (added.isNotEmpty()) {
            // Two sorted lists: the sort only merges them, much quicker than one by one.
            result += added.sortedWith(PageStroke.DRAWING_ORDER)
            result.sortWith(PageStroke.DRAWING_ORDER)
        }
        return changed(result, toggled + added.filter { it.isShown }, images)
    }

    /**
     * The page once merged with the strokes and the images of another copy of it, by the rules of
     * the files. Better off the main thread. Those of this page that the copy does not have stay.
     * Returns this same object if the copy has nothing new.
     */
    fun mergedWith(copy: PageStrokes): PageInk {
        val mergedImages = mergeImages(images, copy.images)
        val images = if (mergedImages == images) images else mergedImages
        val places = HashMap<UUID, PageStroke>(strokes.size * 2)
        for (stroke in strokes) places[stroke.stroke.id] = stroke
        val toggled = ArrayList<PageStroke>()
        var isChanged = false
        var hasOtherInk = false
        val result =
            mergeStrokes(strokes.map { it.stroke }, copy.strokes).map { stroke ->
                val current = places[stroke.id]
                if (current?.stroke === stroke) return@map current
                isChanged = true
                when {
                    current == null -> PageStroke(stroke, isWet = false)
                    stroke.hasSameInkAs(current.stroke) -> current.with(stroke = stroke)
                    else -> {
                        hasOtherInk = true
                        PageStroke(stroke, current.isWet)
                    }
                }.also { if (it.isShown != (current?.isShown == true)) toggled += it }
            }
        return when {
            // Images are not in the pictures of the ink: no other version for them.
            !isChanged ->
                if (images === this.images) this else changed(strokes, emptyList(), images)
            // Never seen: one copy was damaged. The pictures of the page cannot be completed.
            hasOtherInk -> withoutPast(result, images)
            else -> changed(result, toggled, images)
        }
    }

    /** The strokes with these [ids], in the same order, or null if one is not there. */
    fun find(ids: List<UUID>): List<PageStroke>? {
        val places = HashMap<UUID, Int>(ids.size * 2)
        ids.forEachIndexed { place, id -> places[id] = place }
        val found = arrayOfNulls<PageStroke>(ids.size)
        for (stroke in strokes) places[stroke.stroke.id]?.let { found[it] = stroke }
        return found.filterNotNull().takeIf { it.size == ids.size }
    }

    /**
     * Only the strokes that [keep] accepts, as if they were the ink of another page: its pictures
     * have nothing to do with those of this one. It has no image.
     */
    fun filter(keep: (PageStroke) -> Boolean): PageInk =
        withoutPast(strokes.filter(keep), images = emptyList())

    private fun withoutPast(strokes: List<PageStroke>, images: List<PageImage>): PageInk =
        PageInk(
            strokes = strokes,
            readOnly = readOnly,
            origin = Any(),
            version = 0,
            changes = emptyList(),
            changesFrom = 0,
            aloneChanges = emptyList(),
            lastOrderKey = lastOrderKeyWith(strokes),
            images = images,
        )

    /** The page once the wet layer has given back the strokes [ids]. */
    fun dried(ids: Set<UUID>): PageInk {
        val dried = ArrayList<PageStroke>()
        val result = strokes.map { stroke ->
            if (stroke.isWet && stroke.stroke.id in ids) {
                stroke.with(isWet = false).also { dried += it }
            } else {
                stroke
            }
        }
        return if (dried.isEmpty()) this else changed(result, dried.filter { it.isShown })
    }

    private fun changed(
        strokes: List<PageStroke>,
        toggled: List<PageStroke>,
        images: List<PageImage> = this.images,
    ): PageInk {
        val newVersion = if (toggled.isEmpty()) version else version + 1
        val new = toggled.map { Change(newVersion, it) }
        val all = changes + new
        val from = lastForgotten(all) ?: changesFrom
        val isAlone = toggled.all { it.isShown } || toggled.none { it.isShown }
        val allAlone = if (isAlone) aloneChanges + new else aloneChanges
        val aloneFrom = lastForgotten(allAlone)
        return PageInk(
            strokes = strokes,
            readOnly = readOnly,
            origin = origin,
            version = newVersion,
            changes = all.filter { it.version > from },
            changesFrom = from,
            aloneChanges =
                if (aloneFrom == null) allAlone else allAlone.filter { it.version > aloneFrom },
            lastOrderKey = lastOrderKeyWith(strokes),
            images = images,
        )
    }

    private fun lastOrderKeyWith(strokes: List<PageStroke>): FractionalIndex? =
        listOfNotNull(lastOrderKey, strokes.maxOfOrNull { it.stroke.orderKey }).maxOrNull()

    /**
     * The last version to forget when there are too many changes, or null. A version is forgotten
     * entirely, or not at all.
     */
    private fun lastForgotten(changes: List<Change>): Int? =
        changes.getOrNull(changes.size - MAX_CHANGES - 1)?.version

    /**
     * What appeared and disappeared in [area] since [version], or null if that is forgotten. A
     * stroke that came back to what it was is not a change.
     */
    fun changesSince(version: Int, area: MmBox): InkChanges? {
        if (version < changesFrom) return null
        // A stroke that changed twice is as it was: each change is the opposite of the last one.
        val changed = LinkedHashMap<UUID, PageStroke>()
        for (change in changes) {
            if (change.version <= version || !change.stroke.shape.bounds.intersects(area)) continue
            val id = change.stroke.stroke.id
            if (changed.remove(id) == null) changed[id] = change.stroke
        }
        val (added, removed) = changed.values.partition { it.isShown }
        return InkChanges(added.sortedWith(PageStroke.DRAWING_ORDER), removed.isNotEmpty())
    }

    /**
     * Whether a single edit removed strokes and added others since [version], or if that is
     * forgotten: then an old picture cannot be completed, it must be replaced.
     */
    fun hasReplacedSince(version: Int): Boolean =
        version < changesFrom ||
            changes
                .filter { it.version > version }
                .groupBy { it.version }
                .values
                .any { edit -> edit.any { it.stroke.isShown } && !edit.all { it.stroke.isShown } }

    /**
     * The strokes added since [version] by edits that only add, in drawing order. Those deleted
     * since are left out, unless they were replaced by others, and so are those deleted then
     * restored: they were there. An edit that replaces many strokes does not make it forget them.
     */
    fun addedAloneSince(version: Int): List<PageStroke> {
        val changed = LinkedHashMap<UUID, PageStroke>()
        for (change in aloneChanges) {
            if (change.version <= version) continue
            val id = change.stroke.stroke.id
            if (changed.remove(id) == null) changed[id] = change.stroke
        }
        return changed.values.filter { it.isShown }.sortedWith(PageStroke.DRAWING_ORDER)
    }
}

/** Like in the files, the newest state of each image wins. */
private fun List<PageImage>.mergedWith(states: List<PageImage>): List<PageImage> {
    val byId = associateByTo(LinkedHashMap()) { it.id }
    for (state in states) {
        val current = byId[state.id]
        if (current == null || state.isNewerThan(current)) byId[state.id] = state
    }
    return byId.values.sortedWith(PageImage.DRAWING_ORDER)
}

/** What a part of a page shows now and did not show before. */
class InkChanges(
    /** In drawing order. */
    val added: List<PageStroke>,
    val hasRemoved: Boolean,
) {
    val isEmpty: Boolean
        get() = added.isEmpty() && !hasRemoved
}
