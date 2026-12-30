package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

/** The side of a tile, in screen pixels. */
const val TILE_PX = 512

/**
 * A bitmap [B] of the ink in [area], a part of a page. It is drawn on a worker thread, so it can be
 * late: [follow] tells what to draw over it meanwhile. The type of the bitmap is a parameter to
 * test this without Android. Main thread only.
 */
class Picture<B : Any>(val area: MmBox) {
    /** Null until it is drawn, and when there is no ink in [area]. */
    var image: B? = null
        private set

    var isDrawn = false
        private set

    /** The strokes that appeared since it was drawn, to draw over it. In drawing order. */
    var missing: List<PageStroke> = emptyList()
        private set

    /** It shows a stroke that is gone, or its changes are forgotten. */
    var isWrong = false
        private set

    /** Whether [image] alone is what must be shown. */
    val isRight: Boolean
        get() = isDrawn && !isWrong && missing.isEmpty()

    /** The version of the ink in [image]. */
    private var version = 0

    /** The last version [missing] and [isWrong] were found for. */
    private var followed = 0
    private var request: PictureRequest<B>? = null

    val isRequested: Boolean
        get() = request != null

    /** The last frame that needed it. */
    var lastFrame = 0

    /**
     * Compares it with [ink]. A change elsewhere on the page leaves it as it is. Before it is
     * drawn, it misses the strokes that appeared since the page was loaded.
     */
    fun follow(ink: PageInk) {
        if (ink.version == followed) return
        followed = ink.version
        val changes = ink.changesSince(version, area)
        missing = changes?.added.orEmpty()
        isWrong = changes == null || changes.hasRemoved
        if (changes != null && changes.isEmpty) version = ink.version
    }

    fun request(ink: PageInk): PictureRequest<B> =
        PictureRequest(this, ink).also {
            cancelRequest()
            request = it
        }

    /** Keeps the request, if there is one, but makes it draw [ink] if it is not too late. */
    fun updateRequest(ink: PageInk) {
        request?.update(ink)
    }

    fun cancelRequest() {
        request?.isCanceled = true
        request = null
    }

    /** Takes the result of [request], unless it was canceled. Returns whether it did. */
    fun deliver(request: PictureRequest<B>, image: B?): Boolean {
        if (request !== this.request) return false
        this.request = null
        this.image = image
        isDrawn = true
        version = request.ink.version
        followed = version
        missing = emptyList()
        isWrong = false
        return true
    }

    /** Takes the [image] of another picture instead of being drawn: the ink there is the same. */
    fun adopt(image: B?) {
        forget()
        this.image = image
        isDrawn = true
    }

    /** Gives its memory back. It has to be drawn again. */
    fun forget() {
        cancelRequest()
        image = null
        isDrawn = false
        version = 0
        followed = 0
        missing = emptyList()
        isWrong = false
    }
}

/**
 * What a worker needs to draw a [picture]. While it waits for a worker, the main thread can still
 * [update] it: a picture is not drawn from an ink that is already old.
 */
class PictureRequest<B : Any>(val picture: Picture<B>, ink: PageInk) {
    @Volatile private var latest = ink

    /** Set by the worker. */
    @Volatile private var drawn: PageInk? = null

    /** What the picture shows, or will. It does not change any more once a worker has begun. */
    val ink: PageInk
        get() = drawn ?: latest

    fun update(ink: PageInk) {
        latest = ink
    }

    /** To call on the worker, before it draws. */
    fun begin() {
        drawn = latest
    }

    /** Set by the main thread to spare the worker a useless drawing. */
    @Volatile var isCanceled = false
}

/**
 * The tiles of an [area] at one zoom: a page, or strokes that can go past its edges. Those of the
 * last column and row can be smaller.
 */
class PageTiles<B : Any>(val area: MmBox, val pixelsPerMm: Float) {
    val widthPx = ceil((area.right - area.left) * pixelsPerMm).toInt()
    val heightPx = ceil((area.bottom - area.top) * pixelsPerMm).toInt()
    val columns = (widthPx + TILE_PX - 1) / TILE_PX
    val rows = (heightPx + TILE_PX - 1) / TILE_PX

    private val tiles = arrayOfNulls<Picture<B>>(columns * rows)

    constructor(size: PageSize, pixelsPerMm: Float) : this(size.toBox(), pixelsPerMm)

    fun tile(column: Int, row: Int): Picture<B> {
        val index = row * columns + column
        return tiles[index]
            ?: Picture<B>(
                    MmBox(
                        area.left + column * TILE_PX / pixelsPerMm,
                        area.top + row * TILE_PX / pixelsPerMm,
                        area.left + (column * TILE_PX + tileWidth(column)) / pixelsPerMm,
                        area.top + (row * TILE_PX + tileHeight(row)) / pixelsPerMm,
                    ),
                )
                .also { tiles[index] = it }
    }

    /**
     * Whether what is shown there is exact: every tile is, or for one not drawn yet, the [preview]
     * of the whole area if it is given.
     */
    fun isReady(columns: IntRange, rows: IntRange, preview: Picture<B>? = null): Boolean {
        for (row in rows) {
            for (column in columns) {
                val tile = tile(column, row)
                val isReady = if (tile.isDrawn) tile.isRight else preview?.isRight == true
                if (!isReady) return false
            }
        }
        return true
    }

    fun tileWidth(column: Int) = min(TILE_PX, widthPx - column * TILE_PX)

    fun tileHeight(row: Int) = min(TILE_PX, heightPx - row * TILE_PX)

    /** Runs [action] on the tiles asked for since the zoom changed. */
    inline fun forEach(action: (Picture<B>) -> Unit) {
        for (index in 0 until columns * rows) existing(index)?.let(action)
    }

    @PublishedApi internal fun existing(index: Int): Picture<B>? = tiles[index]
}

/** The whole page. */
fun PageSize.toBox() = MmBox(0f, 0f, widthMm, heightMm)

/**
 * Chooses who draws a page with selected strokes: the page itself, or its two lifted parts
 * ([LiftedInk]). The parts take over during a move, and keep the strokes in their new place until
 * the page is drawn again. The change always happens in one frame, once the other side is ready: no
 * stroke is ever shown twice, nor disappears.
 */
class LiftSwitch {
    /** A move is not shown by the page yet. */
    var isActive = false
        private set

    /** The parts are drawn. If they are not while [isActive], the page stays as it was. */
    var isLifted = false
        private set

    /** To call for each frame. The parts are ready once their tiles on screen are drawn. */
    fun update(isMoving: Boolean, isPageReady: Boolean, areThePartsReady: Boolean) {
        if (isMoving) {
            isActive = true
        } else if (isPageReady) {
            isActive = false
            isLifted = false
        }
        if (isActive && areThePartsReady) isLifted = true
    }

    /** The parts changed: those of [previous] are gone, but not the move it was showing. */
    fun follow(previous: LiftSwitch) {
        isActive = previous.isActive
    }
}

/** The first tile that can be seen when a page starts at [startPx] of the view. */
fun firstTile(startPx: Float): Int = floor(-startPx / TILE_PX).toInt()

/** The last one, in a view of [viewPx]. */
fun lastTile(startPx: Float, viewPx: Int): Int = floor((viewPx - startPx) / TILE_PX).toInt()

/**
 * Chooses the strokes that a frame draws itself, over the pictures: at most [max] in all, the last
 * ones first because they are above the others. The rest waits for the workers. A stroke that
 * covers several tiles counts once, and is drawn in all of them or in none.
 */
class DirectStrokes(private val max: Int) {
    private val chosen = HashSet<StrokeShape>()

    fun startFrame() = chosen.clear()

    /**
     * Runs [draw] on the chosen [strokes] that touch [area], in their order.
     *
     * @param isLimited false for a few strokes that must show whatever the frame already draws
     */
    inline fun draw(
        strokes: List<PageStroke>,
        area: MmBox,
        isLimited: Boolean,
        draw: (StrokeShape) -> Unit,
    ) {
        choose(strokes, area, isLimited)
        for (index in strokes.indices) {
            val shape = strokes[index].shape
            if (shape.bounds.intersects(area) && isChosen(shape)) draw(shape)
        }
    }

    @PublishedApi
    internal fun choose(strokes: List<PageStroke>, area: MmBox, isLimited: Boolean) {
        for (index in strokes.indices.reversed()) {
            if (isLimited && chosen.size >= max) return
            val shape = strokes[index].shape
            if (shape.bounds.intersects(area)) chosen += shape
        }
    }

    @PublishedApi internal fun isChosen(shape: StrokeShape) = shape in chosen
}

/**
 * Forgets the least recently needed of [pictures] until at most [maxImages] have an image. Those of
 * the current [frame] always stay.
 */
fun <B : Any> trimPictures(pictures: List<Picture<B>>, maxImages: Int, frame: Int) {
    val withImage = pictures.filter { it.image != null }
    val excess = withImage.size - maxImages
    if (excess <= 0) return
    withImage
        .filter { it.lastFrame != frame }
        .sortedBy { it.lastFrame }
        .take(excess)
        .forEach { it.forget() }
}
