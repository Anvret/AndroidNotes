package com.anvret.androidnotes.prototype

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import com.anvret.androidnotes.ink.PageLayout
import com.anvret.androidnotes.ink.Viewport
import com.anvret.androidnotes.model.PageSize
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.suspendCancellableCoroutine

/** 96 tiles of 1 MB: a screen of 2560 × 1600 needs about 35, or twice that after a zoom. */
private const val MAX_TILES = 96
private const val MAX_PREVIEWS = 24
private const val PREVIEW_WIDTH_PX = 400
private const val PREVIEWS_AHEAD = 3
private const val ZOOM_REST_MS = 120L

/**
 * Scrolls and zooms a long document. Like the dry layer of the app: tiles for what is on screen, a
 * small preview of each page until they are there. Everything is drawn by [TileWorker]; this view
 * only copies bitmaps.
 */
class PdfPagesView(context: Context) : View(context) {
    /** Frames on which a page on screen had neither tile nor preview: it was seen white. */
    var blankFrames = 0
        private set

    var drawnFrames = 0
        private set

    val viewport = Viewport()
    var onMoved: () -> Unit = {}

    private var worker: TileWorker? = null
    private var sizes: List<PageSize> = emptyList()
    private val tiles = LinkedHashMap<TileKey, Bitmap>(64, 0.75f, true)
    private val previews = LinkedHashMap<TileKey, Bitmap>(32, 0.75f, true)

    /** The scale of the tiles asked for: the one of the screen, unless a zoom is going on. */
    private var tileScale = 0f
    private val settleZoom = Runnable { invalidate() }
    private var lastZoomMs = 0L

    private val paper = Paint().apply { color = Color.WHITE }
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private val place = RectF()
    private var sharpWaiter: (() -> Unit)? = null

    private val scroller = OverScroller(context)
    private var lastFlingY = 0

    private val scrolls =
        GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean {
                    scroller.forceFinished(true)
                    return true
                }

                override fun onScroll(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    distanceX: Float,
                    distanceY: Float,
                ): Boolean {
                    viewport.scrollBy(distanceX, distanceY)
                    moved()
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float,
                ): Boolean {
                    fling(-velocityY.toInt())
                    return true
                }
            },
        )

    init {
        // A finger that rests before it scrolls must still scroll.
        scrolls.setIsLongpressEnabled(false)
    }

    private val zooms =
        ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    zoomBy(detector.scaleFactor, detector.focusX, detector.focusY)
                    return true
                }
            },
        )

    /** [worker] is closed with the view, or when the next one comes. */
    fun show(sizes: List<PageSize>, worker: TileWorker) {
        clear()
        this.worker = worker
        this.sizes = sizes
        viewport.layout = PageLayout(sizes)
        moved()
    }

    fun clear() {
        worker?.close()
        worker = null
        sizes = emptyList()
        tiles.clear()
        previews.clear()
        viewport.layout = PageLayout(emptyList())
        invalidate()
    }

    fun add(key: TileKey, bitmap: Bitmap) {
        val (map, limit) = if (key.isPreview) previews to MAX_PREVIEWS else tiles to MAX_TILES
        map[key] = bitmap
        while (map.size > limit) map.remove(map.keys.first())
        invalidate()
    }

    fun fling(pxPerSecond: Int) {
        lastFlingY = 0
        scroller.fling(0, 0, 0, pxPerSecond, 0, 0, Int.MIN_VALUE, Int.MAX_VALUE)
        postInvalidateOnAnimation()
    }

    fun stopFling() = scroller.forceFinished(true)

    val isFlinging: Boolean
        get() = !scroller.isFinished

    /** The same thing as two fingers on the screen. */
    fun zoomBy(factor: Float, x: Float, y: Float) {
        viewport.zoomBy(factor, x, y)
        lastZoomMs = System.currentTimeMillis()
        removeCallbacks(settleZoom)
        postDelayed(settleZoom, ZOOM_REST_MS)
        moved()
    }

    fun moved() {
        onMoved()
        invalidate()
    }

    fun resetFrameCounts() {
        blankFrames = 0
        drawnFrames = 0
    }

    /** Nothing more will be drawn: does not leave [awaitSharp] waiting for ever. */
    fun giveUp() {
        sharpWaiter?.invoke()
        sharpWaiter = null
    }

    /** Returns when all that is on screen is drawn at the scale of the screen. */
    suspend fun awaitSharp() = suspendCancellableCoroutine { continuation ->
        sharpWaiter = { continuation.resume(Unit) }
        continuation.invokeOnCancellation { sharpWaiter = null }
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        zooms.onTouchEvent(event)
        if (!zooms.isInProgress) scrolls.onTouchEvent(event)
        return true
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        viewport.resize(width, height, resources.displayMetrics.xdpi / 25.4)
        moved()
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        viewport.scrollBy(0f, (scroller.currY - lastFlingY).toFloat())
        lastFlingY = scroller.currY
        onMoved()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFFDDDDDD.toInt())
        val worker = worker ?: return
        if (width == 0 || sizes.isEmpty()) return
        val scale = viewport.pixelsPerMm.toFloat()
        val isZooming = System.currentTimeMillis() - lastZoomMs < ZOOM_REST_MS
        if (!isZooming || tileScale == 0f) tileScale = scale

        val missing = ArrayList<TileKey>()
        var hasBlank = false
        for (page in viewport.firstVisiblePage..viewport.lastVisiblePage) {
            val left = viewport.pageLeftPx(page)
            val top = viewport.pageTopPx(page)
            val size = sizes[page]
            place.set(left, top, left + size.widthMm * scale, top + size.heightMm * scale)
            canvas.drawRect(place, paper)
            canvas.save()
            canvas.clipRect(place)
            val preview = previews[previewKey(page)]
            if (preview != null) canvas.drawBitmap(preview, null, place, filter)
            val before = missing.size
            val drawn = drawTiles(canvas, page, left, top, scale, missing)
            if (preview == null && (missing.size > before) && drawn == 0) hasBlank = true
            canvas.restore()
        }
        drawnFrames++
        if (hasBlank) blankFrames++
        if (missing.isEmpty() && tileScale == scale) {
            sharpWaiter?.let { waiter ->
                sharpWaiter = null
                post(waiter)
            }
        }
        // First the previews on screen, then the tiles, then the previews of the pages around.
        val around =
            (viewport.firstVisiblePage - PREVIEWS_AHEAD..viewport.lastVisiblePage + PREVIEWS_AHEAD)
                .filter { it in sizes.indices }
                .map(::previewKey)
                .filterNot(previews::containsKey)
        val (onScreen, ahead) =
            around.partition { it.page in viewport.firstVisiblePage..viewport.lastVisiblePage }
        worker.want(onScreen + (if (isZooming) emptyList() else missing) + ahead)
    }

    private fun previewKey(page: Int) =
        TileKey(page, PREVIEW_WIDTH_PX / sizes[page].widthMm, TileKey.PREVIEW, 0)

    /** Returns how many tiles were drawn, and adds to [missing] those that are not there yet. */
    private fun drawTiles(
        canvas: Canvas,
        page: Int,
        left: Float,
        top: Float,
        scale: Float,
        missing: MutableList<TileKey>,
    ): Int {
        val stretch = scale / tileScale
        val side = TILE_PX * stretch
        val size = sizes[page]
        val columns = ceil(size.widthMm * tileScale / TILE_PX).toInt()
        val rows = ceil(size.heightMm * tileScale / TILE_PX).toInt()
        val firstColumn = floor(-left / side).toInt().coerceAtLeast(0)
        val lastColumn = floor((width - left) / side).toInt().coerceAtMost(columns - 1)
        val firstRow = floor(-top / side).toInt().coerceAtLeast(0)
        val lastRow = floor((height - top) / side).toInt().coerceAtMost(rows - 1)
        var drawn = 0
        for (row in firstRow..lastRow) {
            for (column in firstColumn..lastColumn) {
                val key = TileKey(page, tileScale, column, row)
                val tile = tiles[key]
                if (tile == null) {
                    missing += key
                    continue
                }
                drawn++
                val x = left + column * side
                val y = top + row * side
                place.set(x, y, x + side, y + side)
                if (stretch == 1f) canvas.drawBitmap(tile, x, y, null)
                else canvas.drawBitmap(tile, null, place, filter)
            }
        }
        return drawn
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        clear()
    }
}
