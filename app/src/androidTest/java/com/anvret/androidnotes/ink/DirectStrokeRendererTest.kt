package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Mesh
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.StrokeTool
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because it needs the native library of ink. At 10 px per mm. */
@RunWith(AndroidJUnit4::class)
class DirectStrokeRendererTest {
    @Test
    fun noMeshIsGivenToTheCanvas() {
        for (tool in StrokeTool.entries) {
            var paths = 0
            val canvas =
                object : Canvas(Bitmap.createBitmap(TILE_PX, TILE_PX, Bitmap.Config.ARGB_8888)) {
                    override fun drawPath(path: android.graphics.Path, paint: Paint) {
                        paths++
                    }

                    override fun drawMesh(
                        mesh: Mesh,
                        blendMode: android.graphics.BlendMode?,
                        paint: Paint,
                    ) = throw AssertionError("$tool drawn as a mesh")
                }

            DirectStrokeRenderer().draw(canvas, crossing(tool), PageTheme.LIGHT)

            assertEquals("$tool", 1, paths)
        }
    }

    @Test
    fun aStrokeLooksLikeItsTile() {
        for (theme in PageTheme.entries) {
            for (tool in StrokeTool.entries) {
                val shape = crossing(tool)
                val direct = Bitmap.createBitmap(TILE_PX, TILE_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(direct).apply { scale(10f, 10f) }
                DirectStrokeRenderer().draw(canvas, shape, theme)

                val ink = PageInk(PageStrokes(listOf(shape.stroke)))
                val request = Picture<Bitmap>(MmBox(0f, 0f, 51.2f, 51.2f)).request(ink)
                val tile =
                    checkNotNull(
                        InkPainter().paintTile(request, 0f, 0f, TILE_PX, TILE_PX, 10f, theme),
                    )

                var inked = 0
                var different = 0
                for (y in 0 until TILE_PX) {
                    for (x in 0 until TILE_PX) {
                        val a = direct.getPixel(x, y)
                        val b = tile.getPixel(x, y)
                        if (Color.alpha(b) != 0) inked++
                        if (abs(Color.alpha(a) - Color.alpha(b)) > 64) different++
                    }
                }
                assertTrue("$tool $theme: nothing drawn", inked > 1000)
                assertTrue(
                    "$tool $theme: $different of $inked pixels differ",
                    different < inked / 20,
                )
            }
        }
    }

    /** With sharp turns, and a crossing that must not get darker. */
    private fun crossing(tool: StrokeTool) =
        StrokeShape(
            testStroke(
                10 to 10,
                40 to 40,
                40 to 10,
                10 to 40,
                color = Color.RED,
                widthMm = 3,
                tool = tool,
                stepMs = 100,
            ),
        )
}
