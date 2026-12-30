package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.anvret.androidnotes.model.PageSize
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** 64 MB. What the screen shows is always kept, even if it needs more. */
private const val MAX_TILES = 64

/** The previews of the pages seen last, loaded or not. About 0.6 MB each for an A4 page. */
private const val MAX_OLD_PREVIEWS = 24

/** A preview is only drawn again when it misses more strokes than this. */
private const val MAX_MISSING_IN_PREVIEW = 32

/** How many strokes a frame draws itself. An undo can bring back hundreds of them at once. */
private const val MAX_DIRECT_STROKES = 64

/** The selected strokes must keep something of their color. */
private const val MARK_ALPHA = 0x70

/** The ink being written and the frames come first: a late tile is hidden by the preview. */
const val WORKER_PRIORITY =
    Process.THREAD_PRIORITY_DEFAULT + 4 * Process.THREAD_PRIORITY_LESS_FAVORABLE

/**
 * The dry strokes of the loaded pages, as bitmaps (ADR 0003): tiles of what is on screen at the
 * current zoom, and a small preview of each whole page, shown until its tiles are ready. Worker
 * threads draw them. The strokes that are not in a tile yet are drawn over it directly, so a stroke
 * handed over by the wet layer shows in the same frame.
 *
 * For each frame: [beginFrame], [prepare] every loaded page, [drawPage] those on screen, then
 * [endFrame]. Main thread only.
 *
 * @param requestFrame called when there is something new to draw
 */
class DryLayer(private val requestFrame: () -> Unit) {
    /** The ink of a page, or a part of it that can go past its edges. */
    private class DryPage(val area: MmBox, val ink: PageInk, pixelsPerMm: Float) {
        val preview = Picture<Bitmap>(area)
        var latestInk = ink
        var tiles = PageTiles<Bitmap>(area, pixelsPerMm)

        fun changeZoom(pixelsPerMm: Float) {
            tiles.forEach { it.forget() }
            tiles = PageTiles(area, pixelsPerMm)
        }

        fun forget() {
            preview.forget()
            tiles.forEach { it.forget() }
        }
    }

    /** Where the ink of a [DryPage] is in the view, and which of its tiles are on screen. */
    private class Place(
        page: DryPage,
        /** The corner of the page the ink belongs to. */
        val pageLeft: Float,
        val pageTop: Float,
        viewWidth: Int,
        viewHeight: Int,
    ) {
        /** The corner of the first tile. */
        val left = pageLeft + page.area.left * page.tiles.pixelsPerMm
        val top = pageTop + page.area.top * page.tiles.pixelsPerMm
        val columns =
            maxOf(0, firstTile(left))..minOf(page.tiles.columns - 1, lastTile(left, viewWidth))
        val rows = maxOf(0, firstTile(top))..minOf(page.tiles.rows - 1, lastTile(top, viewHeight))
    }

    /** The two parts of a page with a selection. */
    private inner class Lift(val pageId: UUID, page: DryPage, var selected: SelectedStrokes) {
        val ink = selected.lifted
        val base = DryPage(page.area, ink.base, scale)
        val strokes = DryPage(ink.bounds, ink.strokes, scale)
        val switch = LiftSwitch()
        var lastFrame = frame

        fun forget() {
            base.forget()
            strokes.forget()
        }
    }

    private class Job(val request: PictureRequest<Bitmap>, val paint: () -> Bitmap?)

    private val pages = HashMap<UUID, DryPage>()

    /** Only one page has a selection. */
    private var lift: Lift? = null

    /** By page ID, the most recently used last. */
    private val oldPreviews = LinkedHashMap<UUID, Bitmap>(MAX_OLD_PREVIEWS, 0.75f, true)

    private var frame = 0
    private val directStrokes = DirectStrokes(MAX_DIRECT_STROKES)
    private var scale = 0f

    /** The zoom changed since the last frame: tiles for this one would be useless at the next. */
    private var isZooming = false

    /**
     * An eraser gesture changes the ink at nearly every frame. The workers then only draw the tiles
     * on screen: neither those around it, nor the previews that these tiles hide.
     */
    private var isErasing = false

    /** Given to the workers and not delivered yet. */
    private val running = ArrayList<PictureRequest<Bitmap>>()
    private val visibleJobs = ArrayList<Job>()
    private val aheadJobs = ArrayList<Job>()

    private val renderer = CanvasStrokeRenderer.create()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val previewPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Colors the selected strokes, over themselves. */
    private val markPaint =
        Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(SELECTION_COLOR, PorterDuff.Mode.SRC_IN)
            alpha = MARK_ALPHA
        }
    private val strokeToScreen = Matrix()
    private val destination = RectF()

    fun beginFrame(pixelsPerMm: Float, isErasing: Boolean) {
        frame++
        this.isErasing = isErasing
        directStrokes.startFrame()
        isZooming = pixelsPerMm != scale
        if (!isZooming) return
        scale = pixelsPerMm
        strokeToScreen.setScale(scale, scale)
        for (page in pages.values) page.changeZoom(scale)
        lift?.base?.changeZoom(scale)
        lift?.strokes?.changeZoom(scale)
    }

    /** Forgets the pages that are not loaded any more, except their previews. */
    fun keepPages(ids: Set<UUID>) {
        val iterator = pages.entries.iterator()
        while (iterator.hasNext()) {
            val (id, page) = iterator.next()
            if (id in ids) continue
            page.forget()
            iterator.remove()
        }
    }

    /** Follows the [ink] of a loaded page, on screen or not: its preview must be ready before. */
    fun prepare(pageId: UUID, size: PageSize, ink: PageInk) {
        val area = size.toBox()
        val known = pages[pageId]
        val page =
            if (known != null && known.ink.origin === ink.origin && known.area == area) {
                known
            } else {
                // Loaded again: the versions start over.
                known?.forget()
                DryPage(area, ink, scale).also { pages[pageId] = it }
            }
        page.latestInk = ink
        requestPreview(page) { image ->
            if (image == null) oldPreviews.remove(pageId) else keepPreview(pageId, image)
        }
    }

    private fun requestPreview(page: DryPage, onDelivered: (Bitmap?) -> Unit = {}) {
        val preview = page.preview
        preview.lastFrame = frame
        preview.follow(page.latestInk)
        val isTooOld = preview.isWrong || preview.missing.size > MAX_MISSING_IN_PREVIEW
        if ((!preview.isDrawn || (isTooOld && !isErasing)) && !preview.isRequested) {
            val request = preview.request(page.latestInk)
            submit(previewWorkers, Job(request) { painter.paintPreview(request) }, onDelivered)
        }
    }

    /**
     * Draws the ink of a page whose top left corner is at [left], [top] in view pixels, and asks
     * for the tiles it misses, those just around the view included.
     *
     * @param drafts the strokes to show although the page is still being read
     * @param selected the selected strokes, if they are on this page
     */
    fun drawPage(
        canvas: Canvas,
        pageId: UUID,
        size: PageSize,
        left: Float,
        top: Float,
        viewWidth: Int,
        viewHeight: Int,
        drafts: List<PageStroke>,
        selected: SelectedStrokes?,
    ) {
        val page = pages[pageId]
        canvas.save()
        canvas.clipRect(left, top, left + size.widthMm * scale, top + size.heightMm * scale)
        if (page == null) {
            // Being read. It was maybe on screen a moment ago.
            oldPreviews[pageId]?.let {
                drawPreview(canvas, it, size.toBox(), left, top, previewPaint)
            }
        } else {
            val place = Place(page, left, top, viewWidth, viewHeight)
            requestTiles(page, place, around = 1)
            val lift = follow(pageId, page, selected)
            if (lift == null) {
                drawInk(canvas, page, place, oldPreviews[pageId])
            } else {
                val offsetX = lift.selected.liftedXMm * scale
                val offsetY = lift.selected.liftedYMm * scale
                val strokesPlace =
                    Place(lift.strokes, left + offsetX, top + offsetY, viewWidth, viewHeight)
                update(lift, page, place, strokesPlace)
                drawLift(canvas, lift, page, pageId, place, strokesPlace, selected != null)
            }
        }
        if (drafts.isNotEmpty()) {
            canvas.translate(left, top)
            drawStrokes(
                canvas,
                drafts,
                MmBox(0f, 0f, size.widthMm, size.heightMm),
                isLimited = false,
            )
        }
        canvas.restore()
    }

    /** Asks for the tiles on screen, and for those just around them. */
    private fun requestTiles(page: DryPage, place: Place, around: Int) {
        if (place.columns.isEmpty() || place.rows.isEmpty()) return
        val tiles = page.tiles
        val margin = if (isErasing) 0 else around
        for (row in rangeAround(place.rows, margin, tiles.rows)) {
            for (column in rangeAround(place.columns, margin, tiles.columns)) {
                val isVisible = row in place.rows && column in place.columns
                val tile = tiles.tile(column, row)
                tile.lastFrame = frame
                // Until it is drawn, the changes of the preview are used.
                if (tile.isDrawn) tile.follow(page.latestInk)
                tile.updateRequest(page.latestInk)
                if (!tile.isRight && !tile.isRequested && !isZooming) {
                    val jobs = if (isVisible) visibleJobs else aheadJobs
                    jobs += tileJob(page, tile, column, row)
                }
            }
        }
    }

    private fun rangeAround(range: IntRange, margin: Int, count: Int) =
        maxOf(0, range.first - margin)..minOf(count - 1, range.last + margin)

    /** @param withMissing whether to also draw the strokes that its pictures do not have yet */
    private fun drawInk(
        canvas: Canvas,
        page: DryPage,
        place: Place,
        oldPreview: Bitmap? = null,
        withMissing: Boolean = true,
        paint: Paint? = null,
    ) {
        drawUnderTiles(canvas, page, place, oldPreview, withMissing, paint)
        for (row in place.rows) {
            for (column in place.columns) {
                val tile = page.tiles.tile(column, row)
                if (tile.isDrawn) drawTile(canvas, tile, column, row, place, withMissing, paint)
            }
        }
    }

    /**
     * Draws the preview where the tiles are not drawn yet, once for the whole page: during a zoom,
     * that is everywhere.
     */
    private fun drawUnderTiles(
        canvas: Canvas,
        page: DryPage,
        place: Place,
        oldPreview: Bitmap?,
        withMissing: Boolean,
        paint: Paint?,
    ) {
        canvas.save()
        var isNeeded = false
        for (row in place.rows) {
            for (column in place.columns) {
                if (page.tiles.tile(column, row).isDrawn) {
                    val tileLeft = place.left + column * TILE_PX
                    val tileTop = place.top + row * TILE_PX
                    canvas.clipOutRect(tileLeft, tileTop, tileLeft + TILE_PX, tileTop + TILE_PX)
                } else {
                    isNeeded = true
                }
            }
        }
        if (isNeeded) {
            val preview = page.preview
            val image = if (preview.isDrawn) preview.image else oldPreview
            image?.let {
                drawPreview(canvas, it, page.area, place.left, place.top, paint ?: previewPaint)
            }
            if (withMissing) {
                canvas.translate(place.pageLeft, place.pageTop)
                // The preview may miss a few strokes for a long time: they must show.
                val isLimited = preview.missing.size > MAX_MISSING_IN_PREVIEW
                drawStrokes(canvas, preview.missing, preview.area, isLimited)
            }
        }
        canvas.restore()
    }

    private fun drawTile(
        canvas: Canvas,
        tile: Picture<Bitmap>,
        column: Int,
        row: Int,
        place: Place,
        withMissing: Boolean,
        paint: Paint?,
    ) {
        val tileLeft = place.left + column * TILE_PX
        val tileTop = place.top + row * TILE_PX
        tile.image?.let { canvas.drawBitmap(it, tileLeft, tileTop, paint) }
        if (!withMissing || tile.missing.isEmpty()) return
        canvas.save()
        canvas.clipRect(tileLeft, tileTop, tileLeft + TILE_PX, tileTop + TILE_PX)
        canvas.translate(place.pageLeft, place.pageTop)
        drawStrokes(canvas, tile.missing, tile.area, isLimited = true)
        canvas.restore()
    }

    // Selected strokes

    /**
     * The parts of the page to use for [selected], or null if there is none. A selection dropped
     * just after a move keeps them until the page shows that move.
     */
    private fun follow(pageId: UUID, page: DryPage, selected: SelectedStrokes?): Lift? {
        val last = lift?.takeIf { it.pageId == pageId }
        if (selected == null) {
            val isNeeded =
                last != null && last.switch.isActive && last.selected.ink === page.latestInk
            return last.takeIf { isNeeded }?.also { it.lastFrame = frame }
        }
        if (last != null && last.ink === selected.lifted) {
            last.selected = selected
            last.lastFrame = frame
            return last
        }
        val new = Lift(pageId, page, selected)
        if (last != null) new.switch.follow(last.switch)
        lift?.forget()
        lift = new
        return new
    }

    /**
     * Gets the parts drawn ahead, but after the page itself: the selection may never be moved, and
     * most tiles of what stays in place are those of the page.
     */
    private fun update(lift: Lift, page: DryPage, place: Place, strokesPlace: Place) {
        val isMoving = lift.selected.isMoving
        // Not when only its preview is: none of its tiles could be adopted.
        val areTilesReady = page.tiles.isReady(place.columns, place.rows)
        if (isMoving || lift.switch.isActive || areTilesReady) {
            adoptTiles(lift, page, place)
            requestTiles(lift.base, place, around = 0)
            requestTiles(lift.strokes, strokesPlace, around = 1)
            requestPreview(lift.base)
            requestPreview(lift.strokes)
        }
        val areThePartsReady =
            lift.base.tiles.isReady(place.columns, place.rows) &&
                lift.strokes.tiles.isReady(strokesPlace.columns, strokesPlace.rows)
        val isPageReady = page.tiles.isReady(place.columns, place.rows, page.preview)
        lift.switch.update(isMoving, isPageReady, areThePartsReady)
    }

    /** Where no selected stroke is, what stays in place is the whole page. */
    private fun adoptTiles(lift: Lift, page: DryPage, place: Place) {
        val selected = lift.selected
        if (selected.ink !== page.latestInk) return
        for (row in place.rows) {
            for (column in place.columns) {
                val tile = lift.base.tiles.tile(column, row)
                if (tile.isDrawn || tile.isRequested) continue
                val whole = page.tiles.tile(column, row)
                if (!whole.isRight) continue
                if (selected.strokes.any { it.shape.bounds.intersects(tile.area) }) continue
                tile.adopt(whole.image)
            }
        }
    }

    private fun drawLift(
        canvas: Canvas,
        lift: Lift,
        page: DryPage,
        pageId: UUID,
        place: Place,
        strokesPlace: Place,
        isMarked: Boolean,
    ) {
        val switch = lift.switch
        if (switch.isLifted) {
            drawInk(canvas, lift.base, place)
            // Above the others while they move: their place in the stack comes back with the page.
            drawInk(canvas, lift.strokes, strokesPlace)
        } else {
            // Without the strokes it misses: they are still where they were.
            drawInk(canvas, page, place, oldPreviews[pageId], withMissing = !switch.isActive)
        }
        if (isMarked && (switch.isLifted || !switch.isActive)) {
            drawInk(canvas, lift.strokes, strokesPlace, withMissing = false, paint = markPaint)
        }
    }

    /** Draws the [strokes] that touch [area] of a page whose corner is at the origin. */
    private fun drawStrokes(
        canvas: Canvas,
        strokes: List<PageStroke>,
        area: MmBox,
        isLimited: Boolean,
    ) {
        canvas.scale(scale, scale)
        directStrokes.draw(strokes, area, isLimited) {
            renderer.draw(canvas, it.ink, strokeToScreen)
        }
    }

    private fun drawPreview(
        canvas: Canvas,
        preview: Bitmap,
        area: MmBox,
        left: Float,
        top: Float,
        paint: Paint,
    ) {
        val width = (area.right - area.left) * scale
        val height = (area.bottom - area.top) * scale
        destination.set(left, top, left + width, top + height)
        canvas.drawBitmap(preview, null, destination, paint)
    }

    private fun tileJob(page: DryPage, tile: Picture<Bitmap>, column: Int, row: Int): Job {
        val request = tile.request(page.latestInk)
        val width = page.tiles.tileWidth(column)
        val height = page.tiles.tileHeight(row)
        val pixelsPerMm = scale
        return Job(request) {
            painter.paintTile(
                request,
                page.area.left * pixelsPerMm + column * TILE_PX,
                page.area.top * pixelsPerMm + row * TILE_PX,
                width,
                height,
                pixelsPerMm,
            )
        }
    }

    /** Gives the work of the frame to the workers, what is on screen first. */
    fun endFrame() {
        if (lift?.lastFrame != frame) dropLift()
        for (job in visibleJobs) submit(tileWorkers, job)
        for (job in aheadJobs) submit(tileWorkers, job)
        visibleJobs.clear()
        aheadJobs.clear()
        for (index in running.indices.reversed()) {
            val picture = running[index].picture
            if (picture.lastFrame != frame) picture.cancelRequest()
            if (running[index].isCanceled) running.removeAt(index)
        }
        var images = 0
        forEachPage { page -> page.tiles.forEach { if (it.image != null) images++ } }
        if (images > MAX_TILES) trimTiles()
        if (isZooming) requestFrame()
    }

    private fun trimTiles() {
        val tiles = ArrayList<Picture<Bitmap>>()
        forEachPage { page -> page.tiles.forEach { tiles += it } }
        trimPictures(tiles, MAX_TILES, frame)
    }

    /** The parts of the page with a selection included. */
    private inline fun forEachPage(action: (DryPage) -> Unit) {
        for (page in pages.values) action(page)
        val lift = lift ?: return
        action(lift.base)
        action(lift.strokes)
    }

    private fun dropLift() {
        lift?.forget()
        lift = null
    }

    private fun submit(workers: Executor, job: Job, onDelivered: (Bitmap?) -> Unit = {}) {
        val request = job.request
        running += request
        workers.execute {
            if (request.isCanceled) return@execute
            request.begin()
            val image = job.paint()
            mainHandler.post {
                running -= request
                if (request.picture.deliver(request, image)) {
                    onDelivered(image)
                    requestFrame()
                }
            }
        }
    }

    private fun keepPreview(pageId: UUID, image: Bitmap) {
        oldPreviews[pageId] = image
        if (oldPreviews.size <= MAX_OLD_PREVIEWS) return
        val oldest = oldPreviews.entries.iterator()
        oldest.next()
        oldest.remove()
    }

    /** Computes the outline of a new stroke before the frame that needs it. */
    fun warmUp(stroke: PageStroke) = tileWorkers.execute { stroke.shape.ink }

    /** Forgets everything: the view is gone. */
    fun release() {
        for (page in pages.values) page.forget()
        pages.clear()
        dropLift()
        oldPreviews.clear()
        running.clear()
    }

    private companion object {
        // Shared by the views that follow one another, and never stopped.
        val tileWorkers: Executor = newWorkers()

        /** Apart, so that a preview never waits for the tiles: without it a page looks empty. */
        val previewWorkers: Executor = newWorkers()
        val painter = InkPainter()

        fun newWorkers(): Executor =
            Executors.newFixedThreadPool(2) { work ->
                Thread {
                    Process.setThreadPriority(WORKER_PRIORITY)
                    work.run()
                }
            }
    }
}
