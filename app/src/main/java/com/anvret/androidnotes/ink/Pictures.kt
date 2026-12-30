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

/** The tiles of a page at one zoom. Those of the last column and row can be smaller. */
class PageTiles<B : Any>(size: PageSize, val pixelsPerMm: Float) {
    val widthPx = ceil(size.widthMm * pixelsPerMm).toInt()
    val heightPx = ceil(size.heightMm * pixelsPerMm).toInt()
    val columns = (widthPx + TILE_PX - 1) / TILE_PX
    val rows = (heightPx + TILE_PX - 1) / TILE_PX

    private val tiles = arrayOfNulls<Picture<B>>(columns * rows)

    fun tile(column: Int, row: Int): Picture<B> {
        val index = row * columns + column
        return tiles[index]
            ?: Picture<B>(
                    MmBox(
                        column * TILE_PX / pixelsPerMm,
                        row * TILE_PX / pixelsPerMm,
                        (column * TILE_PX + tileWidth(column)) / pixelsPerMm,
                        (row * TILE_PX + tileHeight(row)) / pixelsPerMm,
                    ),
                )
                .also { tiles[index] = it }
    }

    fun tileWidth(column: Int) = min(TILE_PX, widthPx - column * TILE_PX)

    fun tileHeight(row: Int) = min(TILE_PX, heightPx - row * TILE_PX)

    /** Runs [action] on the tiles asked for since the zoom changed. */
    inline fun forEach(action: (Picture<B>) -> Unit) {
        for (index in 0 until columns * rows) existing(index)?.let(action)
    }

    @PublishedApi internal fun existing(index: Int): Picture<B>? = tiles[index]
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
