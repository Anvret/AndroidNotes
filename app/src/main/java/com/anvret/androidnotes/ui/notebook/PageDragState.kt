package com.anvret.androidnotes.ui.notebook

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.toOffset
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val SETTLE_MILLIS = 200
private const val NANOS_PER_SECOND = 1e9f

/**
 * The thumbnail being dragged in a grid of pages. The keys of the [grid] are the page IDs, and its
 * cells all have the same size. Positions are those of the grid items, in pixels.
 *
 * Moving the finger only changes [translation], read when the thumbnail is drawn. The grid
 * recomposes when [index] changes. Main thread only.
 */
@Stable
internal class PageDragState(
    private val grid: LazyGridState,
    private val scope: CoroutineScope,
) {
    /** The page being dragged, or going to its cell after the drop. */
    var pageId by mutableStateOf<UUID?>(null)
        private set

    /** Where [pageId] goes among the pages. */
    var index by mutableIntStateOf(0)
        private set

    private var isHeld by mutableStateOf(false)
    private var finger by mutableStateOf(Offset.Zero)

    /** Where the finger was when it took the thumbnail. */
    private var origin = Offset.Zero

    /** Whether the finger has really moved since then. The grid does not scroll before. */
    private var hasMoved by mutableStateOf(false)

    /** From the corner of the thumbnail to the finger. */
    private var grip = Offset.Zero

    /** What is left of [translation] after the drop. */
    private var remaining by mutableStateOf(Offset.Zero)
    private var settling: Job? = null

    /** From the cell of the dragged thumbnail to where it is shown. */
    val translation: Offset
        get() {
            if (!isHeld) return remaining
            val item = grid.layoutInfo.visibleItemsInfo.find { it.key == pageId }
            return if (item == null) Offset.Zero else finger - grip - item.offset.toOffset()
        }

    /** Takes the thumbnail under a point of the grid. Returns false if there is none. */
    fun start(position: Offset): Boolean {
        val point = toItems(position)
        val item =
            grid.layoutInfo.visibleItemsInfo.find {
                val inside = point - it.offset.toOffset()
                inside.x >= 0 &&
                    inside.x < it.size.width &&
                    inside.y >= 0 &&
                    inside.y < it.size.height
            } ?: return false
        val id = item.key as? UUID ?: return false
        settling?.cancel()
        finger = point
        origin = point
        hasMoved = false
        grip = point - item.offset.toOffset()
        index = item.index
        pageId = id
        isHeld = true
        return true
    }

    /** @param slop how far a finger that holds still can go, in pixels */
    fun moveTo(position: Offset, slop: Float) {
        finger = toItems(position)
        if ((finger - origin).getDistance() > slop) hasMoved = true
        findCell()
    }

    /**
     * Lets the thumbnail go to its cell. The page stays at [index] in the meantime, which leaves
     * time for the new order to arrive.
     */
    fun drop() {
        val target = cells()?.let { Offset(it.leftOf(index), it.topOf(index)) }
        remaining = if (target == null) Offset.Zero else finger - grip - target
        isHeld = false
        settling = scope.launch {
            animate(
                typeConverter = Offset.VectorConverter,
                initialValue = remaining,
                targetValue = Offset.Zero,
                animationSpec = tween(SETTLE_MILLIS),
            ) { value, _ ->
                remaining = value
            }
            // The animation takes no time when the user turned the animations off.
            withFrameNanos {}
            pageId = null
        }
    }

    /** Puts the page back where it was. */
    fun cancel() {
        isHeld = false
        remaining = Offset.Zero
        pageId = null
    }

    /**
     * Scrolls the grid while the thumbnail is held near its top or its bottom. Runs until it is
     * cancelled, but does nothing between two scrolls.
     *
     * @param zone the height of the areas that scroll
     * @param maxSpeed in pixels per second
     */
    suspend fun autoScroll(zone: Float, maxSpeed: Float) {
        snapshotFlow { scrollSpeed(zone) != 0f }
            .collectLatest { scrolls ->
                if (!scrolls) return@collectLatest
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    grid.scrollBy(scrollSpeed(zone) * maxSpeed * (now - last) / NANOS_PER_SECOND)
                    last = now
                    // Another cell is now under the finger.
                    if (isHeld) findCell()
                }
            }
    }

    private fun scrollSpeed(zone: Float): Float {
        // A long press near an edge must not move the page by itself.
        if (!isHeld || !hasMoved) return 0f
        val info = grid.layoutInfo
        val start = info.viewportStartOffset.toFloat()
        val speed = autoScrollSpeed(finger.y, start, info.viewportEndOffset.toFloat(), zone)
        val canScroll = if (speed < 0) grid.canScrollBackward else grid.canScrollForward
        return if (canScroll) speed else 0f
    }

    /** Gives the page the cell that its thumbnail covers most, among those on screen. */
    private fun findCell() {
        val info = grid.layoutInfo
        val cells = cells() ?: return
        val height = cellHeight() ?: return
        val halfStep = (height + info.mainAxisItemSpacing) / 2f
        // A cell off screen is not composed: the thumbnail would disappear.
        val highest = info.viewportStartOffset - height + halfStep + 1
        val lowest = maxOf(highest, info.viewportEndOffset - halfStep - 1)
        val corner = finger - grip
        val y = corner.y.coerceIn(highest, lowest)
        val nearest = cells.nearest(corner.x, y, info.totalItemsCount)
        if (nearest == index) return
        // Otherwise the grid would scroll to follow its first visible page when that one moves.
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        index = nearest
    }

    private fun cellHeight(): Int? = grid.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.height

    private fun cells(): PageCells? {
        val info = grid.layoutInfo
        // The row is negative for an item that is leaving the screen.
        val item = info.visibleItemsInfo.firstOrNull { it.row >= 0 && it.column >= 0 }
        if (item == null) return null
        val columns = info.maxSpan
        // The gaps are what the cells leave of the width.
        val gaps = info.viewportSize.width - columns * item.size.width
        val stepX = item.size.width + if (columns > 1) gaps / (columns - 1f) else 0f
        val stepY = (item.size.height + info.mainAxisItemSpacing).toFloat()
        return PageCells(
            columns = columns,
            left = item.offset.x - item.column * stepX,
            top = item.offset.y - item.row * stepY,
            stepX = stepX,
            stepY = stepY,
        )
    }

    /** The items are placed from the end of the top padding, the pointers from the top. */
    private fun toItems(position: Offset) =
        position + Offset(0f, grid.layoutInfo.viewportStartOffset.toFloat())
}

/** Drags the thumbnails of a grid after a long press. To put on the grid itself. */
@Composable
internal fun Modifier.dragPages(
    drag: PageDragState,
    onStart: () -> Unit,
    onDrop: () -> Unit,
): Modifier {
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnDrop by rememberUpdatedState(onDrop)
    return pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!drag.start(press.position)) return@awaitEachGesture
            var dropped = false
            try {
                currentOnStart()
                while (true) {
                    // In the first pass, before the grid can scroll and a thumbnail be tapped.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.find { it.id == press.id }
                    // The system consumes the events of a gesture it cancels.
                    if (change == null || change.isConsumed) break
                    for (other in event.changes) other.consume()
                    if (!change.pressed) {
                        dropped = true
                        break
                    }
                    drag.moveTo(change.position, viewConfiguration.touchSlop)
                }
            } finally {
                if (!dropped) drag.cancel()
            }
            if (dropped) {
                currentOnDrop()
                drag.drop()
            }
        }
    }
}
