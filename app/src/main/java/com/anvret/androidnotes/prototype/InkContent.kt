package com.anvret.androidnotes.prototype

import com.anvret.androidnotes.ink.MICROMETERS_PER_MM
import com.anvret.androidnotes.ink.drawnColor
import com.anvret.androidnotes.ink.stayInPlace
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToLong

/** One stroke as a path, in millimeters from the top left corner of the page as shown. */
class InkShape(
    /** ARGB. */
    val color: Int,
    /** Null: the path is an outline to fill. */
    val lineWidthMm: Float?,
    /** Gives the path to its receiver. */
    val path: InkPathSink.() -> Unit,
)

/** Receives a path in millimeters. */
interface InkPathSink {
    fun moveTo(x: Float, y: Float)

    fun lineTo(x: Float, y: Float)

    fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float)

    fun close()
}

/** The stroke as a line of constant width. The outline of ink needs Android: `InkOutline.kt`. */
fun Stroke.toLineShape(): InkShape {
    val x = { index: Int -> points.x(index) / MICROMETERS_PER_MM }
    val y = { index: Int -> points.y(index) / MICROMETERS_PER_MM }
    return InkShape(drawnColor(tool, color), width / MICROMETERS_PER_MM) {
        moveTo(x(0), y(0))
        // A dot: a line without length and with round ends is a disc for a PDF viewer.
        if (points.stayInPlace()) lineTo(x(0), y(0))
        else for (index in 1 until points.size) lineTo(x(index), y(index))
    }
}

/**
 * The drawing operators of the ink of one page. Knows nothing of the library that puts them in the
 * file: this one only needs [bytes] and the transparencies of [alphas], as `ExtGState` resources
 * named by [alphaName].
 */
class InkContent(shapes: List<InkShape>, size: PageSize, toPage: PdfMatrix) {
    val alphas: Set<Int> = shapes.mapTo(sortedSetOf()) { it.color ushr 24 }
    val bytes: ByteArray

    init {
        val out = OperatorWriter()
        out.op("q")
        with(toPage) { out.numbers(a, b, c, d, e, f).op("cm") }
        // Ink stays on the page as shown, even where the crop box hides something.
        out.numbers(0.0, 0.0, size.widthMm.toDouble(), size.heightMm.toDouble())
            .op("re W n 1 J 1 j")
        for (shape in shapes) {
            val isLine = shape.lineWidthMm != null
            out.name(alphaName(shape.color ushr 24)).op("gs")
            out.color(shape.color).op(if (isLine) "RG" else "rg")
            shape.lineWidthMm?.let { out.numbers(it.toDouble()).op("w") }
            shape.path(out)
            out.op(if (isLine) "S" else "f")
        }
        out.op("Q")
        bytes = out.bytes()
    }

    companion object {
        /** Not a name that a PDF is likely to use already. */
        fun alphaName(alpha: Int) = "ANotesA$alpha"
    }
}

private class OperatorWriter : InkPathSink {
    private val out = ByteArrayOutputStream()

    fun op(operators: String): OperatorWriter {
        for (char in operators) out.write(char.code)
        out.write('\n'.code)
        return this
    }

    fun name(name: String): OperatorWriter {
        out.write('/'.code)
        for (char in name) out.write(char.code)
        out.write(' '.code)
        return this
    }

    fun color(argb: Int): OperatorWriter =
        numbers(
            (argb shr 16 and 0xFF) / 255.0,
            (argb shr 8 and 0xFF) / 255.0,
            (argb and 0xFF) / 255.0,
        )

    fun numbers(vararg values: Double): OperatorWriter {
        values.forEach(::number)
        return this
    }

    /** 4 decimals: a tenth of a micrometer. No exponent and no locale, which PDF does not know. */
    private fun number(value: Double) {
        val scaled = (abs(value) * 10_000).roundToLong()
        if (value < 0 && scaled != 0L) out.write('-'.code)
        for (char in (scaled / 10_000).toString()) out.write(char.code)
        var rest = (scaled % 10_000).toInt()
        if (rest != 0) {
            out.write('.'.code)
            var place = 1_000
            while (rest != 0) {
                out.write('0'.code + rest / place)
                rest %= place
                place /= 10
            }
        }
        out.write(' '.code)
    }

    private fun point(x: Float, y: Float) {
        number(x.toDouble())
        number(y.toDouble())
    }

    override fun moveTo(x: Float, y: Float) {
        point(x, y)
        op("m")
    }

    override fun lineTo(x: Float, y: Float) {
        point(x, y)
        op("l")
    }

    override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
        point(x1, y1)
        point(x2, y2)
        point(x, y)
        op("c")
    }

    override fun close() {
        op("h")
    }

    fun bytes(): ByteArray = out.toByteArray()
}
