package com.anvret.androidnotes.prototype

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.anvret.androidnotes.ink.WORKER_PRIORITY
import java.io.Closeable
import kotlin.math.ceil

const val LOG_TAG = "PdfProto"
const val TILE_PX = 512

/** [column] is [PREVIEW] for the whole page in one small bitmap. */
data class TileKey(val page: Int, val pxPerMm: Float, val column: Int, val row: Int) {
    val isPreview: Boolean
        get() = column == PREVIEW

    companion object {
        const val PREVIEW = -1
    }
}

/** How long one bitmap took to draw. */
class TileTime(val key: TileKey, val nanos: Long)

/**
 * The only thread that touches the document (ADR 0004, point 5). It draws what is [want]ed most,
 * one bitmap at a time, so that a scroll drops at once what it has left behind.
 *
 * @param onTile on the main thread
 * @param onError on the main thread, when a page cannot be drawn
 */
class TileWorker(
    private val open: () -> PageSource,
    private val onOpened: (PageSource) -> Unit,
    private val onTile: (TileKey, Bitmap) -> Unit,
    private val onError: (Throwable) -> Unit,
) : Closeable {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Object()
    private var wanted: List<TileKey> = emptyList()

    /** Taken, and not given to the view yet: the view still asks for them, for nothing. */
    private val inFlight = HashSet<TileKey>()
    private var isClosed = false

    /** Every bitmap drawn since the last [takeTimes]. */
    private val times = ArrayList<TileTime>()

    private val thread = Thread(::run, "PdfTiles").apply { start() }

    /** Replaces what is still to do. The most urgent first. */
    fun want(keys: List<TileKey>) {
        synchronized(lock) {
            wanted = keys.filterNot(inFlight::contains)
            lock.notifyAll()
        }
    }

    fun takeTimes(): List<TileTime> = synchronized(lock) { times.toList().also { times.clear() } }

    private fun next(): TileKey? {
        synchronized(lock) {
            while (!isClosed && wanted.isEmpty()) lock.wait()
            if (isClosed) return null
            return wanted.first().also {
                wanted = wanted.drop(1)
                inFlight += it
            }
        }
    }

    private fun run() {
        Process.setThreadPriority(WORKER_PRIORITY)
        try {
            open().use { source ->
                post { onOpened(source) }
                while (true) {
                    val key = next() ?: break
                    val start = System.nanoTime()
                    val bitmap = draw(source, key)
                    val nanos = System.nanoTime() - start
                    synchronized(lock) { times += TileTime(key, nanos) }
                    post {
                        synchronized(lock) { inFlight -= key }
                        onTile(key, bitmap)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Tiles stopped", e)
            post { onError(e) }
        } catch (e: OutOfMemoryError) {
            Log.e(LOG_TAG, "Tiles stopped", e)
            post { onError(e) }
        }
    }

    private fun post(action: () -> Unit) {
        main.post { if (!synchronized(lock) { isClosed }) action() }
    }

    private fun draw(source: PageSource, key: TileKey): Bitmap {
        val size = source.sizes[key.page]
        val width = if (key.isPreview) ceil(size.widthMm * key.pxPerMm).toInt() else TILE_PX
        val height = if (key.isPreview) ceil(size.heightMm * key.pxPerMm).toInt() else TILE_PX
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val left = if (key.isPreview) 0f else key.column * TILE_PX.toFloat()
        val top = if (key.isPreview) 0f else key.row * TILE_PX.toFloat()
        source.draw(bitmap, key.page, key.pxPerMm, left, top)
        return bitmap
    }

    /** The document is closed by the thread, once the bitmap being drawn is done. */
    override fun close() {
        synchronized(lock) {
            isClosed = true
            lock.notifyAll()
        }
    }
}
