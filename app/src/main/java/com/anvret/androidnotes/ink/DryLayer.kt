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
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Similarity
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.ceil

/** 64 MB. What the screen shows is always kept, even if it needs more. */
private const val MAX_TILES = 64

/** The previews of the pages seen last, loaded or not. About 0.6 MB each for an A4 page. */
private const val MAX_OLD_PREVIEWS = 24

/** A preview is only drawn again when it misses more strokes than this. */
private const val MAX_MISSING_IN_PREVIEW = 32

/** How many strokes a frame draws itself. An undo can bring back hundreds of them at once. */
private const val MAX_DIRECT_STROKES = 64

/**
 * A resized selection can bring many more tiles on screen than its strokes will need once saved.
 * Above this, its preview stands in for those not drawn yet.
 */
private const val MAX_LIFTED_TILES = 48

/** The selected strokes must keep something of their color. */
const val MARK_ALPHA = 0x70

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
    /** Where [tiles] are in the view, and which of them are on screen. */
    private class Place(
        val tiles: PageTiles<Bitmap>,
        /** The corner of the page, or where it would be for ink at a distance of its place. */
        val pageLeft: Float,
        val pageTop: Float,
        /** What is on screen, in the pixels of the tiles: not always the view. */
        screen: RectF,
    ) {
        /** The corner of the first tile. */
        val left = pageLeft + tiles.area.left * tiles.pixelsPerMm
        val top = pageTop + tiles.area.top * tiles.pixelsPerMm
        val columns = visible(left - screen.left, screen.width(), tiles.columns)
        val rows = visible(top - screen.top, screen.height(), tiles.rows)

        /** How many tiles are on screen. */
        val count = size(columns) * size(rows)

        private fun size(range: IntRange) = maxOf(0, range.last - range.first + 1)

        private fun visible(start: Float, length: Float, count: Int) =
            maxOf(0, firstTile(start))..minOf(count - 1, lastTile(start, ceil(length).toInt()))

        inline fun all(predicate: (Picture<Bitmap>) -> Boolean) =
            tiles.all(columns, rows, predicate)
    }

    private class Scene(val pictures: PageScene<Bitmap>) {
        /** The last frame that drew it. */
        var lastFrame = 0
    }

    private class Job(val request: PictureRequest<Bitmap>, val paint: () -> Bitmap?)

    /** By page ID. */
    private val scenes = HashMap<UUID, Scene>()

    /** By page ID, the most recently used last. */
    private val oldPreviews = LinkedHashMap<UUID, Bitmap>(MAX_OLD_PREVIEWS, 0.75f, true)

    private var frame = 0
    private val directStrokes = DirectStrokes(MAX_DIRECT_STROKES)
    private var scale = 0f

    /** Each job keeps the one it was made for: a worker must not see it change. */
    private var theme = PageTheme.LIGHT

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
            alpha = MARK_ALPHA
        }
    private val strokeToScreen = Matrix()
    private val destination = RectF()
    private val view = RectF()

    init {
        setMarkColor()
    }

    /**
     * Shows the ink in another theme from the next frame on. Every picture is forgotten, those that
     * stay on screen during or after a move too, and those the workers are still drawing in the old
     * theme will be refused. A selection being moved goes on as soon as its new pictures are drawn.
     */
    fun setTheme(theme: PageTheme) {
        if (theme == this.theme) return
        this.theme = theme
        setMarkColor()
        release()
    }

    private fun setMarkColor() {
        markPaint.colorFilter = PorterDuffColorFilter(selectionColor(theme), PorterDuff.Mode.SRC_IN)
    }

    fun beginFrame(pixelsPerMm: Float, isErasing: Boolean) {
        frame++
        this.isErasing = isErasing
        directStrokes.startFrame()
        isZooming = pixelsPerMm != scale
        if (!isZooming) return
        scale = pixelsPerMm
        strokeToScreen.setScale(scale, scale)
        for (scene in scenes.values) scene.pictures.changeZoom(scale)
    }

    /** Forgets the pages that are not loaded any more, except their previews. */
    fun keepPages(ids: Set<UUID>) {
        scenes.keys.retainAll(ids)
    }

    /** Follows the [ink] of a loaded page, on screen or not: its preview must be ready before. */
    fun prepare(pageId: UUID, size: PageSize, ink: PageInk) {
        val area = size.toBox()
        val known = scenes[pageId]?.pictures
        val scene =
            if (known != null && known.isFor(ink, area)) known
            else {
                // Loaded again: the versions start over.
                PageScene<Bitmap>(area, ink, scale).also { scenes[pageId] = Scene(it) }
            }
        scene.follow(ink)
        val page = scene.page
        requestPreview(page) { image ->
            // Else it is late: the strokes of the page were replaced.
            if (scene.page !== page) return@requestPreview
            if (image == null) oldPreviews.remove(pageId) else keepPreview(pageId, image)
        }
    }

    private fun requestPreview(page: InkPictures<Bitmap>, onDelivered: (Bitmap?) -> Unit = {}) {
        val preview = page.preview
        preview.lastFrame = frame
        preview.follow(page.latestInk)
        val isTooOld = preview.isWrong || preview.missing.size > MAX_MISSING_IN_PREVIEW
        if ((!preview.isDrawn || (isTooOld && !isErasing)) && !preview.isRequested) {
            val request = preview.request(page.latestInk)
            val theme = theme
            val job = Job(request) { painter.paintPreview(request, theme) }
            submit(previewWorkers, job, onDelivered)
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
        val scene = scenes[pageId]
        view.set(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        canvas.save()
        canvas.clipRect(left, top, left + size.widthMm * scale, top + size.heightMm * scale)
        if (scene == null) {
            // Being read. It was maybe on screen a moment ago.
            oldPreviews[pageId]?.let {
                drawPreview(canvas, it, size.toBox(), scale, left, top, previewPaint)
            }
        } else {
            scene.lastFrame = frame
            drawScene(canvas, scene.pictures, pageId, left, top, selected)
        }
        if (drafts.isNotEmpty()) {
            canvas.translate(left, top)
            drawStrokes(canvas, drafts, size.toBox(), scale, isLimited = false)
        }
        canvas.restore()
    }

    private fun drawScene(
        canvas: Canvas,
        scene: PageScene<Bitmap>,
        pageId: UUID,
        left: Float,
        top: Float,
        selected: SelectedStrokes?,
    ) {
        scene.select(selected)
        val page = scene.page
        val place = Place(page.tiles, left, top, view)
        val parts = scene.parts
        val isMoving = selected?.isMoving == true
        var arePartsReady = false
        if (selected != null && parts != null) {
            val strokesPlace = strokesPlace(parts, left, top)
            val hasTooManyTiles = strokesPlace.count > MAX_LIFTED_TILES
            // Ahead of the move, but after the page itself: there may be no move, and most tiles
            // of what stays in place are those of the page. During a move, before anything else.
            if (isMoving || place.all { it.isRight }) {
                borrowTiles(parts, page, place, selected)
                requestTiles(parts.base, place(parts.base, place), 0)
                if (!hasTooManyTiles) {
                    requestTiles(parts.strokes, strokesPlace, around = if (isMoving) 1 else 0)
                }
                requestPreview(parts.base)
                requestPreview(parts.strokes)
            }
            val areStrokesReady =
                if (hasTooManyTiles) parts.strokes.preview.isDrawn
                else strokesPlace.all { it.isDrawn }
            arePartsReady = areStrokesReady && place(parts.base, place).all { it.isDrawn }
        }
        requestTiles(page, place, around = if (isMoving) 0 else 1)

        // No tile is drawn during a zoom: then the preview is all that a page shows.
        val isPageReady = page.preview.isDrawn && (isZooming || place.all { it.isDrawn })
        val shown = scene.update(selected, isPageReady, arePartsReady)
        if (selected != null && isMoving && parts != null && shown.parts === parts) {
            requestLiveStrokes(parts, selected, left, top)
        }
        for (layer in shown.layers) {
            val isPage = layer.ink === page
            // What stays on screen may be scrolled.
            if (!isPage && !layer.ink.preview.isDrawn) requestPreview(layer.ink)
            val oldPreview = if (isPage) oldPreviews[pageId] else null
            drawLayer(canvas, layer, left, top, oldPreview)
        }
        val over = scene.strokesOver(shown)
        if (over.isNotEmpty()) {
            canvas.save()
            canvas.translate(left, top)
            drawStrokes(canvas, over, page.area, scale, isLimited = true)
            canvas.restore()
        }
        scene.marked(shown, selected)?.let {
            drawLayer(canvas, it, left, top, paint = markPaint)
        }
    }

    /** Where the tiles of the selected strokes are, before they are resized or turned. */
    private fun strokesPlace(parts: SelectionParts<Bitmap>, left: Float, top: Float): Place {
        val change = parts.source.change()
        val tiles = parts.strokes.tiles
        if (change.isMove) {
            val x = left + change.x.toFloat() * scale
            val y = top + change.y.toFloat() * scale
            return Place(tiles, x, y, view)
        }
        return Place(tiles, left, top, screenBefore(inView(change, left, top)))
    }

    /** A change of a page whose corner is at [left], [top], for the pixels of the view. */
    private fun inView(change: Similarity, left: Float, top: Float) =
        change.inUnits(scale.toDouble(), left.toDouble(), top.toDouble())

    /** Around what a [change], in the pixels of the view, brings on screen. */
    private fun screenBefore(change: Similarity): RectF {
        val before = MmBox(view.left, view.top, view.right, view.bottom).changedBy(change.inverse())
        return RectF(before.left, before.top, before.right, before.bottom)
    }

    /** Asks for the strokes as the change makes them now, if stretching their tiles is wrong. */
    private fun requestLiveStrokes(
        parts: SelectionParts<Bitmap>,
        selected: SelectedStrokes,
        left: Float,
        top: Float,
    ) {
        if (!selected.looksDifferent) return
        val screen =
            MmBox(
                -left / scale,
                -top / scale,
                (view.right - left) / scale,
                (view.bottom - top) / scale,
            )
        val change = parts.source.change()
        val area =
            parts.source.bounds
                .changedBy(change)
                .grownBy(if (selected.keepsWidths) selected.maxWidthMm else 0f)
                .intersection(selected.pageSize.toBox())
                ?.intersection(screen) ?: return
        val request =
            parts.live.request(parts.source.strokes, change, selected.keepsWidths, area) ?: return
        val pixelsPerMm = scale
        val theme = theme
        tileWorkers.execute {
            if (request.isCanceled) return@execute
            val image = painter.paintLive(request, pixelsPerMm, theme)
            mainHandler.post { if (parts.live.deliver(request, image)) requestFrame() }
        }
    }

    /** The same place for other pictures of the whole page. */
    private fun place(
        pictures: InkPictures<Bitmap>,
        page: Place,
    ) = Place(pictures.tiles, page.pageLeft, page.pageTop, view)

    /** Where no selected stroke is, what stays in place is the whole page. */
    private fun borrowTiles(
        parts: SelectionParts<Bitmap>,
        page: InkPictures<Bitmap>,
        place: Place,
        selected: SelectedStrokes,
    ) {
        if (selected.ink !== page.latestInk) return
        for (row in place.rows) {
            for (column in place.columns) {
                val tile = parts.base.tiles.tile(column, row)
                if (tile.isDrawn || tile.isRequested) continue
                val whole = page.tile(column, row)
                if (!whole.isRight) continue
                if (selected.strokes.any { it.shape.bounds.intersects(tile.area) }) continue
                tile.borrow(whole.image)
            }
        }
    }

    /** Asks for the tiles on screen, and for those just around them. */
    private fun requestTiles(page: InkPictures<Bitmap>, place: Place, around: Int) {
        if (place.columns.isEmpty() || place.rows.isEmpty()) return
        val tiles = page.tiles
        val margin = if (isErasing) 0 else around
        for (row in rangeAround(place.rows, margin, tiles.rows)) {
            for (column in rangeAround(place.columns, margin, tiles.columns)) {
                val isVisible = row in place.rows && column in place.columns
                val tile = page.tile(column, row)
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

    /**
     * Draws pictures of a page whose top left corner is at [left], [top]. They may be of another
     * zoom.
     *
     * @param paint for what only marks the strokes, over themselves
     */
    private fun drawLayer(
        canvas: Canvas,
        layer: SceneLayer<Bitmap>,
        left: Float,
        top: Float,
        oldPreview: Bitmap? = null,
        paint: Paint? = null,
    ) {
        if (layer.change.isMove) {
            val x = left + layer.xMm * scale
            val y = top + layer.yMm * scale
            drawTiles(canvas, layer, x, y, view, oldPreview, paint)
            return
        }
        val live = layer.livePicture
        // A picture drawn during the change only misses the rest of it.
        val change = inView(live?.change?.inverse()?.then(layer.change) ?: layer.change, left, top)
        canvas.save()
        canvas.concat(change.toMatrix())
        if (live == null) {
            val screen = screenBefore(change)
            drawTiles(canvas, layer, left, top, screen, oldPreview, paint ?: previewPaint)
        } else {
            live.image?.let {
                val x = left + live.area.left * scale
                val y = top + live.area.top * scale
                drawPreview(canvas, it, live.area, scale, x, y, paint ?: previewPaint)
            }
        }
        canvas.restore()
    }

    /** Draws the tiles of a [layer] that are on [screen], and its preview under the others. */
    private fun drawTiles(
        canvas: Canvas,
        layer: SceneLayer<Bitmap>,
        left: Float,
        top: Float,
        screen: RectF,
        oldPreview: Bitmap?,
        paint: Paint?,
    ) {
        val ratio = scale / layer.tiles.pixelsPerMm
        val scaledScreen =
            RectF(
                screen.left / ratio,
                screen.top / ratio,
                screen.right / ratio,
                screen.bottom / ratio,
            )
        val place = Place(layer.tiles, left / ratio, top / ratio, scaledScreen)
        val imagePaint = paint ?: if (ratio == 1f) null else previewPaint
        canvas.save()
        canvas.scale(ratio, ratio)
        drawUnderTiles(canvas, layer, place, oldPreview, paint ?: previewPaint)
        for (row in place.rows) {
            for (column in place.columns) {
                val tile = layer.tiles.tile(column, row)
                if (!tile.isDrawn) continue
                // What stays on screen is not asked for again, but its memory must stay.
                tile.lastFrame = frame
                drawTile(canvas, tile, column, row, place, imagePaint)
            }
        }
        canvas.restore()
    }

    /**
     * Draws the preview where the tiles are not drawn yet, once for the whole page: during a zoom,
     * that is everywhere.
     */
    private fun drawUnderTiles(
        canvas: Canvas,
        layer: SceneLayer<Bitmap>,
        place: Place,
        oldPreview: Bitmap?,
        paint: Paint,
    ) {
        canvas.save()
        var isNeeded = false
        for (row in place.rows) {
            for (column in place.columns) {
                if (layer.tiles.tile(column, row).isDrawn) {
                    val tileLeft = place.left + column * TILE_PX
                    val tileTop = place.top + row * TILE_PX
                    canvas.clipOutRect(tileLeft, tileTop, tileLeft + TILE_PX, tileTop + TILE_PX)
                } else {
                    isNeeded = true
                }
            }
        }
        if (isNeeded) {
            val preview = layer.ink.preview
            val ppm = layer.tiles.pixelsPerMm
            val image = if (preview.isDrawn) preview.image else oldPreview
            image?.let { drawPreview(canvas, it, preview.area, ppm, place.left, place.top, paint) }
            if (preview.missing.isNotEmpty()) {
                canvas.translate(place.pageLeft, place.pageTop)
                // The preview may miss a few strokes for a long time: they must show.
                val isLimited = preview.missing.size > MAX_MISSING_IN_PREVIEW
                drawStrokes(canvas, preview.missing, preview.area, ppm, isLimited)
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
        paint: Paint?,
    ) {
        val tileLeft = place.left + column * TILE_PX
        val tileTop = place.top + row * TILE_PX
        tile.image?.let { canvas.drawBitmap(it, tileLeft, tileTop, paint) }
        if (tile.missing.isEmpty()) return
        canvas.save()
        canvas.clipRect(tileLeft, tileTop, tileLeft + TILE_PX, tileTop + TILE_PX)
        canvas.translate(place.pageLeft, place.pageTop)
        drawStrokes(canvas, tile.missing, tile.area, place.tiles.pixelsPerMm, isLimited = true)
        canvas.restore()
    }

    /** Draws the [strokes] that touch [area] of a page whose corner is at the origin. */
    private fun drawStrokes(
        canvas: Canvas,
        strokes: List<PageStroke>,
        area: MmBox,
        pixelsPerMm: Float,
        isLimited: Boolean,
    ) {
        canvas.scale(pixelsPerMm, pixelsPerMm)
        directStrokes.draw(strokes, area, isLimited) {
            renderer.draw(canvas, it.ink(theme), strokeToScreen)
        }
    }

    private fun drawPreview(
        canvas: Canvas,
        preview: Bitmap,
        area: MmBox,
        pixelsPerMm: Float,
        left: Float,
        top: Float,
        paint: Paint,
    ) {
        val width = (area.right - area.left) * pixelsPerMm
        val height = (area.bottom - area.top) * pixelsPerMm
        destination.set(left, top, left + width, top + height)
        canvas.drawBitmap(preview, null, destination, paint)
    }

    private fun tileJob(
        page: InkPictures<Bitmap>,
        tile: Picture<Bitmap>,
        column: Int,
        row: Int,
    ): Job {
        val request = tile.request(page.latestInk)
        val width = page.tiles.tileWidth(column)
        val height = page.tiles.tileHeight(row)
        val pixelsPerMm = scale
        val theme = theme
        return Job(request) {
            painter.paintTile(
                request,
                page.area.left * pixelsPerMm + column * TILE_PX,
                page.area.top * pixelsPerMm + row * TILE_PX,
                width,
                height,
                pixelsPerMm,
                theme,
            )
        }
    }

    /** Gives the work of the frame to the workers, what is on screen first. */
    fun endFrame() {
        for (scene in scenes.values) {
            if (scene.lastFrame == frame) continue
            scene.pictures.leave()
            // Its pictures are of no use before it comes back.
            scene.pictures.select(null)
        }
        for (job in visibleJobs) submit(tileWorkers, job)
        for (job in aheadJobs) submit(tileWorkers, job)
        visibleJobs.clear()
        aheadJobs.clear()
        for (index in running.indices.reversed()) {
            val picture = running[index].picture
            if (picture.lastFrame != frame) picture.cancelRequest()
            if (running[index].isCanceled) running.removeAt(index)
        }
        trimTiles()
        if (isZooming) requestFrame()
    }

    private fun trimTiles() {
        var images = 0
        var hasOld = false
        forEachTile {
            val isOld = it.lastFrame != frame
            if (it.isBorrowed) {
                // It would keep the image after its owner has forgotten it.
                if (isOld) it.forget()
            } else if (it.image != null) {
                images++
                if (isOld) hasOld = true
            }
        }
        // Nothing to do either when all of them are needed now.
        if (images <= MAX_TILES || !hasOld) return
        val tiles = ArrayList<Picture<Bitmap>>()
        forEachTile { tiles += it }
        trimPictures(tiles, MAX_TILES, frame)
    }

    /** Not those of an older ink that stay on screen for a moment, see [PageScene]. */
    private inline fun forEachTile(action: (Picture<Bitmap>) -> Unit) {
        for (scene in scenes.values) {
            val parts = scene.pictures.parts
            scene.pictures.page.tiles.forEach(action)
            parts?.base?.tiles?.forEach(action)
            parts?.strokes?.tiles?.forEach(action)
        }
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
    fun warmUp(stroke: PageStroke) {
        val theme = theme
        tileWorkers.execute { stroke.shape.ink(theme) }
    }

    /** Forgets everything drawn so far. */
    fun release() {
        for (request in running) request.isCanceled = true
        // The pictures of a resize or a rotation are not among those running.
        for (scene in scenes.values) scene.pictures.parts?.live?.cancel()
        scenes.clear()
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
