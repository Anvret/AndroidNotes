package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val NO_POINTER = -1

/** Between two points of the loop. */
private const val LOOP_STEP_PX = 2f
private const val DEGREES_PER_RADIAN = 180 / PI

/** The distances of the gestures of the lasso, in pixels. */
class LassoSizes(
    val frame: SelectionFrameSizes,
    /** Before the selection follows the stylus. */
    val moveSlop: Float,
    /** A smaller loop is a tap. */
    val tapSlop: Float,
)

/**
 * The gestures of the lasso. The stylus that lands on a handle of the selection resizes it or turns
 * it; in its [frame], it moves it; anywhere else, it drops the selection and draws a [loop], which
 * selects strokes and images once the stylus is up. A tap selects nothing. Without Android, to test
 * it. Main thread only.
 *
 * A move of the stylus allocates nothing, and is only saved at the end.
 *
 * @param isCovered see [SelectionFrame]
 */
class StrokeLasso(
    private val session: EditorSession,
    private val hitTest: StrokeHitTest,
    private val sizes: LassoSizes,
    isCovered: CoveredArea = CoveredArea { _, _ -> false },
) {
    private val selection = session.selection
    private val preparations = HitPreparations(session, hitTest)

    /** Of the gesture in progress. Without a gesture, no pointer has this ID. */
    var pointerId = NO_POINTER
        private set

    /** The page where the loop is drawn, or null. */
    var loopPage: Page? = null
        private set

    /** What the stylus had when the gesture started: with another one, it is given up. */
    private var tool = Tool.LASSO

    val loop = LassoLoop()
    val frame = SelectionFrame(session, sizes.frame, isCovered)

    // Where the stylus grabbed the selection: on its page, in micrometers, and on screen.
    private var grabX = 0
    private var grabY = 0
    private var grabXPx = 0f
    private var grabYPx = 0f

    /** What it grabbed, or null for the selection itself. */
    private var handle: SelectionHandle? = null
    private var keepsWidths = false

    val isActive: Boolean
        get() = pointerId != NO_POINTER

    /**
     * Gets the pages on screen ready, see [HitPreparations.prepare]. To call while it is chosen.
     */
    fun prepare() {
        if (!isActive) preparations.prepare()
    }

    /** The lasso is not chosen any more, or the view goes away. */
    fun cancelPreparation() = preparations.cancel()

    /** Whether the selection can be grabbed there: in its frame, or by a handle. */
    fun isOnSelection(xPx: Float, yPx: Float): Boolean =
        frame.update() && (frame.handleAt(xPx, yPx) != null || frame.contains(xPx, yPx))

    /** Whether a part of the selection is on screen. */
    val isSelectionVisible: Boolean
        get() = frame.update() && frame.hasHandles

    /**
     * The stylus lands. Returns false if it is on a page that cannot be written on: nothing starts.
     */
    fun start(pointerId: Int, xPx: Float, yPx: Float): Boolean {
        cancel()
        if (!xPx.isFinite() || !yPx.isFinite()) return true
        if (isOnSelection(xPx, yPx)) {
            handle = frame.handleAt(xPx, yPx)
            val index = session.visiblePageIndex(checkNotNull(selection.selected).pageId)
            grabX = pageX(index, xPx)
            grabY = pageY(index, yPx)
            grabXPx = xPx
            grabYPx = yPx
            keepsWidths = !session.toolSettings.lassoScalesWidths
            tool = session.tools.tool.value
            this.pointerId = pointerId
            return true
        }
        selection.clear()
        val index = session.viewport.pageAt(xPx, yPx)
        if (index == PageLayout.NO_PAGE) return true
        val page = session.pages[index]
        if (session.ink.target(page) == null) return false
        // No frame may have been drawn since a button gave the lasso.
        prepare()
        loopPage = page
        loop.start(LOOP_STEP_PX / session.viewport.pixelsPerMm.toFloat())
        // Now that the selection is gone, which can change it.
        tool = session.tools.tool.value
        this.pointerId = pointerId
        addPoint(xPx, yPx)
        return true
    }

    /** Every point the screen measured, for the loop. */
    fun addPoint(xPx: Float, yPx: Float) {
        val index = session.visiblePageIndex((loopPage ?: return).id)
        if (index == PageLayout.NO_PAGE || !xPx.isFinite() || !yPx.isFinite()) return
        loop.add(pageX(index, xPx) / MICROMETERS_PER_MM, pageY(index, yPx) / MICROMETERS_PER_MM)
    }

    /** Where the stylus is now: the end of each event. */
    fun moveTo(xPx: Float, yPx: Float) {
        if (!isActive) return
        if (session.tools.tool.value != tool) {
            cancel()
            return
        }
        if (!xPx.isFinite() || !yPx.isFinite()) return
        if (loopPage != null) {
            addPoint(xPx, yPx)
            return
        }
        val selected = selection.selected
        val index =
            if (selected == null) PageLayout.NO_PAGE else session.visiblePageIndex(selected.pageId)
        if (selected == null || index == PageLayout.NO_PAGE) {
            // Undone, or its page is gone.
            cancel()
            return
        }
        val isFar = hypot(xPx - grabXPx, yPx - grabYPx) >= sizes.moveSlop
        if (selected.isMoving || isFar) change(selected, pageX(index, xPx), pageY(index, yPx))
    }

    /** The stylus is now at ([x], [y]) on the page, in micrometers. */
    private fun change(selected: SelectedStrokes, x: Int, y: Int) {
        when (val handle = handle) {
            null -> selection.moveTo(x - grabX, y - grabY)
            SelectionHandle.TURN -> {
                val center = selected.turn
                val from = atan2(grabY - center.centerY, grabX - center.centerX)
                val to = atan2(y - center.centerY, x - center.centerX)
                selection.turnBy((to - from) * DEGREES_PER_RADIAN)
            }
            else -> selection.resizeBy(handle, x - grabX, y - grabY, keepsWidths)
        }
    }

    /**
     * A pointer is lifted: the end of the gesture if it is the one of the lasso.
     *
     * @param isCanceled the system took the pointer for something else: nothing is done
     */
    fun lift(pointerId: Int, xPx: Float, yPx: Float, isCanceled: Boolean) {
        if (!isActive || pointerId != this.pointerId) return
        if (isCanceled) {
            cancel()
            return
        }
        moveTo(xPx, yPx)
        // The move may have found that there is nothing left to move.
        if (!isActive) return
        val page = loopPage
        end()
        if (page == null) selection.finishMove() else select(page)
    }

    private fun select(page: Page) {
        val scale = session.viewport.pixelsPerMm.toFloat()
        if (loop.extentMm * scale < sizes.tapSlop) return
        // Null if the page is still being read, or gone.
        val ink = session.ink.pageInk(page.id) ?: return
        if (ink.readOnly != null) return
        val settings = session.toolSettings
        val strokes = loop.findStrokes(ink, page.size, settings.lassoMode, hitTest)
        val images =
            if (settings.lassoSelectsImages) {
                loop.findImages(ink.images, page.size, settings.lassoMode)
            } else {
                emptyList()
            }
        selection.select(page, strokes, images)
    }

    /** The gesture was interrupted: no loop, and the selection is what it was. */
    fun cancel() {
        if (!isActive) return
        end()
        selection.cancelMove()
    }

    private fun end() {
        pointerId = NO_POINTER
        loopPage = null
    }

    /** From the view to a page, in micrometers. */
    private fun pageX(index: Int, xPx: Float): Int {
        val viewport = session.viewport
        val mm = (xPx - viewport.pageLeftPx(index)) / viewport.pixelsPerMm
        return (mm * MICROMETERS_PER_MM).roundToInt()
    }

    private fun pageY(index: Int, yPx: Float): Int {
        val viewport = session.viewport
        val mm = (yPx - viewport.pageTopPx(index)) / viewport.pixelsPerMm
        return (mm * MICROMETERS_PER_MM).roundToInt()
    }
}
