package com.anvret.androidnotes.ink

import android.os.Process
import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.geometry.MutableParallelogram
import androidx.ink.geometry.MutableVec
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A disc is measured as an octagon: 4 rectangles, each between two opposite sides. */
private const val DISC_BOXES = 4
private const val DISC_STEP_DEGREES = 180f / DISC_BOXES
private const val HALF_SIDE_ANGLE = Math.PI / (2 * DISC_BOXES)

/** The octagon is as much inside the disc as outside: 4% of the radius at most. */
private val OCTAGON_SCALE = 2 / (1 + cos(HALF_SIDE_ANGLE))
private val DISC_BOX_LENGTH = (2 * OCTAGON_SCALE * cos(HALF_SIDE_ANGLE)).toFloat()
private val DISC_BOX_WIDTH = (2 * OCTAGON_SCALE * sin(HALF_SIDE_ANGLE)).toFloat()

/** Measures the outline that ink draws (ADR 0003). Main thread only, except where told. */
class InkHitTest : StrokeHitTest {
    // Used again for every measure.
    private val center = MutableVec()
    private val box = MutableParallelogram()

    override fun touches(
        shape: StrokeShape,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        radius: Float,
    ): Boolean {
        val length = hypot(toX - fromX, toY - fromY)
        val degrees = Math.toDegrees(atan2(toY - fromY, toX - fromX).toDouble()).toFloat()
        val x = (fromX + toX) / 2
        val y = (fromY + toY) / 2
        // The whole way and a bit more at the corners. Most strokes stop here.
        if (!boxTouches(shape, x, y, length + 2 * radius, 2 * radius, degrees)) return false
        return (length > 0 && boxTouches(shape, x, y, length, 2 * radius, degrees)) ||
            discTouches(shape, toX, toY, radius) ||
            discTouches(shape, fromX, fromY, radius)
    }

    private fun discTouches(shape: StrokeShape, x: Float, y: Float, radius: Float): Boolean {
        for (index in 0 until DISC_BOXES) {
            val degrees = index * DISC_STEP_DEGREES
            if (
                boxTouches(
                    shape,
                    x,
                    y,
                    DISC_BOX_LENGTH * radius,
                    DISC_BOX_WIDTH * radius,
                    degrees,
                )
            ) {
                return true
            }
        }
        return false
    }

    private fun boxTouches(
        shape: StrokeShape,
        x: Float,
        y: Float,
        length: Float,
        width: Float,
        degrees: Float,
    ): Boolean {
        center.x = x
        center.y = y
        box.populateFromCenterDimensionsAndRotationInDegrees(center, length, width, degrees)
        // The points of our strokes, so their outlines too, are already in page millimeters.
        return box.intersects(shape.hitMesh, AffineTransform.IDENTITY)
    }

    override fun prepare(ink: PageInk) = worker.execute {
        for (stroke in ink.strokes) if (stroke.stroke.deletedAt == null) stroke.shape.hitMesh
    }

    private companion object {
        /** Apart from those of the tiles, which the eraser needs drawn again at once. */
        val worker: Executor = Executors.newSingleThreadExecutor { work ->
            Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                work.run()
            }
        }
    }
}
