package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The middle of an image stays this far inside the page, so that it can always be reached. */
private const val EDGE_MARGIN_UM = 2_000.0

/** The longest side of an image is at least this. */
private const val MIN_LONG_SIDE_UM = 5_000.0

/** A very long image stops getting smaller before its short side is thinner than this. */
private const val MIN_SHORT_SIDE_UM = 100.0

/** How many times the longest side of its page an image can measure. */
private const val MAX_PAGE_SIDES = 3.0

/**
 * The longest side of a whole image, 100 m. Only one that is cropped then enlarged again and again
 * gets there: beyond, its crop would no longer be precise.
 */
private const val MAX_WHOLE_SIDE_UM = 100_000_000.0

/** What shows of an image is at least this wide and high once cropped, or half of a small one. */
private const val MIN_CROP_SIDE_UM = 5_000.0

/** This near a quarter turn, in radians, an image is straight: the rest is only rounding. */
private const val STRAIGHT_ANGLE = 1e-5

/** A new image takes at most this share of the page in each direction. */
private const val NEW_IMAGE_SHARE = 0.6f

/** And is not enlarged beyond this many pixels for a millimeter, about 250 dpi. */
private const val NEW_IMAGE_PIXELS_PER_MM = 10f

/** But it is at least this long, to be seen and grabbed. */
private const val NEW_IMAGE_MIN_MM = 10f

/** Where a new image goes, in micrometers of its page. */
data class ImagePlace(val centerX: Int, val centerY: Int, val width: Int, val height: Int)

/** At the center of a [page], for an image of this size in pixels. */
fun newImagePlace(page: PageSize, widthPx: Int, heightPx: Int): ImagePlace {
    val longest = maxOf(widthPx, heightPx)
    val mmPerPixel =
        minOf(
            maxOf(1 / NEW_IMAGE_PIXELS_PER_MM, NEW_IMAGE_MIN_MM / longest),
            page.widthMm * NEW_IMAGE_SHARE / widthPx,
            page.heightMm * NEW_IMAGE_SHARE / heightPx,
        )
    val scale = mmPerPixel * MICROMETERS_PER_MM
    return ImagePlace(
        centerX = (page.widthMm / 2 * MICROMETERS_PER_MM).roundToInt(),
        centerY = (page.heightMm / 2 * MICROMETERS_PER_MM).roundToInt(),
        width = (widthPx * scale).roundToInt().coerceAtLeast(1),
        height = (heightPx * scale).roundToInt().coerceAtLeast(1),
    )
}

// What shows of an image: all of it, or its crop. In micrometers.

val PageImage.visibleWidth: Double
    get() = width * (crop.right - crop.left).toDouble()

val PageImage.visibleHeight: Double
    get() = height * (crop.bottom - crop.top).toDouble()

/** The middle of what shows, on the page. */
val PageImage.visibleCenterX: Double
    get() = centerX + turnedX(rotation.toDouble(), cropOffsetX(width), cropOffsetY(height))

val PageImage.visibleCenterY: Double
    get() = centerY + turnedY(rotation.toDouble(), cropOffsetX(width), cropOffsetY(height))

/** Around what shows, even beyond the page, in millimeters. */
fun PageImage.visibleBounds(): MmBox {
    val cos = abs(cos(rotation.toDouble()))
    val sin = abs(sin(rotation.toDouble()))
    val halfWidth = (cos * visibleWidth + sin * visibleHeight) / 2
    val halfHeight = (sin * visibleWidth + cos * visibleHeight) / 2
    return MmBox(
        ((visibleCenterX - halfWidth) / MICROMETERS_PER_MM).toFloat(),
        ((visibleCenterY - halfHeight) / MICROMETERS_PER_MM).toFloat(),
        ((visibleCenterX + halfWidth) / MICROMETERS_PER_MM).toFloat(),
        ((visibleCenterY + halfHeight) / MICROMETERS_PER_MM).toFloat(),
    )
}

/** From the center of the whole image to that of its crop, before the rotation. */
private fun PageImage.cropOffsetX(width: Int) = ((crop.left + crop.right) / 2.0 - 0.5) * width

private fun PageImage.cropOffsetY(height: Int) = ((crop.top + crop.bottom) / 2.0 - 0.5) * height

internal fun turnedX(radians: Double, x: Double, y: Double) = cos(radians) * x - sin(radians) * y

internal fun turnedY(radians: Double, x: Double, y: Double) = sin(radians) * x + cos(radians) * y

/** With the middle of what shows at ([x], [y]), brought back on the [page] if it is outside. */
private fun PageImage.placedAt(
    x: Double,
    y: Double,
    page: PageSize,
    width: Int = this.width,
    height: Int = this.height,
    rotation: Float = this.rotation,
): PageImage {
    val offsetX = cropOffsetX(width)
    val offsetY = cropOffsetY(height)
    val radians = rotation.toDouble()
    val inX = insidePage(x, page.widthMm)
    val inY = insidePage(y, page.heightMm)
    return copy(
        centerX = (inX - turnedX(radians, offsetX, offsetY)).roundToInt(),
        centerY = (inY - turnedY(radians, offsetX, offsetY)).roundToInt(),
        width = width,
        height = height,
        rotation = rotation,
    )
}

/** The nearest place inside a side of the page. The middle of one too short for the margins. */
private fun insidePage(place: Double, sideMm: Float): Double {
    val side = sideMm * MICROMETERS_PER_MM.toDouble()
    val margin = minOf(EDGE_MARGIN_UM, side / 2)
    return place.coerceIn(margin, side - margin)
}

/** This far from where it is, in micrometers, as far as it can go. */
fun PageImage.movedBy(dx: Double, dy: Double, page: PageSize): PageImage =
    placedAt(visibleCenterX + dx, visibleCenterY + dy, page)

/**
 * Resized as if this [corner] had moved by ([dx], [dy]), in micrometers of the page: the opposite
 * one stays in place, unless the middle of the image would leave the page. The proportions are
 * kept, and past the opposite corner it stays at its smallest size.
 */
fun PageImage.resizedBy(
    corner: SelectionHandle,
    dx: Double,
    dy: Double,
    page: PageSize,
): PageImage {
    val radians = rotation.toDouble()
    val sideX = if (corner.isRight) visibleWidth else -visibleWidth
    val sideY = if (corner.isBottom) visibleHeight else -visibleHeight
    // From the opposite corner to this one.
    val diagonalX = turnedX(radians, sideX, sideY)
    val diagonalY = turnedY(radians, sideX, sideY)
    val square = diagonalX * diagonalX + diagonalY * diagonalY
    val scale =
        (1 + (dx * diagonalX + dy * diagonalY) / square).coerceIn(smallestScale, largestScale(page))
    return placedAt(
        visibleCenterX + diagonalX * (scale - 1) / 2,
        visibleCenterY + diagonalY * (scale - 1) / 2,
        page,
        width = (width * scale).roundToInt().coerceAtLeast(1),
        height = (height * scale).roundToInt().coerceAtLeast(1),
    )
}

// How much an image can be resized. One that is already beyond a limit does not jump back to it.

/** At most 1. */
internal val PageImage.smallestScale: Double
    get() {
        val long = maxOf(visibleWidth, visibleHeight)
        val short = minOf(visibleWidth, visibleHeight)
        return minOf(maxOf(MIN_LONG_SIDE_UM / long, MIN_SHORT_SIDE_UM / short), 1.0)
    }

/** At least 1. */
internal fun PageImage.largestScale(page: PageSize): Double {
    val pageSide = maxOf(page.widthMm, page.heightMm) * MICROMETERS_PER_MM * MAX_PAGE_SIDES
    val largest =
        minOf(
            pageSide / maxOf(visibleWidth, visibleHeight),
            MAX_WHOLE_SIDE_UM / maxOf(width, height),
        )
    return maxOf(largest, 1.0)
}

/** Moved, resized and turned by [change], which is in micrometers, like the strokes around it. */
fun PageImage.changedBy(change: Similarity): PageImage {
    val scale = change.scale
    return copy(
        centerX = change.mapX(centerX.toDouble(), centerY.toDouble()).roundToInt(),
        centerY = change.mapY(centerX.toDouble(), centerY.toDouble()).roundToInt(),
        width = (width * scale).roundToInt().coerceAtLeast(1),
        height = (height * scale).roundToInt().coerceAtLeast(1),
        rotation = rotation.turnedBy(change.radians),
    )
}

/** An angle in radians, exactly a quarter turn when only rounding makes the difference. */
private fun Float.turnedBy(radians: Double): Float {
    if (radians == 0.0) return this
    val angle = this + radians
    val quarter = (angle / (PI / 2)).roundToInt() * (PI / 2)
    val turned = if (abs(angle - quarter) < STRAIGHT_ANGLE) quarter else angle
    return turned.mod(2 * PI).toFloat()
}

/** Turned by [degrees], clockwise, around its middle. Straight when it is nearly so. */
fun PageImage.turnedBy(degrees: Double, page: PageSize): PageImage {
    val angle = snappedAngle(rotation * 180 / PI + degrees)
    return placedAt(
        visibleCenterX,
        visibleCenterY,
        page,
        rotation = (angle * PI / 180).toFloat(),
    )
}

/**
 * The crop [from] once this [handle] has moved by ([dx], [dy]), in micrometers of the page. It
 * stays inside the whole image, and the other sides do not move.
 */
fun PageImage.cropMovedBy(from: ImageCrop, handle: CropHandle, dx: Double, dy: Double): ImageCrop {
    val radians = -rotation.toDouble()
    val x = turnedX(radians, dx, dy) / width
    val y = turnedY(radians, dx, dy) / height
    // One that is already smaller does not jump.
    val minWidth = minOf(smallestCrop(width), from.right - from.left)
    val minHeight = minOf(smallestCrop(height), from.bottom - from.top)
    return ImageCrop(
        left = if (handle.x < 0) moved(from.left, x, 0f, from.right - minWidth) else from.left,
        top = if (handle.y < 0) moved(from.top, y, 0f, from.bottom - minHeight) else from.top,
        right = if (handle.x > 0) moved(from.right, x, from.left + minWidth, 1f) else from.right,
        bottom = if (handle.y > 0) moved(from.bottom, y, from.top + minHeight, 1f) else from.bottom,
    )
}

/** In fractions of a side of the whole image. */
private fun smallestCrop(side: Int) = (minOf(MIN_CROP_SIDE_UM, side / 2.0) / side).toFloat()

private fun moved(side: Float, by: Double, min: Float, max: Float) =
    minOf(maxOf((side + by).toFloat(), min), max)

/**
 * With this [crop]. What still shows stays in place, unless its middle is outside the [page], where
 * no finger could reach it any more.
 */
fun PageImage.croppedTo(crop: ImageCrop, page: PageSize): PageImage {
    val cropped = copy(crop = crop)
    val x = cropped.visibleCenterX / MICROMETERS_PER_MM
    val y = cropped.visibleCenterY / MICROMETERS_PER_MM
    if (x in 0.0..page.widthMm.toDouble() && y in 0.0..page.heightMm.toDouble()) return cropped
    return cropped.movedBy(0.0, 0.0, page)
}

/**
 * Whether a point of the page is on what shows, or on an area around it of at least [minSide], all
 * in millimeters.
 */
fun PageImage.contains(xMm: Float, yMm: Float, minSide: Float = 0f): Boolean {
    val dx = xMm * MICROMETERS_PER_MM - visibleCenterX
    val dy = yMm * MICROMETERS_PER_MM - visibleCenterY
    val radians = -rotation.toDouble()
    val side = minSide * MICROMETERS_PER_MM.toDouble()
    return abs(turnedX(radians, dx, dy)) <= maxOf(visibleWidth, side) / 2 &&
        abs(turnedY(radians, dx, dy)) <= maxOf(visibleHeight, side) / 2
}

/**
 * The image a finger touches there, or null: the topmost one, or else one so small that the finger
 * can only land near it. A locked image ignores touches, except [withLocked], to unlock it.
 */
fun List<PageImage>.imageAt(
    xMm: Float,
    yMm: Float,
    minSide: Float,
    withLocked: Boolean = false,
): PageImage? {
    val touchable = filter { it.deletedAt == null && (withLocked || !it.isLocked) }
    return touchable.findLast { it.contains(xMm, yMm) }
        ?: touchable.findLast { it.contains(xMm, yMm, minSide) }
}

/**
 * The part of the image that shows in this [area] of the page, in fractions of the whole image, or
 * null if none does. A bit more when the image is turned.
 */
fun PageImage.partIn(area: MmBox): ImageCrop? {
    val radians = -rotation.toDouble()
    var left = Double.POSITIVE_INFINITY
    var top = Double.POSITIVE_INFINITY
    var right = Double.NEGATIVE_INFINITY
    var bottom = Double.NEGATIVE_INFINITY
    for (corner in 0 until 4) {
        val xMm = if (corner % 2 == 0) area.left else area.right
        val yMm = if (corner < 2) area.top else area.bottom
        val x = xMm * MICROMETERS_PER_MM.toDouble() - centerX
        val y = yMm * MICROMETERS_PER_MM.toDouble() - centerY
        val inX = turnedX(radians, x, y) / width + 0.5
        val inY = turnedY(radians, x, y) / height + 0.5
        left = minOf(left, inX)
        top = minOf(top, inY)
        right = maxOf(right, inX)
        bottom = maxOf(bottom, inY)
    }
    val visibleLeft = maxOf(crop.left, left.toFloat())
    val visibleTop = maxOf(crop.top, top.toFloat())
    val visibleRight = minOf(crop.right, right.toFloat())
    val visibleBottom = minOf(crop.bottom, bottom.toFloat())
    if (visibleLeft >= visibleRight || visibleTop >= visibleBottom) return null
    return ImageCrop(visibleLeft, visibleTop, visibleRight, visibleBottom)
}
