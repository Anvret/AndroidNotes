package com.anvret.androidnotes.ink

import java.util.UUID

/** The pictures of the ink of a page, or of a part of it that can go past its edges. */
class InkPictures<B : Any>(
    val area: MmBox,
    ink: PageInk,
    pixelsPerMm: Float,
    /** Those of the same page before a change: the tiles it left alone are used again. */
    private var source: InkPictures<B>? = null,
) {
    init {
        // Only one step back: the memory of the others must go.
        source?.forgetSource()
    }

    val preview = Picture<B>(area)
    var latestInk = ink
    var tiles = PageTiles<B>(area, pixelsPerMm)
        private set

    /** The old tiles are left as they are: they may still be on screen. */
    fun changeZoom(pixelsPerMm: Float) {
        tiles = PageTiles(area, pixelsPerMm)
        forgetSource()
    }

    /** Frees the memory of its images. */
    fun forgetSource() {
        source = null
    }

    /** A tile, taken from the [source] if it is not drawn yet and that one is still right. */
    fun tile(column: Int, row: Int): Picture<B> {
        val tile = tiles.tile(column, row)
        val source = source
        if (source != null && !tile.isDrawn && !tile.isRequested) {
            tile.takeFrom(source.tiles.tile(column, row), latestInk)
        }
        return tile
    }
}

/** The page with a selection in two parts, see [LiftedInk]. */
class SelectionParts<B : Any>(area: MmBox, pixelsPerMm: Float, selected: SelectedStrokes) {
    val source: LiftedInk = selected.lifted
    val base = InkPictures<B>(area, source.base, pixelsPerMm)
    val strokes = InkPictures<B>(source.bounds, source.strokes, pixelsPerMm)
    val ids: Set<UUID> = selected.ids

    /** The ink of the page they are equal to. */
    var version = 0
        private set

    // From where the strokes were lifted to where they are, in millimeters.
    private var savedX = 0
    private var savedY = 0
    private var xMm = 0f
    private var yMm = 0f

    /** Other strokes may have changed since, but these are still the selection. */
    fun moveWith(selected: SelectedStrokes) {
        if (selected.lifted === source) {
            version = selected.ink.version
            savedX = selected.savedX
            savedY = selected.savedY
        }
        xMm = (savedX + selected.moveX) / MICROMETERS_PER_MM
        yMm = (savedY + selected.moveY) / MICROMETERS_PER_MM
    }

    fun baseLayer() = SceneLayer(base, 0f, 0f)

    fun strokesLayer() = SceneLayer(strokes, xMm, yMm)
}

/** Pictures as they are now, at a distance of their place on the page. A zoom keeps them. */
class SceneLayer<B : Any>(val ink: InkPictures<B>, val xMm: Float, val yMm: Float) {
    val tiles: PageTiles<B> = ink.tiles
}

/** What to draw for a page, from the bottom to the top. */
class SceneView<B : Any>(
    val layers: List<SceneLayer<B>>,
    /** The ink of the page it shows. */
    val version: Int,
    /** If it shows the page in two parts. */
    val parts: SelectionParts<B>?,
)

/**
 * Chooses the pictures to draw for a page. A change that replaces strokes (a move, any action on a
 * selection, its undo) is shown in one frame, once all its tiles on screen are drawn. Until then,
 * what was on screen stays there, whatever else happens: no stroke is shown twice, nor disappears.
 * What only adds or only deletes strokes does not wait.
 *
 * The type of the bitmaps is a parameter to test this without Android. For each frame: [follow],
 * then [select], then [update] if the page is on screen, or [leave]. Main thread only.
 */
class PageScene<B : Any>(private val area: MmBox, ink: PageInk, private var pixelsPerMm: Float) {
    /** The page as it is now. */
    var page = InkPictures<B>(area, ink, pixelsPerMm)
        private set

    /** Those of the selection, to draw ahead, or null if there is none. */
    var parts: SelectionParts<B>? = null
        private set

    /** The parts on screen, during a move. Older than [parts] if other strokes changed since. */
    private var shown: SelectionParts<B>? = null

    /** What stays on screen until the page is ready. */
    private var held: SceneView<B>? = null
    private var isOnScreen = false

    // The last result of [strokesOver], with what it was made from.
    private var over: List<PageStroke> = emptyList()
    private var overInk: PageInk? = null
    private var overVersion = 0

    fun isFor(ink: PageInk, area: MmBox): Boolean =
        page.latestInk.origin === ink.origin && this.area == area

    fun changeZoom(pixelsPerMm: Float) {
        this.pixelsPerMm = pixelsPerMm
        page.changeZoom(pixelsPerMm)
        parts?.base?.changeZoom(pixelsPerMm)
        parts?.strokes?.changeZoom(pixelsPerMm)
    }

    fun follow(ink: PageInk) {
        if (ink === page.latestInk) return
        if (ink.hasReplacedSince(page.latestInk.version)) {
            if (isOnScreen && held == null) held = shown?.view() ?: page.view()
            // The tiles on screen must not change one by one.
            page = InkPictures(area, ink, pixelsPerMm, source = page)
        }
        page.latestInk = ink
    }

    fun select(selected: SelectedStrokes?) {
        val current = parts
        parts =
            when {
                selected == null -> null
                current != null && current.source === selected.lifted -> current
                else -> SelectionParts(area, pixelsPerMm, selected)
            }
    }

    /**
     * Returns what to draw in this frame.
     *
     * @param isPageReady all the tiles of [page] on screen are drawn, and its preview
     * @param arePartsReady all the tiles of [parts] on screen are drawn
     */
    fun update(
        selected: SelectedStrokes?,
        isPageReady: Boolean,
        arePartsReady: Boolean,
    ): SceneView<B> {
        isOnScreen = true
        if (isPageReady) page.forgetSource()
        val parts = parts
        if (selected != null) parts?.moveWith(selected)
        if (selected?.isMoving == true) {
            if (arePartsReady) shown = parts
            val moving = shown?.takeIf { it.ids == selected.ids }
            if (moving != null) {
                moving.moveWith(selected)
                held = null
                return moving.view()
            }
        }
        // The end of a move, or another selection.
        shown?.let { if (held == null) held = it.view() }
        shown = null
        if (isPageReady) held = null
        return held ?: page.view()
    }

    /** The page is not on screen any more: nothing has to stay there. */
    fun leave() {
        isOnScreen = false
        page.forgetSource()
        shown = null
        held = null
    }

    /** The selected strokes to mark over [view], or null if they are not where it shows them. */
    fun marked(view: SceneView<B>, selected: SelectedStrokes?): SceneLayer<B>? {
        val parts = parts
        if (selected == null || parts == null) return null
        val isPage = view.layers[0].ink === page && !selected.isMoving
        if (isPage) return parts.strokesLayer()
        return if (view.parts === parts) view.layers.last() else null
    }

    /** The strokes added since [view], to draw over it at once. Not those that replace others. */
    fun strokesOver(view: SceneView<B>): List<PageStroke> {
        val ink = page.latestInk
        if (ink !== overInk || view.version != overVersion) {
            over = ink.addedAloneSince(view.version)
            overInk = ink
            overVersion = view.version
        }
        return over
    }

    private fun InkPictures<B>.view() =
        SceneView(listOf(SceneLayer(this, 0f, 0f)), latestInk.version, parts = null)

    private fun SelectionParts<B>.view() =
        SceneView(listOf(baseLayer(), strokesLayer()), version, parts = this)
}
