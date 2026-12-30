package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageTheme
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

/** The ink being written and the frames come first: a late tile is hidden by the preview. */
private const val WORKER_PRIORITY =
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
    private class DryPage(val size: PageSize, val ink: PageInk, pixelsPerMm: Float) {
        val preview = Picture<Bitmap>(MmBox(0f, 0f, size.widthMm, size.heightMm))
        var latestInk = ink
        var tiles = PageTiles<Bitmap>(size, pixelsPerMm)

        fun forget() {
            preview.forget()
            tiles.forEach { it.forget() }
        }
    }

    private class Job(val request: PictureRequest<Bitmap>, val paint: () -> Bitmap?)

    private val pages = HashMap<UUID, DryPage>()

    /** By page ID, the most recently used last. */
    private val oldPreviews = LinkedHashMap<UUID, Bitmap>(MAX_OLD_PREVIEWS, 0.75f, true)

    private var frame = 0
    private val directStrokes = DirectStrokes(MAX_DIRECT_STROKES)
    private var scale = 0f

    /** Each job keeps the one it was made for: a worker must not see it change. */
    private var theme = PageTheme.LIGHT

    /** The zoom changed since the last frame: tiles for this one would be useless at the next. */
    private var isZooming = false

    /** Given to the workers and not delivered yet. */
    private val running = ArrayList<PictureRequest<Bitmap>>()
    private val visibleJobs = ArrayList<Job>()
    private val aheadJobs = ArrayList<Job>()

    private val renderer = CanvasStrokeRenderer.create()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val previewPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val strokeToScreen = Matrix()
    private val destination = RectF()

    /**
     * Shows the ink in another theme from the next frame on. Every picture is forgotten, and those
     * the workers are still drawing in the old one will be refused.
     */
    fun setTheme(theme: PageTheme) {
        if (theme == this.theme) return
        this.theme = theme
        release()
    }

    fun beginFrame(pixelsPerMm: Float) {
        frame++
        directStrokes.startFrame()
        isZooming = pixelsPerMm != scale
        if (!isZooming) return
        scale = pixelsPerMm
        strokeToScreen.setScale(scale, scale)
        for (page in pages.values) {
            page.tiles.forEach { it.forget() }
            page.tiles = PageTiles(page.size, scale)
        }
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
        val known = pages[pageId]
        val page =
            if (known != null && known.ink.origin === ink.origin && known.size == size) {
                known
            } else {
                // Loaded again: the versions start over.
                known?.forget()
                DryPage(size, ink, scale).also { pages[pageId] = it }
            }
        page.latestInk = ink
        val preview = page.preview
        preview.lastFrame = frame
        preview.follow(ink)
        val isTooOld = preview.isWrong || preview.missing.size > MAX_MISSING_IN_PREVIEW
        if ((!preview.isDrawn || isTooOld) && !preview.isRequested) {
            val request = preview.request(ink)
            val theme = theme
            val job = Job(request) { painter.paintPreview(request, size, theme) }
            submit(previewWorkers, job) { image ->
                if (image == null) oldPreviews.remove(pageId) else keepPreview(pageId, image)
            }
        }
    }

    /**
     * Draws the ink of a page whose top left corner is at [left], [top] in view pixels, and asks
     * for the tiles it misses, those just around the view included.
     *
     * @param drafts the strokes to show although the page is still being read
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
    ) {
        val page = pages[pageId]
        canvas.save()
        canvas.clipRect(left, top, left + size.widthMm * scale, top + size.heightMm * scale)
        if (page == null) {
            // Being read. It was maybe on screen a moment ago.
            oldPreviews[pageId]?.let { drawPreview(canvas, it, size, left, top) }
        } else {
            drawTiles(canvas, page, pageId, left, top, viewWidth, viewHeight)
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

    private fun drawTiles(
        canvas: Canvas,
        page: DryPage,
        pageId: UUID,
        left: Float,
        top: Float,
        viewWidth: Int,
        viewHeight: Int,
    ) {
        val tiles = page.tiles
        val columns = firstTile(left)..lastTile(left, viewWidth)
        val rows = firstTile(top)..lastTile(top, viewHeight)
        for (row in maxOf(0, rows.first - 1)..minOf(tiles.rows - 1, rows.last + 1)) {
            for (column in
                maxOf(0, columns.first - 1)..minOf(tiles.columns - 1, columns.last + 1)) {
                val isVisible = row in rows && column in columns
                val tile = tiles.tile(column, row)
                tile.lastFrame = frame
                // Until it is drawn, the changes of the preview are used.
                if (tile.isDrawn) tile.follow(page.latestInk)
                val isLate = !tile.isDrawn || tile.isWrong || tile.missing.isNotEmpty()
                if (isLate && !tile.isRequested && !isZooming) {
                    val jobs = if (isVisible) visibleJobs else aheadJobs
                    jobs += tileJob(page, tile, column, row)
                }
            }
        }
        val visibleRows = maxOf(0, rows.first)..minOf(tiles.rows - 1, rows.last)
        val visibleColumns = maxOf(0, columns.first)..minOf(tiles.columns - 1, columns.last)
        drawUnderTiles(canvas, page, pageId, visibleRows, visibleColumns, left, top)
        for (row in visibleRows) {
            for (column in visibleColumns) {
                val tile = tiles.tile(column, row)
                if (tile.isDrawn) drawTile(canvas, tile, column, row, left, top)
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
        pageId: UUID,
        rows: IntRange,
        columns: IntRange,
        left: Float,
        top: Float,
    ) {
        canvas.save()
        var isNeeded = false
        for (row in rows) {
            for (column in columns) {
                if (page.tiles.tile(column, row).isDrawn) {
                    val tileLeft = left + column * TILE_PX
                    val tileTop = top + row * TILE_PX
                    canvas.clipOutRect(tileLeft, tileTop, tileLeft + TILE_PX, tileTop + TILE_PX)
                } else {
                    isNeeded = true
                }
            }
        }
        if (isNeeded) {
            val preview = page.preview
            val image = if (preview.isDrawn) preview.image else oldPreviews[pageId]
            image?.let { drawPreview(canvas, it, page.size, left, top) }
            canvas.translate(left, top)
            // The preview may miss a few strokes for a long time: they must show.
            val isLimited = preview.missing.size > MAX_MISSING_IN_PREVIEW
            drawStrokes(canvas, preview.missing, preview.area, isLimited)
        }
        canvas.restore()
    }

    private fun drawTile(
        canvas: Canvas,
        tile: Picture<Bitmap>,
        column: Int,
        row: Int,
        left: Float,
        top: Float,
    ) {
        val tileLeft = left + column * TILE_PX
        val tileTop = top + row * TILE_PX
        tile.image?.let { canvas.drawBitmap(it, tileLeft, tileTop, null) }
        if (tile.missing.isEmpty()) return
        canvas.save()
        canvas.clipRect(tileLeft, tileTop, tileLeft + TILE_PX, tileTop + TILE_PX)
        canvas.translate(left, top)
        drawStrokes(canvas, tile.missing, tile.area, isLimited = true)
        canvas.restore()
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
            renderer.draw(canvas, it.ink(theme), strokeToScreen)
        }
    }

    private fun drawPreview(
        canvas: Canvas,
        preview: Bitmap,
        size: PageSize,
        left: Float,
        top: Float,
    ) {
        destination.set(left, top, left + size.widthMm * scale, top + size.heightMm * scale)
        canvas.drawBitmap(preview, null, destination, previewPaint)
    }

    private fun tileJob(page: DryPage, tile: Picture<Bitmap>, column: Int, row: Int): Job {
        val request = tile.request(page.latestInk)
        val width = page.tiles.tileWidth(column)
        val height = page.tiles.tileHeight(row)
        val pixelsPerMm = scale
        val theme = theme
        return Job(request) {
            painter.paintTile(
                request,
                column * TILE_PX,
                row * TILE_PX,
                width,
                height,
                pixelsPerMm,
                theme,
            )
        }
    }

    /** Gives the work of the frame to the workers, what is on screen first. */
    fun endFrame() {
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
        for (page in pages.values) page.tiles.forEach { if (it.image != null) images++ }
        if (images > MAX_TILES) trimTiles()
        if (isZooming) requestFrame()
    }

    private fun trimTiles() {
        val tiles = ArrayList<Picture<Bitmap>>()
        for (page in pages.values) page.tiles.forEach { tiles += it }
        trimPictures(tiles, MAX_TILES, frame)
    }

    private fun submit(workers: Executor, job: Job, onDelivered: (Bitmap?) -> Unit = {}) {
        val request = job.request
        running += request
        workers.execute {
            if (request.isCanceled) return@execute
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
    fun warmUp(stroke: PageStroke) {
        val theme = theme
        tileWorkers.execute { stroke.shape.ink(theme) }
    }

    /** Forgets everything drawn so far. */
    fun release() {
        for (page in pages.values) page.forget()
        pages.clear()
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
