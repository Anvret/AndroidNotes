package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Similarity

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

    /**
     * From now on they stay as they are, on screen, and nothing [follow][Picture.follow]s the ink
     * for them any more. A late drawing would erase the strokes that they miss.
     */
    fun freeze() {
        freeze(preview)
        tiles.forEach { freeze(it) }
    }

    private fun freeze(picture: Picture<B>) {
        picture.cancelRequest()
        if (picture.isDrawn) picture.follow(latestInk)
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

    /** The ink of the page they were lifted from. A move does not count: they show it too. */
    val version: Int = selected.ink.version

    /** The [strokes] as a resize or a rotation makes them, if their tiles do not show it. */
    val live = LiveStrokes<B>()

    fun baseLayer() = SceneLayer(base)

    /** The strokes as they are now, even if no frame showed them so yet. */
    fun strokesLayer() = SceneLayer(strokes, source.change(), live)
}

/**
 * Pictures as they are now, with the [change] to draw them with, in millimeters. A zoom keeps them.
 */
class SceneLayer<B : Any>(
    val ink: InkPictures<B>,
    val change: Similarity = Similarity(),
    private val live: LiveStrokes<B>? = null,
) {
    val tiles: PageTiles<B> = ink.tiles

    val xMm: Float
        get() = change.x.toFloat()

    val yMm: Float
        get() = change.y.toFloat()

    /** What to draw instead of the tiles, with what is left of the change since. */
    val livePicture: LiveStrokes.Picture<B>?
        get() = if (change.isMove) null else live?.picture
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
 * Chooses the pictures to draw for a page. A change that replaces strokes (any action on a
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

    /** Those just before [parts], to mark the same strokes until the new ones are drawn. */
    private var previous: SelectionParts<B>? = null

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
            if (isOnScreen && held == null) {
                page.freeze()
                held = shown?.view() ?: page.view()
            }
            // The tiles on screen must not change one by one.
            page = InkPictures(area, ink, pixelsPerMm, source = page)
        }
        page.latestInk = ink
    }

    fun select(selected: SelectedStrokes?) {
        val current = parts
        if (selected != null && current?.source === selected.lifted) {
            // The strokes are back to what their tiles show.
            if (!selected.isMoving) current.live.forget()
            // They do not follow the next change.
            if (selected.isMoving || current.strokes.preview.isDrawn) previous = null
            return
        }
        current?.live?.cancel()
        val position = current?.source?.position
        val isSame =
            selected != null &&
                !selected.isMoving &&
                position != null &&
                (position === selected.madeFrom || position === selected.lifted.position)
        if (!isSame) previous = null else if (current.strokes.preview.isDrawn) previous = current
        parts = selected?.let { SelectionParts(area, pixelsPerMm, it) }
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
        if (selected?.isMoving == true) {
            if (arePartsReady) shown = parts
            val moving = shown?.takeIf { it.source.position === selected.lifted.position }
            if (moving != null) {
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
        if (isPage) return (previous ?: parts).strokesLayer()
        val isMarked =
            view.parts === parts ||
                (view.parts != null && view.parts.source.position === previous?.source?.position)
        return if (isMarked) view.layers.last() else null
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
        SceneView(listOf(SceneLayer(this)), latestInk.version, parts = null)

    private fun SelectionParts<B>.view() =
        SceneView(listOf(baseLayer(), strokesLayer()), version, parts = this)
}
