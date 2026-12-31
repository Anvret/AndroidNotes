package com.anvret.androidnotes.prototype

import com.anvret.androidnotes.ink.BRUSH_VERSION
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

const val SCAN_WIDTH_PX = 1654
const val SCAN_HEIGHT_PX = 2339
const val SCAN_PAGES = 100
const val SAMPLE_URL = "https://example.org/androidnotes"

/** Turns ARGB pixels of [SCAN_WIDTH_PX] × [SCAN_HEIGHT_PX] into a JPEG. */
fun interface JpegEncoder {
    fun encode(pixels: IntArray): ByteArray
}

/** The PDF files of the prototype, all made here. [fileName] is also what the log calls them. */
enum class SamplePdf(val fileName: String) {
    /** 12 pages with text, web links, links to a page and to a name. */
    NORMAL("normal.pdf"),
    ROTATED("rotated.pdf"),
    /** Crop boxes away from the origin, with the 4 rotations. */
    CROPPED("cropped.pdf"),
    /** One unit = 2.5 points. */
    USER_UNIT("user_unit.pdf"),
    /** Like a scanned book: a JPEG of 200 dpi per page. */
    SCAN("scan_100.pdf"),
    /** Tens of thousands of small lines per page, as in a map or a plan. */
    DENSE("dense.pdf"),
    /** The table of objects is wrong, everything else is there. */
    DAMAGED("damaged.pdf"),
    /** The end is missing. */
    TRUNCATED("truncated.pdf"),
    /** Not a PDF. */
    GARBAGE("garbage.pdf"),
    /** The password is "secret". */
    USER_PASSWORD("user_password.pdf"),
    /** Opens freely, forbids changes. */
    OWNER_PASSWORD("owner_password.pdf");

    fun writeTo(folder: File, jpeg: JpegEncoder): File {
        val file = File(folder, fileName)
        val temporary = File(folder, "$fileName.tmp")
        temporary.outputStream().buffered().use { out ->
            when (this) {
                NORMAL -> normal(RawPdf()).writeTo(out)
                ROTATED -> rotated().writeTo(out)
                CROPPED -> cropped().writeTo(out)
                USER_UNIT -> userUnit().writeTo(out)
                SCAN -> scan(jpeg).writeTo(out)
                DENSE -> dense().writeTo(out)
                DAMAGED -> out.write(damaged(normal(RawPdf()).bytes()))
                TRUNCATED -> normal(RawPdf()).bytes().let { out.write(it, 0, it.size / 2) }
                GARBAGE -> out.write(Random(90).nextBytes(20_000))
                USER_PASSWORD -> normal(RawPdf(RawPdf.Protection("secret", "owner"))).writeTo(out)
                OWNER_PASSWORD -> normal(RawPdf(RawPdf.Protection("", "owner"))).writeTo(out)
            }
        }
        check(temporary.renameTo(file) || (file.delete() && temporary.renameTo(file)))
        return file
    }
}

/** The places marked with a cross on every sample page, circled by [sampleInk]. */
fun targets(size: PageSize): List<Pair<Float, Float>> =
    listOf(
        15f to 15f,
        size.widthMm - 15f to 15f,
        15f to size.heightMm - 15f,
        size.widthMm - 25f to size.heightMm - 15f,
        size.widthMm / 2 to size.heightMm / 2,
    )

/** The line of text that [sampleInk] highlights. */
private const val HIGHLIGHTED_Y_MM = 40f

/** Drawing operators in the millimeters of the page as shown. */
private class ShownContent(private val box: PdfPageBox) {
    private val out = StringBuilder("q ")
    private val toPage = box.mmToPage()

    init {
        with(toPage) { out.append("${n(a)} ${n(b)} ${n(c)} ${n(d)} ${n(e)} ${n(f)} cm\n") }
    }

    fun text(x: Float, y: Float, sizeMm: Float, text: String, font: String = "F1") {
        out.append("BT /$font ${n(sizeMm)} Tf 1 0 0 -1 ${n(x)} ${n(y)} Tm ($text) Tj ET\n")
    }

    fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
        out.append("${n(x1)} ${n(y1)} m ${n(x2)} ${n(y2)} l S\n")
    }

    fun operators(text: String) {
        out.append(text).append('\n')
    }

    fun linkRect(x: Float, y: Float, width: Float, height: Float): String {
        val x1 = toPage.x(x.toDouble(), y.toDouble())
        val y1 = toPage.y(x.toDouble(), y.toDouble())
        val x2 = toPage.x((x + width).toDouble(), (y + height).toDouble())
        val y2 = toPage.y((x + width).toDouble(), (y + height).toDouble())
        return "/Rect [${n(minOf(x1, x2))} ${n(minOf(y1, y2))} ${n(maxOf(x1, x2))} ${n(maxOf(y1, y2))}]"
    }

    /** Leaves the coordinates changed when [isUnbalanced], as some real files do. */
    fun finish(isUnbalanced: Boolean = false): String =
        if (isUnbalanced) "$out" else out.append("Q\n").toString()

    private fun n(value: Number) = String.format(Locale.ROOT, "%.4f", value.toDouble())
}

private fun ShownContent.page(size: PageSize, title: String) {
    operators("0 0 0 RG 0.2 w")
    for ((x, y) in targets(size)) {
        line(x - 3, y, x + 3, y)
        line(x, y - 3, x, y + 3)
    }
    text(22f, 25f, 6f, title, "F2")
    text(22f, HIGHLIGHTED_Y_MM, 4.2f, "This line is highlighted by the ink of the export.")
    var y = 60f
    var line = 1
    while (y < size.heightMm - 45) {
        text(22f, y, 3.5f, "Line $line: the quick brown fox jumps over the lazy dog, 0123456789.")
        y += 6
        line++
    }
    // Small print, to judge the sharpness at 400%.
    text(
        22f,
        size.heightMm - 38,
        1.8f,
        "Small print of 5 points: sphinx of black quartz, judge my vow.",
    )
    operators("0.05 w")
    repeat(20) { line(22f + it * 0.5f, size.heightMm - 34, 22f + it * 0.5f, size.heightMm - 30) }
}

private fun normal(pdf: RawPdf): RawPdf {
    val box = PdfPageBox.of(doubleArrayOf(0.0, 0.0, 595.276, 841.89), null, 0, 1.0)
    // Every page has 5 objects: three links, its content, itself.
    val pageNumbers = List(NORMAL_PAGES) { pdf.nextNumber + it * 5 + 4 }
    pdf.catalog = "/Names << /Dests << /Names [(chapter) [${pageNumbers[6]} 0 R /Fit]] >> >>"
    repeat(NORMAL_PAGES) { index ->
        val content = ShownContent(box)
        content.page(box.sizeMm, "Normal, page ${index + 1}")
        content.operators("0 0 0.8 rg")
        content.text(22f, 48f, 4f, "Web link")
        content.text(62f, 48f, 4f, "To page 3")
        content.text(102f, 48f, 4f, "To chapter \\(page 7\\)")
        fun link(x: Float, target: String) =
            pdf.addObject(
                "<< /Type /Annot /Subtype /Link /Border [0 0 1] " +
                    "${content.linkRect(x, 44f, 36f, 5f)} $target >>",
            )
        val links =
            listOf(
                link(22f, "/A << /S /URI /URI ($SAMPLE_URL) >>"),
                link(62f, "/Dest [${pageNumbers[2]} 0 R /XYZ 0 800 0]"),
                link(102f, "/A << /S /GoTo /D (chapter) >>"),
            )
        val number =
            pdf.addPage(
                "/MediaBox [0 0 595.276 841.89] /Annots [${links.joinToString(" ") { "$it 0 R" }}]",
                content.finish(),
            )
        check(number == pageNumbers[index])
    }
    return pdf
}

private const val NORMAL_PAGES = 12

private fun webLink(pdf: RawPdf, content: ShownContent): String {
    content.text(22f, 48f, 4f, "Web link")
    val link =
        pdf.addObject(
            "<< /Type /Annot /Subtype /Link /Border [0 0 1] ${content.linkRect(22f, 44f, 36f, 5f)} " +
                "/A << /S /URI /URI ($SAMPLE_URL) >> >>",
        )
    return "/Annots [$link 0 R]"
}

private fun rotated(): RawPdf {
    val pdf = RawPdf()
    // A negative rotation and more than a turn are legal too.
    for (rotation in listOf(0, 90, 180, 270, -90, 450)) {
        val box = PdfPageBox.of(doubleArrayOf(0.0, 0.0, 595.0, 842.0), null, rotation, 1.0)
        val content = ShownContent(box)
        content.page(box.sizeMm, "Rotated $rotation")
        val link = webLink(pdf, content)
        pdf.addPage("/MediaBox [0 0 595 842] /Rotate $rotation $link", content.finish())
    }
    // The coordinates are left changed at the end of the page.
    val box = PdfPageBox.of(doubleArrayOf(0.0, 0.0, 595.0, 842.0), null, 0, 1.0)
    val content = ShownContent(box)
    content.page(box.sizeMm, "Unbalanced")
    pdf.addPage("/MediaBox [0 0 595 842]", content.finish(isUnbalanced = true))
    return pdf
}

private fun cropped(): RawPdf {
    val pdf = RawPdf()
    val media = doubleArrayOf(-50.0, 100.0, 700.0, 1100.0)
    val crop = doubleArrayOf(40.0, 180.0, 600.5, 960.25)
    for (rotation in listOf(0, 90, 180, 270)) {
        val box = PdfPageBox.of(media, crop, rotation, 1.0)
        val content = ShownContent(box)
        content.page(box.sizeMm, "Cropped, rotated $rotation")
        val link = webLink(pdf, content)
        pdf.addPage(
            "/MediaBox [-50 100 700 1100] /CropBox [40 180 600.5 960.25] /Rotate $rotation $link",
            content.finish(),
        )
    }
    // Larger than the media box: only what both have is shown.
    val box = PdfPageBox.of(media, doubleArrayOf(-200.0, 180.0, 600.5, 2000.0), 0, 1.0)
    val content = ShownContent(box)
    content.page(box.sizeMm, "Crop larger than the page")
    val link = webLink(pdf, content)
    pdf.addPage(
        "/MediaBox [-50 100 700 1100] /CropBox [-200 180 600.5 2000] $link",
        content.finish(),
    )
    return pdf
}

private fun userUnit(): RawPdf {
    val pdf = RawPdf()
    val media = doubleArrayOf(0.0, 0.0, 400.0, 500.0)
    for (rotation in listOf(0, 90)) {
        val box = PdfPageBox.of(media, null, rotation, 2.5)
        val content = ShownContent(box)
        content.page(box.sizeMm, "User unit 2.5, rotated $rotation")
        val link = webLink(pdf, content)
        pdf.addPage(
            "/MediaBox [0 0 400 500] /UserUnit 2.5 /Rotate $rotation $link",
            content.finish(),
        )
    }
    return pdf
}

private fun scan(jpeg: JpegEncoder): RawPdf {
    val pdf = RawPdf()
    repeat(SCAN_PAGES) { index ->
        val image =
            pdf.addStream(
                "/Type /XObject /Subtype /Image /Width $SCAN_WIDTH_PX /Height $SCAN_HEIGHT_PX " +
                    "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode",
                compressed = false,
            ) {
                jpeg.encode(scanPixels(index))
            }
        pdf.addPage(
            "/MediaBox [0 0 595 842]",
            "q 595 0 0 842 0 0 cm /Im0 Do Q BT /F2 14 Tf 60 800 Td (Scan, page ${index + 1}) Tj ET",
            listOf(image),
        )
    }
    return pdf
}

/** Grainy paper with lines of dark marks, as large as letters. */
fun scanPixels(index: Int): IntArray {
    val random = Random(index)
    val pixels = IntArray(SCAN_WIDTH_PX * SCAN_HEIGHT_PX)
    var noise = random.nextInt() or 1
    for (i in pixels.indices) {
        noise = noise xor (noise shl 13)
        noise = noise xor (noise ushr 17)
        noise = noise xor (noise shl 5)
        val grain = noise and 7
        pixels[i] = argb(244 - grain, 240 - grain, 228 - grain)
    }
    var y = 200
    while (y < SCAN_HEIGHT_PX - 200) {
        var x = 160
        while (x < SCAN_WIDTH_PX - 160) {
            if (random.nextInt(6) != 0) letter(pixels, x, y, random)
            x += 18
        }
        y += 40
    }
    return pixels
}

private fun letter(pixels: IntArray, left: Int, top: Int, random: Random) {
    val turns = random.nextDouble(0.5, 1.2)
    for (step in 0 until 60) {
        val angle = step / 60.0 * 2 * PI * turns
        val x = (left + 7 + 6 * cos(angle)).roundToInt()
        val y = (top + 12 + 11 * sin(angle * 1.3)).roundToInt()
        for (dy in 0..2) for (dx in 0..2) pixels[(y + dy) * SCAN_WIDTH_PX + x + dx] =
            argb(40, 38, 45)
    }
}

private fun argb(red: Int, green: Int, blue: Int) =
    (0xFF shl 24) or (red shl 16) or (green shl 8) or blue

private fun dense(): RawPdf {
    val pdf = RawPdf()
    val box = PdfPageBox.of(doubleArrayOf(0.0, 0.0, 595.0, 842.0), null, 0, 1.0)
    repeat(5) { index ->
        val random = Random(index)
        val content = ShownContent(box)
        content.operators("0.1 w")
        repeat(40_000) {
            val x = random.nextFloat() * 200 + 5
            val y = random.nextFloat() * 285 + 5
            if (it % 1_000 == 0)
                content.operators("0.${random.nextInt(9)} 0.${random.nextInt(9)} 0.6 RG")
            content.line(x, y, x + random.nextFloat() * 6 - 3, y + random.nextFloat() * 6 - 3)
        }
        content.page(box.sizeMm, "Dense drawing, page ${index + 1}")
        pdf.addPage("/MediaBox [0 0 595 842]", content.finish())
    }
    return pdf
}

private fun damaged(bytes: ByteArray): ByteArray {
    val text = String(bytes, Charsets.ISO_8859_1)
    val start = text.lastIndexOf("startxref")
    return (text.substring(0, start) + "startxref\n12345\n%%EOF\n").toByteArray(Charsets.ISO_8859_1)
}

const val PEN_COLOR = 0xFFD02020.toInt()
const val HIGHLIGHTER_COLOR = 0xFFFFE000.toInt()

/**
 * Strokes of the app for a page of any size: a circle around each cross of [targets], a pen line
 * through the highlighted text, and the highlighter, which was drawn last but goes under the pen.
 */
fun sampleInk(size: PageSize): List<Stroke> {
    val strokes = ArrayList<Stroke>()
    var key: FractionalIndex? = null
    fun add(tool: StrokeTool, color: Int, widthMm: Float, points: List<Pair<Double, Double>>) {
        val next = FractionalIndex.between(key, null)
        key = next
        strokes +=
            Stroke(
                id = UUID.randomUUID(),
                deviceId = UUID(0, 0),
                createdAt = 0,
                updatedAt = 0,
                deletedAt = null,
                orderKey = next,
                tool = tool,
                brushVersion = BRUSH_VERSION,
                color = color,
                width = (widthMm * 1000).roundToInt(),
                points =
                    StrokePoints(
                        IntArray(points.size) { (points[it].first * 1000).roundToInt() },
                        IntArray(points.size) { (points[it].second * 1000).roundToInt() },
                        IntArray(points.size) { it * 4 },
                    ),
            )
    }
    for ((x, y) in targets(size)) {
        val circle = List(49) { x + 5 * cos(it * PI / 24) to y + 5 * sin(it * PI / 24) }
        add(StrokeTool.PEN, PEN_COLOR, 0.5f, circle)
    }
    val y = HIGHLIGHTED_Y_MM - 1.5
    val end = size.widthMm - 25.0
    add(
        StrokeTool.PEN,
        0xFF1040C0.toInt(),
        0.7f,
        List(60) { 20 + it * (end - 20) / 59 to y + sin(it * 0.8) },
    )
    add(StrokeTool.HIGHLIGHTER, HIGHLIGHTER_COLOR, 5f, List(60) { 20 + it * (end - 20) / 59 to y })
    return strokes.sortedWith(Stroke.DRAWING_ORDER)
}

/** Lines 8 mm apart, as in a lined page of the app. */
fun linedPaper(size: PageSize): List<InkShape> =
    List((size.heightMm / 8).toInt()) { index ->
        val y = (index + 1) * 8f
        InkShape(0xFFC8D4E0.toInt(), 0.2f) {
            moveTo(0f, y)
            lineTo(size.widthMm, y)
        }
    }

/** The page as shown, for the messages. */
fun PageSize.text(): String = String.format(Locale.FRENCH, "%.1f × %.1f mm", widthMm, heightMm)

/** Everything in one notebook: each source page inked, and handwritten pages in between. */
fun mixedNotebook(
    sources: Map<File, List<PdfPageBox>>,
    shapes: (Stroke) -> InkShape = Stroke::toLineShape,
): List<ExportedPage> = buildList {
    val a4 = PageSize(210f, 297f)
    fun paper() = PaperPage(a4) { linedPaper(a4) + sampleInk(a4).map(shapes) }
    add(paper())
    for ((source, boxes) in sources) {
        for ((index, box) in boxes.withIndex()) {
            add(PdfPage(source, index) { sampleInk(box.sizeMm).map(shapes) })
        }
        add(paper())
    }
    // The first page once more, without ink: the one with ink must not have changed it.
    sources.keys.firstOrNull()?.let { source -> add(PdfPage(source, 0) { emptyList() }) }
}
