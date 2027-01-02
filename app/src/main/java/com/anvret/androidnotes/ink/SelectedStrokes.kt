package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/** Near a multiple of [QUARTER_TURN], in degrees, a selection takes exactly this direction. */
private const val SNAP_ANGLE = 2.0
private const val QUARTER_TURN = 90.0
private const val WHOLE_TURN = 360.0

/** [degrees], or the multiple of 90 within [SNAP_ANGLE] of it. From 0 to 360, 360 excluded. */
internal fun snappedAngle(degrees: Double): Double {
    val angle = degrees.mod(WHOLE_TURN)
    val quarter = (angle / QUARTER_TURN).roundToInt() * QUARTER_TURN
    return (if (abs(angle - quarter) <= SNAP_ANGLE) quarter else angle).mod(WHOLE_TURN)
}

/**
 * Where a selection is compared with where it was made: how it is on screen now. It is the same
 * object from move to move, although each one makes new strokes, and whatever happens to the rest
 * of the page. Once the strokes are resized, turned or recolored, the selection gets another one,
 * and this one stays as it was at the end of the change.
 */
class SelectionPosition internal constructor() {
    /** In micrometers. */
    internal val change = Similarity()
}

/**
 * The ink of a page in two parts, so that a change of the selection draws none of it again: what
 * stays in place, and the strokes that change. [strokes] are as they were when they were lifted.
 */
class LiftedInk
internal constructor(
    ink: PageInk,
    ids: Set<UUID>,
    val position: SelectionPosition,
    // The [position] of [strokes], in micrometers.
    private val startX: Int,
    private val startY: Int,
) {
    // How far [strokes] are from where they are on screen, in millimeters, if they only moved.
    val xMm: Float
        get() = ((position.change.x - startX) / MICROMETERS_PER_MM).toFloat()

    val yMm: Float
        get() = ((position.change.y - startY) / MICROMETERS_PER_MM).toFloat()

    val base: PageInk = ink.filter { it.stroke.id !in ids }
    val strokes: PageInk = ink.filter { it.stroke.id in ids }

    /** Around [strokes]. Touches nothing if there are none. */
    val bounds: MmBox = around(strokes.strokes.map { it.shape.bounds })

    /** From [strokes] to what they are on screen now, in millimeters. */
    fun change(): Similarity {
        val start = Similarity(x = -startX.toDouble(), y = -startY.toDouble())
        return start.then(position.change).inUnits(1.0 / MICROMETERS_PER_MM, 0.0, 0.0)
    }
}

private fun around(boxes: List<MmBox>): MmBox =
    boxes.fold(MmBox.EMPTY) { all, box ->
        MmBox(
            minOf(all.left, box.left),
            minOf(all.top, box.top),
            maxOf(all.right, box.right),
            maxOf(all.bottom, box.bottom),
        )
    }

/**
 * How much a selection was turned since it was made, and around what, in micrometers. So it can
 * come back exactly to its first direction, although its frame does not turn with it.
 */
internal class SelectionTurn(val degrees: Double, val centerX: Double, val centerY: Double) {
    fun changedBy(change: Similarity, degrees: Double) =
        SelectionTurn(degrees, change.mapX(centerX, centerY), change.mapY(centerX, centerY))
}

/**
 * Selected strokes and images, all on one page. There is at least one of either. Only the change in
 * progress (a move, a resize or a rotation) is not fixed: anything else makes another object.
 */
class SelectedStrokes
internal constructor(
    val pageId: UUID,
    internal val pageSize: PageSize,
    /** As they are saved, in drawing order. */
    val strokes: List<PageStroke>,
    /** As they are saved, in drawing order. None is locked. */
    val images: List<PageImage>,
    /** The ink of the page they were taken from. */
    val ink: PageInk,
    /** Of the [strokes] only: nothing is drawn ahead for the images. */
    val lifted: LiftedInk,
    // Their position without the change in progress, in micrometers.
    internal val savedX: Int,
    internal val savedY: Int,
    turn: SelectionTurn?,
    /** That of the selection it was made from by an action, whose pictures may still be shown. */
    internal val madeFrom: SelectionPosition?,
) {
    internal val ids: Set<UUID> = strokes.mapTo(HashSet()) { it.stroke.id }
    internal val imageIds: Set<UUID> = images.mapTo(HashSet()) { it.id }

    /** Around the ink of the [strokes] and the [images], without the change in progress. */
    val bounds: MmBox =
        around(strokes.map { it.shape.inkBounds } + images.map { it.visibleBounds() })

    /** The part of [bounds] that is on the page. */
    val visibleBounds: MmBox = bounds.cutAt(pageSize)
    private val limits = PageLimits(strokes, pageSize, bounds, images)
    private val hasHighlighter = strokes.any { it.stroke.tool == StrokeTool.HIGHLIGHTER }

    internal val maxWidthMm = (strokes.maxOfOrNull { it.stroke.width } ?: 0) / MICROMETERS_PER_MM

    internal val turn: SelectionTurn =
        turn
            ?: SelectionTurn(
                degrees = 0.0,
                centerX = (visibleBounds.left + visibleBounds.right) / 2.0 * MICROMETERS_PER_MM,
                centerY = (visibleBounds.top + visibleBounds.bottom) / 2.0 * MICROMETERS_PER_MM,
            )

    /** The stylus is moving, resizing or turning them. Nothing is saved until it is up. */
    var isMoving = false
        private set

    /** The change in progress, in micrometers. */
    internal val change = Similarity()

    /** How much [change] turns them, in degrees. */
    internal var turnedBy = 0.0
        private set

    /** The place of the ink during a resize that [keepsWidths]. */
    internal val fixedWidths by
        lazy(LazyThreadSafetyMode.NONE) { FixedWidths(strokes, images, pageSize, limits) }

    /** The widths of the strokes do not follow the size. */
    internal var keepsWidths = false
        private set

    // Used again for each event.
    private val saved = Similarity(x = savedX.toDouble(), y = savedY.toDouble())
    private val turned = Similarity()

    /**
     * Whether pictures of the strokes, resized and turned, are not what they will be: their widths
     * stay the same, or the tip of the highlighter, which is not round, does not turn with them.
     */
    val looksDifferent: Boolean
        get() =
            strokes.isNotEmpty() &&
                !change.isMove &&
                (keepsWidths || (hasHighlighter && turnedBy != 0.0))

    init {
        show()
    }

    /** One of the [images], or its last saved state, as the change in progress shows it. */
    fun shown(image: PageImage): PageImage = if (isMoving) image.changedBy(change) else image

    /** Other strokes, which look like [lifted] once moved this far, and the images with them. */
    internal fun with(
        strokes: List<PageStroke>,
        images: List<PageImage>,
        ink: PageInk,
        dx: Int,
        dy: Int,
    ) =
        SelectedStrokes(
            pageId,
            pageSize,
            strokes,
            images,
            ink,
            lifted,
            savedX + dx,
            savedY + dy,
            turn.changedBy(Similarity(x = dx.toDouble(), y = dy.toDouble()), turn.degrees),
            madeFrom,
        )

    /** The same selection, but [lifted] is not what the page shows any more. */
    internal fun liftedAgain(
        strokes: List<PageStroke>,
        images: List<PageImage>,
        ink: PageInk,
        dx: Int,
        dy: Int,
    ) =
        selectionOf(
            pageId,
            pageSize,
            strokes,
            images,
            ink,
            lifted.position,
            savedX + dx,
            savedY + dy,
            turn.changedBy(Similarity(x = dx.toDouble(), y = dy.toDouble()), turn.degrees),
        )

    /** Goes on with the change in progress of the same strokes. */
    internal fun goOnWith(other: SelectedStrokes) {
        isMoving = other.isMoving
        keepsWidths = other.keepsWidths
        turnedBy = other.turnedBy
        change.set(other.change)
        if (keepsWidths) fixedWidths.show(change)
        show()
    }

    /** This far from where they are, in micrometers. */
    internal fun moveTo(dx: Int, dy: Int) {
        isMoving = true
        change.setMove(limits.clampX(dx).toDouble(), limits.clampY(dy).toDouble())
        show()
    }

    /**
     * Resizes them as if their [corner] had moved this far, in micrometers. The opposite corner
     * stays in place. Past it, they stay at their smallest size.
     *
     * @param keepsWidths only their points are resized, see [FixedWidths]
     */
    internal fun resizeBy(corner: SelectionHandle, dx: Int, dy: Int, keepsWidths: Boolean) {
        isMoving = true
        this.keepsWidths = keepsWidths
        if (keepsWidths) {
            fixedWidths.resize(corner, dx, dy, change)
            show()
            return
        }
        val box = visibleBounds
        val cornerX = (if (corner.isRight) box.right else box.left).toDouble()
        val cornerY = (if (corner.isBottom) box.bottom else box.top).toDouble()
        val anchorX = (if (corner.isRight) box.left else box.right).toDouble()
        val anchorY = (if (corner.isBottom) box.top else box.bottom).toDouble()
        val diagonalX = (cornerX - anchorX) * MICROMETERS_PER_MM
        val diagonalY = (cornerY - anchorY) * MICROMETERS_PER_MM
        val square = diagonalX * diagonalX + diagonalY * diagonalY
        if (square == 0.0) return
        // Only what goes along the diagonal counts.
        val scale = 1 + (dx * diagonalX + dy * diagonalY) / square
        val x = anchorX * MICROMETERS_PER_MM
        val y = anchorY * MICROMETERS_PER_MM
        change.setScale(limits.clampScale(scale, x, y), x, y)
        show()
    }

    /**
     * Turns them by [degrees], clockwise, or by a bit more or less to give them a multiple of 90
     * degrees since they were selected. They stay as they are where they cannot stay on the page.
     */
    internal fun turnBy(degrees: Double) {
        isMoving = true
        val by = (snappedAngle(turn.degrees + degrees) - turn.degrees).mod(WHOLE_TURN)
        turned.setTurn(by, turn.centerX, turn.centerY)
        if (!limits.bringBack(turned)) return
        change.set(turned)
        turnedBy = by
        show()
    }

    /** What [turn] is once the change is done. */
    internal fun turnAfterChange() =
        turn.changedBy(change, (turn.degrees + turnedBy).mod(WHOLE_TURN))

    internal fun stopMoving() {
        isMoving = false
        keepsWidths = false
        turnedBy = 0.0
        change.setMove(0.0, 0.0)
        show()
    }

    private fun show() = lifted.position.change.setBoth(saved, change)
}

private fun MmBox.cutAt(page: PageSize) =
    MmBox(
        left.coerceIn(0f, page.widthMm),
        top.coerceIn(0f, page.heightMm),
        right.coerceIn(0f, page.widthMm),
        bottom.coerceIn(0f, page.heightMm),
    )

internal fun selectionOf(
    pageId: UUID,
    pageSize: PageSize,
    strokes: List<PageStroke>,
    images: List<PageImage>,
    ink: PageInk,
    position: SelectionPosition = SelectionPosition(),
    savedX: Int = 0,
    savedY: Int = 0,
    turn: SelectionTurn? = null,
    madeFrom: SelectionPosition? = null,
): SelectedStrokes {
    val ids = strokes.mapTo(HashSet()) { it.stroke.id }
    val lifted = LiftedInk(ink, ids, position, savedX, savedY)
    return SelectedStrokes(
        pageId,
        pageSize,
        strokes,
        images,
        ink,
        lifted,
        savedX,
        savedY,
        turn,
        madeFrom,
    )
}
