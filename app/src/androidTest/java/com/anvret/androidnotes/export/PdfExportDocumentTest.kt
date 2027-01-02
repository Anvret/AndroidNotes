package com.anvret.androidnotes.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.anvret.androidnotes.data.ImageFile
import com.anvret.androidnotes.ink.PageColors
import com.anvret.androidnotes.ink.cacheFile
import com.anvret.androidnotes.ink.halvesBitmap
import com.anvret.androidnotes.ink.saveTo
import com.anvret.androidnotes.ink.testImage
import com.anvret.androidnotes.ink.testPage
import com.anvret.androidnotes.ink.testStroke
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PdfStrokeStyle
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool
import java.io.File
import kotlin.math.PI
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Both styles must pass the same tests. On the device because it needs Android's PDF code and the
 * native library of ink.
 */
@RunWith(Parameterized::class)
class PdfExportDocumentTest(private val strokeStyle: PdfStrokeStyle) {
    private val file =
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "test.pdf")

    @After
    fun deleteFile() {
        file.delete()
    }

    @Test
    fun eachPageHasItsRealSize() {
        val a5 = testPage(PageBackground.DOTTED)
        val letter = a5.withFormat(PageFormat.LETTER, PageOrientation.LANDSCAPE)

        val sizes =
            export(a5 to emptyList(), letter to emptyList()) { renderer ->
                List(renderer.pageCount) { index ->
                    renderer.openPage(index).use { it.width to it.height }
                }
            }

        assertEquals(listOf(420 to 595, 792 to 612), sizes)
    }

    @Test
    fun theBackgroundIsIncluded() {
        val bitmap = draw(page = testPage(PageBackground.GRID))

        assertColor(Color.BLACK, bitmap, 72.5f, 50f)
        assertColor(Color.WHITE, bitmap, 72.5f, 72.5f)
    }

    @Test
    fun aDottedBackgroundHasItsDots() {
        val bitmap = draw(page = testPage(PageBackground.DOTTED))

        assertColor(Color.BLACK, bitmap, 75f, 50f)
        assertColor(Color.WHITE, bitmap, 72.5f, 50f)
    }

    @Test
    fun aStrokeHasItsWidth() {
        val bitmap = draw(testStroke(50 to 50, 100 to 50, color = Color.RED))

        assertColor(Color.RED, bitmap, 75f, 50.7f)
        assertColor(Color.WHITE, bitmap, 75f, 51.5f)
    }

    @Test
    fun anOutlineIsFilledAndALineIsStrokedWithItsWidth() {
        val drawn = mutableListOf<Pair<Paint.Style, Float>>()
        val canvas =
            object : Canvas() {
                override fun drawPath(path: Path, paint: Paint) {
                    drawn += paint.style to paint.strokeWidth
                }
            }

        pdfStrokeRenderer(strokeStyle)
            .draw(canvas, testStroke(50 to 50, 100 to 50, color = Color.RED))

        val expected =
            when (strokeStyle) {
                PdfStrokeStyle.OUTLINE -> Paint.Style.FILL to 0f
                PdfStrokeStyle.LINE -> Paint.Style.STROKE to 2f
            }
        assertEquals(listOf(expected), drawn)
    }

    @Test
    fun aStrokeOfOnePointIsADot() {
        val bitmap = draw(testStroke(50 to 50, color = Color.RED))

        assertColor(Color.RED, bitmap, 50f, 50f)
        assertColor(Color.WHITE, bitmap, 52f, 50f)
    }

    @Test
    fun aStylusHeldStillIsADot() {
        // Without the time, ink would only get one point.
        val stroke = testStroke(50 to 50, 50 to 50, 50 to 50, color = Color.RED, stepMs = 10)
        val bitmap = draw(stroke)

        assertColor(Color.RED, bitmap, 50f, 50f)
        assertColor(Color.WHITE, bitmap, 52f, 50f)
    }

    @Test
    fun aLoopIsFilledWhereItCrossesItselfAndEmptyInside() {
        // Goes right, then around, and crosses its start at (60, 50).
        val bitmap =
            draw(
                testStroke(
                    40 to 50,
                    80 to 50,
                    80 to 80,
                    60 to 80,
                    60 to 30,
                    color = Color.RED,
                ),
            )

        assertColor(Color.RED, bitmap, 60f, 50f)
        assertColor(Color.WHITE, bitmap, 70f, 65f)
    }

    @Test
    fun theHighlighterIsUnderThePenAndNotDarkerWhereItCrossesItself() {
        val highlighter =
            testStroke(
                40 to 50,
                80 to 50,
                80 to 80,
                60 to 80,
                60 to 30,
                color = Color.BLUE,
                widthMm = 5,
                tool = StrokeTool.HIGHLIGHTER,
            )
        val pen = testStroke(45 to 40, 45 to 60, color = Color.RED)

        val bitmap = draw(pen, highlighter)

        assertColor(Color.RED, bitmap, 45f, 50f)
        assertColor(Color.rgb(127, 127, 255), bitmap, 52f, 50f)
        assertColor(Color.rgb(127, 127, 255), bitmap, 60f, 50f)
    }

    @Test
    fun aHighlighterHasItsOpacityEvenWhereItCrossesItself() {
        val highlighter =
            testStroke(
                40 to 50,
                80 to 50,
                80 to 80,
                60 to 80,
                60 to 30,
                color = Color.BLUE,
                widthMm = 5,
                tool = StrokeTool.HIGHLIGHTER,
                opacity = 51,
            )

        val bitmap = draw(highlighter)

        assertColor(Color.rgb(204, 204, 255), bitmap, 52f, 50f)
        assertColor(Color.rgb(204, 204, 255), bitmap, 60f, 50f)
    }

    @Test
    fun aDeletedStrokeIsNotDrawn() {
        val stroke = testStroke(50 to 50, 100 to 50, color = Color.RED)

        assertColor(Color.WHITE, draw(stroke.withDeletedAt(1, now = 1)), 75f, 50f)
    }

    @Test
    fun imagesAreUnderTheInkAndAMissingOneIsShown() {
        val file = halvesBitmap(400, 200).saveTo(cacheFile("export.png"))
        val missing = testImage().copy(centerY = 150_000)
        val bitmap =
            draw(
                testStroke(70 to 60, 70 to 140, color = Color.GREEN),
                images = listOf(ImageFile(testImage(), file), ImageFile(missing, null)),
            )

        assertColor(Color.RED, bitmap, 55f, 95f)
        assertColor(Color.BLUE, bitmap, 85f, 95f)
        assertColor(Color.GREEN, bitmap, 70f, 95f)
        assertColor(Color.WHITE, bitmap, 45f, 95f)
        assertColor(Color.rgb(0xE0, 0xE0, 0xE0), bitmap, 70f, 143f)
    }

    @Test
    fun whatIsCutOffIsNotInTheFile() {
        // Random pixels: the size of the file tells how many it holds.
        val random = Random(1)
        val noise =
            Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888).also { bitmap ->
                val pixels = IntArray(800 * 400) { random.nextInt() or Color.BLACK }
                bitmap.setPixels(pixels, 0, 800, 0, 0, 800, 400)
            }
        val source = noise.saveTo(cacheFile("noise.png"))
        fun sizeOf(image: PageImage): Long {
            draw(images = listOf(ImageFile(image, source)))
            return file.length()
        }
        val whole = sizeOf(testImage())
        val crop = ImageCrop(0.75f, 0.5f, 1f, 1f)
        for (rotation in listOf(0f, 1f)) {
            val cropped = sizeOf(testImage().copy(crop = crop, rotation = rotation))
            assertTrue("$cropped of $whole bytes", cropped < whole / 4)
        }
    }

    @Test
    fun aCroppedImageShowsOnlyItsPart() {
        val source = halvesBitmap(400, 200).saveTo(cacheFile("export.png"))
        val image = testImage().copy(crop = ImageCrop(0.5f, 0f, 1f, 1f))
        val straight = draw(images = listOf(ImageFile(image, source)))
        assertColor(Color.WHITE, straight, 55f, 100f)
        assertColor(Color.BLUE, straight, 85f, 100f)
        // Upside down: what shows is on the left.
        val turned = draw(images = listOf(ImageFile(image.copy(rotation = PI.toFloat()), source)))
        assertColor(Color.BLUE, turned, 55f, 100f)
        assertColor(Color.WHITE, turned, 85f, 100f)
    }

    /** Colors can be a bit off, because the renderer converts them. */
    private fun assertColor(expected: Int, bitmap: Bitmap, xMm: Float, yMm: Float) {
        val pixel = bitmap.getPixel((xMm * PIXELS_PER_MM).toInt(), (yMm * PIXELS_PER_MM).toInt())
        assertEquals("red", Color.red(expected).toFloat(), Color.red(pixel).toFloat(), 8f)
        assertEquals("green", Color.green(expected).toFloat(), Color.green(pixel).toFloat(), 8f)
        assertEquals("blue", Color.blue(expected).toFloat(), Color.blue(pixel).toFloat(), 8f)
    }

    private fun draw(
        vararg strokes: Stroke,
        page: Page = testPage(PageBackground.BLANK),
        images: List<ImageFile> = emptyList(),
    ): Bitmap =
        export(page to strokes.sortedWith(Stroke.DRAWING_ORDER), images = images) { renderer ->
            val bitmap =
                Bitmap.createBitmap(
                    (page.size.widthMm * PIXELS_PER_MM).toInt(),
                    (page.size.heightMm * PIXELS_PER_MM).toInt(),
                    Bitmap.Config.ARGB_8888,
                )
            renderer.openPage(0).use {
                it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
            bitmap
        }

    private fun <T> export(
        vararg pages: Pair<Page, List<Stroke>>,
        images: List<ImageFile> = emptyList(),
        read: (PdfRenderer) -> T,
    ): T {
        val colors = PageColors(paper = Color.WHITE, pattern = Color.BLACK)
        PdfExportDocument(colors, pdfStrokeRenderer(strokeStyle), pages.size).use { document ->
            for ((page, strokes) in pages) document.addPage(page, images, strokes)
            file.outputStream().use { document.writeTo(it) }
        }
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return PdfRenderer(descriptor).use(read)
    }

    companion object {
        private const val PIXELS_PER_MM = 10

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun strokeStyles() = PdfStrokeStyle.entries
    }
}
