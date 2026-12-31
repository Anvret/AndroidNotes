package com.anvret.androidnotes.prototype

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * What can be checked without another PDF tool. The files themselves are checked by
 * `scripts/check_pdf_export.py`, from the folder given in the environment variable `PDF_PROTO_OUT`.
 */
@RunWith(Parameterized::class)
class PdfAssemblerTest(private val assembler: PdfAssembler) {
    @get:Rule val temporary = TemporaryFolder()

    private val folder: File
        get() =
            System.getenv("PDF_PROTO_OUT")?.let { File(it, assembler.name).apply { mkdirs() } }
                ?: temporary.root

    private fun sample(sample: SamplePdf) = sample.writeTo(folder, ::jpeg)

    @Test
    fun aMixedNotebookKeepsEveryPageAndItsSize() {
        val sources =
            listOf(SamplePdf.NORMAL, SamplePdf.ROTATED, SamplePdf.CROPPED, SamplePdf.USER_UNIT)
                .map(::sample)
                .associateWith(assembler::read)
        val pages = mixedNotebook(sources)
        val output = File(folder, "mixed_out.pdf")
        val done = ArrayList<Int>()
        assembler.assemble(pages, output, done::add)

        assertEquals((1..pages.size).toList(), done)
        val sizes = assembler.read(output).map { it.sizeMm }
        assertEquals(pages.size, sizes.size)
        for ((page, size) in pages.zip(sizes)) {
            val expected =
                when (page) {
                    is PaperPage -> page.size
                    is PdfPage -> sources.getValue(page.source)[page.index].sizeMm
                }
            assertEquals(expected.widthMm, size.widthMm, 0.01f)
            assertEquals(expected.heightMm, size.heightMm, 0.01f)
        }
    }

    /** Pages 4 to 6, 3, then 5 again, and two files whose pages alternate. */
    @Test
    fun pagesCanBeReorderedRepeatedAndMixed() {
        val normal = sample(SamplePdf.NORMAL)
        val rotated = sample(SamplePdf.ROTATED)
        val ink = { size: PdfPageBox -> { sampleInk(size.sizeMm).map { it.toLineShape() } } }
        val box = assembler.read(normal).first()
        val pages =
            listOf(3, 4, 5, 2, 4).flatMapIndexed { place, index ->
                listOf(
                    PdfPage(normal, index, if (place == 4) ({ emptyList() }) else ink(box)),
                    PdfPage(rotated, place, { emptyList() }),
                )
            }
        val output = File(folder, "reordered_out.pdf")
        assembler.assemble(pages, output)
        assertEquals(pages.size, assembler.read(output).size)
    }

    @Test
    fun aScanOf100PagesIsAssembled() {
        val source = sample(SamplePdf.SCAN)
        val boxes = assembler.read(source)
        val output = File(folder, "scan_out.pdf")
        assembler.assemble(mixedNotebook(mapOf(source to boxes)), output)
        assertEquals(SCAN_PAGES + 3, assembler.read(output).size)
    }

    @Test
    fun aWrongTableOfObjectsIsRepaired() {
        val source = sample(SamplePdf.DAMAGED)
        val output = File(folder, "damaged_out.pdf")
        assembler.assemble(mixedNotebook(mapOf(source to assembler.read(source))), output)
        assertEquals(15, assembler.read(output).size)
    }

    @Test
    fun notAPdfIsRefused() {
        val source = sample(SamplePdf.GARBAGE)
        assertThrows(IOException::class.java) { assembler.read(source) }
    }

    @Test
    fun aFileWithAPasswordIsRefused() {
        val source = sample(SamplePdf.USER_PASSWORD)
        assertThrows(EncryptedPdfException::class.java) { assembler.read(source) }
    }

    @Test
    fun aFileThatForbidsChangesIsRefused() {
        val source = sample(SamplePdf.OWNER_PASSWORD)
        assertThrows(EncryptedPdfException::class.java) { assembler.read(source) }
    }

    /** What is found depends on the library: this only prints it. */
    @Test
    fun aTruncatedFileDoesNotCrash() {
        val source = sample(SamplePdf.TRUNCATED)
        val result =
            try {
                "${assembler.read(source).size} pages"
            } catch (e: IOException) {
                e.toString()
            }
        println("TRUNCATED ${assembler.name}: $result")
        assertTrue(result.isNotEmpty())
    }

    /** Any other PDF: those of the folder given in `PDF_PROTO_IN`. */
    @Test
    fun theFilesOfTheFolderAreAssembled() {
        val files = System.getenv("PDF_PROTO_IN")?.let { File(it).listFiles() }.orEmpty().sorted()
        for (source in files.filter { it.extension == "pdf" }) {
            val start = System.nanoTime()
            val result =
                try {
                    val boxes = assembler.read(source)
                    val output = File(folder, "${source.nameWithoutExtension}_out.pdf")
                    assembler.assemble(mixedNotebook(mapOf(source to boxes)), output)
                    "${boxes.size} pages"
                } catch (e: IOException) {
                    e.toString()
                }
            val millis = (System.nanoTime() - start) / 1_000_000
            println("MEASURE ${assembler.name} ${source.name}: $result, $millis ms")
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{index}")
        fun assemblers() = pdfAssemblers(null)
    }
}

internal fun jpeg(pixels: IntArray): ByteArray {
    val image = BufferedImage(SCAN_WIDTH_PX, SCAN_HEIGHT_PX, BufferedImage.TYPE_INT_RGB)
    image.setRGB(0, 0, SCAN_WIDTH_PX, SCAN_HEIGHT_PX, pixels, 0, SCAN_WIDTH_PX)
    val out = ByteArrayOutputStream()
    check(ImageIO.write(image, "jpg", out))
    return out.toByteArray()
}
