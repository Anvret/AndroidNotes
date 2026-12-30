package com.anvret.androidnotes.prototype

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

/** Side of a tile, in screen pixels. */
const val TILE_PX = 512

private const val PREVIEW_PX_PER_MM = 1.5f
private const val MAX_TILES = 64
private const val WORKERS = 2

/** Above this many strokes missing from a tile, the page waits for the tile instead. */
private const val MAX_OVERLAY = 64

/**
 * Dry strokes as bitmaps: tiles of the visible part of each page at the current zoom, and a small
 * preview of each whole page shown until its tiles are ready. Bitmaps are drawn on worker threads
 * with a software canvas, so no stroke mesh outlives the frame that draws it. Strokes not yet in a
 * tile are drawn over it directly, so a stroke handed over by the wet layer shows in the same
 * frame. Main thread only, except the workers.
 */
class DryLayer(private val onTileReady: () -> Unit) {

    private class Tile(val bitmap: Bitmap, val strokeCount: Int)

    private data class TileKey(val page: PrototypePage, val column: Int, val row: Int)

    private class Request(val key: Any, val strokes: List<PageStroke>, val render: () -> Bitmap)

    private val tiles = LinkedHashMap<TileKey, Tile>(MAX_TILES, 0.75f, true)
    private val previews = HashMap<PrototypePage, Tile>()
    private val queued = HashSet<Any>()
    private val requests = ArrayList<Request>()
    private val frameKeys = HashSet<Any>()
    @Volatile private var wanted: Set<Any> = emptySet()
    @Volatile private var generation = 0
    private var scale = 0f

    private val renderer = CanvasStrokeRenderer.create()
    private val workerRenderer = ThreadLocal.withInitial { CanvasStrokeRenderer.create() }
    private val workers = Executors.newFixedThreadPool(WORKERS)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val whitePaint = Paint().apply { color = Color.WHITE }
    private val strokeToScreen = Matrix()
    private val destination = RectF()

    /** Time of the last tile drawn by a worker. */
    var lastTileMillis = 0.0
        private set

    /** Forgets every bitmap, for new pages. */
    fun reset() {
        generation++
        tiles.clear()
        previews.clear()
        queued.clear()
    }

    fun beginFrame(pixelsPerMm: Float) {
        if (pixelsPerMm != scale) {
            scale = pixelsPerMm
            generation++
            tiles.clear()
            queued.clear()
        }
        frameKeys.clear()
        requests.clear()
        strokeToScreen.setScale(scale, scale)
    }

    /**
     * Draws [page] with its top left corner at [left], [top] in view pixels, and asks for the tiles
     * it misses, one tile around the view included.
     */
    fun drawPage(
        canvas: Canvas,
        page: PrototypePage,
        left: Float,
        top: Float,
        viewWidth: Int,
        viewHeight: Int,
    ) {
        val strokes = page.strokes
        val widthPx = ceil(PAGE_WIDTH_MM * scale).toInt()
        val heightPx = ceil(PAGE_HEIGHT_MM * scale).toInt()

        val preview = previews[page]
        frameKeys += page
        if (preview?.strokeCount != strokes.size) request(page, strokes) { renderPreview(strokes) }
        destination.set(left, top, left + widthPx, top + heightPx)
        if (preview != null) {
            canvas.drawBitmap(preview.bitmap, null, destination, bitmapPaint)
        } else {
            canvas.drawRect(destination, whitePaint)
        }

        val lastColumn = (widthPx - 1) / TILE_PX
        val lastRow = (heightPx - 1) / TILE_PX
        val firstVisibleColumn = floor(-left / TILE_PX).toInt()
        val lastVisibleColumn = floor((viewWidth - left) / TILE_PX).toInt()
        val firstVisibleRow = floor(-top / TILE_PX).toInt()
        val lastVisibleRow = floor((viewHeight - top) / TILE_PX).toInt()
        for (row in maxOf(0, firstVisibleRow - 1)..min(lastRow, lastVisibleRow + 1)) {
            for (column in
                maxOf(0, firstVisibleColumn - 1)..min(lastColumn, lastVisibleColumn + 1)) {
                val key = TileKey(page, column, row)
                frameKeys += key
                val tile = upToDate(key, strokes)
                if (tile?.strokeCount != strokes.size) {
                    val tileWidth = min(TILE_PX, widthPx - column * TILE_PX)
                    val tileHeight = min(TILE_PX, heightPx - row * TILE_PX)
                    val pixelsPerMm = scale
                    request(key, strokes) {
                        renderTile(strokes, pixelsPerMm, column, row, tileWidth, tileHeight)
                    }
                }
                val visible =
                    row in firstVisibleRow..lastVisibleRow &&
                        column in firstVisibleColumn..lastVisibleColumn
                if (!visible) continue
                val tileLeft = left + column * TILE_PX
                val tileTop = top + row * TILE_PX
                if (tile != null) {
                    canvas.drawBitmap(tile.bitmap, tileLeft, tileTop, null)
                }
                val drawn = tile?.strokeCount ?: preview?.strokeCount ?: 0
                if (strokes.size - drawn in 1..MAX_OVERLAY) {
                    canvas.save()
                    canvas.clipRect(tileLeft, tileTop, tileLeft + TILE_PX, tileTop + TILE_PX)
                    canvas.translate(left, top)
                    canvas.concat(strokeToScreen)
                    for (index in drawn until strokes.size) {
                        renderer.draw(canvas, strokes[index].stroke, strokeToScreen)
                    }
                    canvas.restore()
                }
            }
        }
    }

    /** Sends the requests of the frame to the workers. */
    fun endFrame() {
        wanted = HashSet(frameKeys)
        val requestGeneration = generation
        for (request in requests) {
            queued += request.key
            workers.execute {
                if (requestGeneration != generation || request.key !in wanted) {
                    mainHandler.post { queued -= request.key }
                    return@execute
                }
                val start = System.nanoTime()
                val bitmap = request.render()
                val millis = (System.nanoTime() - start) / 1e6
                mainHandler.post { deliver(request, requestGeneration, bitmap, millis) }
            }
        }
        requests.clear()
        trim()
    }

    private fun request(key: Any, strokes: List<PageStroke>, render: () -> Bitmap) {
        if (key !in queued) requests += Request(key, strokes, render)
    }

    private fun deliver(request: Request, requestGeneration: Int, bitmap: Bitmap, millis: Double) {
        queued -= request.key
        if (requestGeneration != generation) return
        val tile = Tile(bitmap, request.strokes.size)
        when (val key = request.key) {
            is TileKey -> {
                tiles[key] = tile
                lastTileMillis = millis
            }
            is PrototypePage -> previews[key] = tile
        }
        onTileReady()
    }

    /** A tile none of the new strokes touch is still right: count them in without drawing it. */
    private fun upToDate(key: TileKey, strokes: List<PageStroke>): Tile? {
        val tile = tiles[key] ?: return null
        if (tile.strokeCount == strokes.size) return tile
        val left = key.column * TILE_PX / scale
        val top = key.row * TILE_PX / scale
        val right = left + TILE_PX / scale
        val bottom = top + TILE_PX / scale
        for (index in tile.strokeCount until strokes.size) {
            if (strokes[index].bounds.intersects(left, top, right, bottom)) return tile
        }
        return Tile(tile.bitmap, strokes.size).also { tiles[key] = it }
    }

    /** Drops the least recently drawn tiles the last frame did not need. */
    private fun trim() {
        val iterator = tiles.keys.iterator()
        var excess = tiles.size - MAX_TILES
        while (excess > 0 && iterator.hasNext()) {
            if (iterator.next() !in wanted) {
                iterator.remove()
                excess--
            }
        }
    }

    // Worker threads

    private fun renderTile(
        strokes: List<PageStroke>,
        pixelsPerMm: Float,
        column: Int,
        row: Int,
        widthPx: Int,
        heightPx: Int,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(-column * TILE_PX.toFloat(), -row * TILE_PX.toFloat())
        canvas.scale(pixelsPerMm, pixelsPerMm)
        val clip =
            RectF(
                column * TILE_PX / pixelsPerMm,
                row * TILE_PX / pixelsPerMm,
                (column * TILE_PX + widthPx) / pixelsPerMm,
                (row * TILE_PX + heightPx) / pixelsPerMm,
            )
        drawStrokes(canvas, strokes, clip, pixelsPerMm)
        return bitmap
    }

    private fun renderPreview(strokes: List<PageStroke>): Bitmap {
        val bitmap =
            Bitmap.createBitmap(
                ceil(PAGE_WIDTH_MM * PREVIEW_PX_PER_MM).toInt(),
                ceil(PAGE_HEIGHT_MM * PREVIEW_PX_PER_MM).toInt(),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        canvas.scale(PREVIEW_PX_PER_MM, PREVIEW_PX_PER_MM)
        drawStrokes(
            canvas,
            strokes,
            RectF(0f, 0f, PAGE_WIDTH_MM, PAGE_HEIGHT_MM),
            PREVIEW_PX_PER_MM,
        )
        return bitmap
    }

    /** Background, then highlighter under pen, as the wet layer shows them at pen up. */
    private fun drawStrokes(
        canvas: Canvas,
        strokes: List<PageStroke>,
        clipMm: RectF,
        pixelsPerMm: Float,
    ) {
        drawPageBackground(canvas)
        val renderer = workerRenderer.get()!!
        val transform = Matrix().apply { setScale(pixelsPerMm, pixelsPerMm) }
        for (tool in listOf(PrototypeTool.HIGHLIGHTER, PrototypeTool.PEN)) {
            for (pageStroke in strokes) {
                if (pageStroke.tool != tool || !RectF.intersects(pageStroke.bounds, clipMm))
                    continue
                renderer.draw(canvas, pageStroke.stroke, transform)
            }
        }
    }
}
