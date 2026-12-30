package com.anvret.androidnotes.ink

import android.os.Process
import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.geometry.MutableBox
import androidx.ink.geometry.MutableTriangle
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Measures the outline that ink draws (ADR 0003). Its points are already in page millimeters, like
 * those of our strokes. One thread at a time for each instance, except where told.
 */
class InkHitTest : StrokeHitTest {
    // Used again for every measure.
    private val box = MutableBox()
    private val triangle = MutableTriangle()

    override fun touches(shape: StrokeShape, area: TipArea): Boolean {
        val mesh = shape.hitMesh
        box.setXBounds(area.left, area.right).setYBounds(area.top, area.bottom)
        // Most strokes stop here.
        if (!box.intersects(mesh, AffineTransform.IDENTITY)) return false
        // The area is convex: these triangles from its first corner fill it.
        triangle.p0.x = area.x(0)
        triangle.p0.y = area.y(0)
        for (index in 2 until area.size) {
            triangle.p1.x = area.x(index - 1)
            triangle.p1.y = area.y(index - 1)
            triangle.p2.x = area.x(index)
            triangle.p2.y = area.y(index)
            if (triangle.intersects(mesh, AffineTransform.IDENTITY)) return true
        }
        return false
    }

    override fun prepare(preparation: HitPreparation) = worker.execute {
        preparation.forEachStroke { it.hitMesh }
    }

    private companion object {
        /**
         * Apart from those of the tiles, which the eraser needs drawn again at once. With the same
         * priority: the main thread may have to wait for the stroke being computed.
         */
        val worker: Executor = Executors.newSingleThreadExecutor { work ->
            Thread {
                Process.setThreadPriority(WORKER_PRIORITY)
                work.run()
            }
        }
    }
}
