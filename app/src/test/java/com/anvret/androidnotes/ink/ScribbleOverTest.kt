package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HANDS = 600

/**
 * What a zigzag is drawn on: ink to erase, or a shape to fill. Computed strokes, like those of
 * [ScribbleDetectorTest]. A few hands may be wrong.
 */
class ScribbleOverTest {
    /** The last stroke, and those already on the page that it touches. */
    private class Drawing(val last: StrokePoints, val others: List<Stroke>) {
        val erases: Boolean
            get() = findScribble(last)?.isOver(others) == true
    }

    /** Names, and how to draw them. The passes go along x. */
    private val scribbles =
        mapOf<String, (Random) -> Drawing>(
            "over a word" to
                { r ->
                    Drawing(over(r, 8, 25.0, 0.7), listOf(pen(cursive(r, 3.0))))
                },
            "over separate letters" to { r -> Drawing(over(r, 9, 22.0, 0.6), letters(r)) },
            "over one letter" to
                { r ->
                    Drawing(over(r, 9, 9.0, 0.55), listOf(pen(letter(r, 3.0, 0.0))))
                },
            "over a highlight" to
                { r ->
                    val line = lines(r, -20.0 to 0.0, 20.0 to 0.3)
                    val ink = stroke(line, 5_000, StrokeTool.HIGHLIGHTER)
                    Drawing(over(r, 9, 20.0, 0.6), listOf(ink))
                },
            "across a line" to
                { r ->
                    Drawing(over(r, 9, 12.0, 0.6), listOf(pen(lines(r, 1.0 to -30.0, 0.0 to 30.0))))
                },
            "across a word" to
                { r ->
                    // Up and down, along the word.
                    val word = cursive(r, 3.0).turned(PI / 2)
                    Drawing(over(r, 14, 11.0, 1.1), listOf(pen(word)))
                },
            "slanted" to
                { r ->
                    val word = cursive(r, 4.0).turned(r.nextDouble(-0.6, 0.6))
                    Drawing(over(r, 9, 20.0, 0.8), listOf(pen(word)))
                },
            "curved" to
                { r ->
                    Drawing(over(r, 9, 25.0, 0.7, curve = 0.15), listOf(pen(cursive(r, 3.0))))
                },
            "irregular" to
                { r ->
                    val passes = r.nextInt(8, 14)
                    Drawing(
                        over(r, passes, 20.0, 0.6, unevenness = 0.16),
                        listOf(pen(cursive(r, 3.0))),
                    )
                },
            "two back-and-forths over a word" to
                { r ->
                    Drawing(over(r, 4, 22.0, 0.8), listOf(pen(cursive(r, 3.0))))
                },
            "two back-and-forths over letters" to
                { r ->
                    Drawing(over(r, 4, 22.0, 0.8), letters(r))
                },
            "loose, up and down along a word" to
                { r ->
                    val word = cursive(r, 3.0).turned(PI / 2)
                    Drawing(over(r, 6, 12.0, 3.0), listOf(pen(word)))
                },
            "very loose, along separate letters" to
                { r ->
                    // Half of the passes are between two letters.
                    val word = letters(r).map { pen(it.points.turned(PI / 2)) }
                    Drawing(over(r, 12, 12.0, 1.7), word)
                },
            "loose, over one letter" to
                { r ->
                    Drawing(over(r, 6, 12.0, 1.6), listOf(pen(letter(r, 4.0, 0.0))))
                },
            "with a hesitation" to
                { r ->
                    // The third pass goes back 2.5 mm only.
                    val ends = listOf(-10.0, 10.0, -10.0, 2.0, -0.5, 10.0, -10.0, 10.0, -10.0)
                    val corners = ends.mapIndexed { i, x ->
                        x + r.nextDouble(-1.0, 1.0) to i * 0.9 - 3.6
                    }
                    Drawing(through(r, corners, 90, 0.0), listOf(pen(cursive(r, 3.0))))
                },
            "in place" to
                { r ->
                    Drawing(over(r, 6, 22.0, 0.05), listOf(pen(cursive(r, 3.0))))
                },
        )

    private val ordinaryInk =
        mapOf<String, (Random) -> Drawing>(
            "shaded square" to
                { r ->
                    val advance = r.nextDouble(0.7, 1.2)
                    val outline =
                        lines(r, -5.0 to -5.0, 5.0 to -5.0, 5.0 to 5.0, -5.0 to 5.0, -5.0 to -5.0)
                    Drawing(over(r, (9.4 / advance).toInt(), 9.4, advance), listOf(pen(outline)))
                },
            "filled circle" to
                { r ->
                    val radius = r.nextDouble(4.0, 6.0)
                    val outline =
                        draw(900, r) { t ->
                            radius * cos(2 * PI * t) to radius * sin(2 * PI * t)
                        }
                    Drawing(filledCircle(r, radius), listOf(pen(outline)))
                },
            "filled bar" to
                { r ->
                    val outline =
                        lines(
                            r,
                            -15.0 to -1.5,
                            15.0 to -1.5,
                            15.0 to 1.5,
                            -15.0 to 1.5,
                            -15.0 to -1.5,
                        )
                    Drawing(over(r, 8, 29.0, 0.37), listOf(pen(outline)))
                },
            "grass" to
                { r ->
                    val length = r.nextDouble(6.0, 10.0)
                    val x = length / 2 - 0.3
                    val ground = lines(r, x to -30.0, x to 30.0)
                    Drawing(over(r, 14, length, 1.0), listOf(pen(ground)))
                },
            // A line made thicker over the tail of a "p" does erase: a scribble may be in place.
            "circled word" to
                { r ->
                    val loops =
                        draw(5 * 300, r) { t ->
                            20 * cos(10 * PI * t) to 3.2 * sin(10 * PI * t) + 0.6 * t
                        }
                    Drawing(loops, listOf(pen(cursive(r, 2.5))))
                },
            "spring on a wall" to
                { r ->
                    val height = r.nextDouble(6.0, 12.0)
                    val wall = lines(r, height / 2 to -20.0, height / 2 to 20.0)
                    val wire = lines(r, 0.0 to -20.0, 0.0 to -6 * height * 0.11)
                    Drawing(over(r, 12, height, height * 0.11), listOf(pen(wall), pen(wire)))
                },
            "second layer of shading" to
                { r ->
                    Drawing(over(r, 14, 10.0, 0.7), listOf(pen(over(r, 14, 10.0, 0.7))))
                },
            "word after a word" to
                { r ->
                    val word = cursive(r, r.nextDouble(3.0, 7.0))
                    Drawing(word, lettersAfter(r, word))
                },
            "word under the tails of a line" to
                { r ->
                    val height = r.nextDouble(3.0, 7.0)
                    // They come down to the middle of the word.
                    val tails =
                        List(4) {
                            val x = -8.0 + 5 * it
                            pen(lines(r, x to -height * 2, x + 0.3 to 0.0))
                        }
                    Drawing(cursive(r, height), tails)
                },
            "slanted vvv" to { r -> slanted(r, 0.0).let { Drawing(it, lettersAfter(r, it)) } },
            "slanted uuu" to { r -> slanted(r, 0.12).let { Drawing(it, lettersAfter(r, it)) } },
        )

    @Test
    fun `a scribble over ink erases it`() {
        val rates = scribbles.mapValues { rate(it.value) }
        assertTrue("$rates", rates.values.all { it >= 0.97 })
    }

    @Test
    fun `filling a shape, or writing beside other ink, erases nothing`() {
        val rates = ordinaryInk.mapValues { rate(it.value) }
        assertTrue("$rates", rates.values.all { it <= 0.01 })
    }

    /** The share of the drawings that erase. */
    private fun rate(draw: (Random) -> Drawing) =
        (0 until HANDS).count { draw(Random(it)).erases } / HANDS.toDouble()

    // The strokes, around the middle of the page

    /** [passes] along x, and [advance] between them along y. */
    private fun over(
        random: Random,
        passes: Int,
        length: Double,
        advance: Double,
        curve: Double = 0.03,
        unevenness: Double = 0.05,
    ): StrokePoints {
        // Curved passes are over the middle too.
        var y = -advance * passes / 2 - length * curve * 0.8
        val corners =
            List(passes + 1) {
                val side = if (it % 2 == 0) -length / 2 else length / 2
                if (it > 0) y += advance * random.nextDouble(0.6, 1.4)
                side + length * random.nextDouble(-unevenness, unevenness) to y
            }
        return through(random, corners, random.nextInt(110, 190), length * curve)
    }

    private fun filledCircle(random: Random, radius: Double): StrokePoints {
        val advance = random.nextDouble(0.7, 1.0)
        val corners = mutableListOf<Pair<Double, Double>>()
        var y = -radius + 0.5
        while (y < radius - 0.4) {
            val half = sqrt(radius * radius - y * y) * random.nextDouble(0.88, 1.0)
            corners += (if (corners.size % 2 == 0) -half else half) to y
            y += advance * random.nextDouble(0.7, 1.3)
        }
        return through(random, corners, random.nextInt(110, 190), 0.0)
    }

    /** Large letters in one stroke, slanted by 20 to 40 degrees, beside others. */
    private fun slanted(random: Random, joinShare: Double): StrokePoints {
        val height = random.nextDouble(5.0, 9.0)
        val slant = tan(Math.toRadians(random.nextDouble(20.0, 40.0)))
        val corners =
            List(15) {
                val y = if (it % 2 == 0) -height / 2 else height / 2
                val x = height * 0.175 * (it + random.nextDouble(-0.1, 0.1) + joinShare * (it % 2))
                x - y * slant to y
            }
        return through(random, corners, 110, 0.0)
    }

    /** One stroke, along x. */
    private fun cursive(random: Random, height: Double): StrokePoints {
        var x = -10.0
        val corners = mutableListOf(x to height / 2)
        while (x < 10) {
            x += height * random.nextDouble(0.3, 0.5)
            corners += x to -height * random.nextDouble(0.4, 0.8)
            x += height * random.nextDouble(-0.1, 0.3)
            corners += x to height / 2
        }
        return through(random, corners, 100, 0.0)
    }

    private fun letters(random: Random, atX: Double = -8.0): List<Stroke> =
        List(5) { pen(letter(random, 3.0, atX + 4 * it)) }

    /** After a stroke, against its last leg. */
    private fun lettersAfter(random: Random, stroke: StrokePoints): List<Stroke> {
        val right =
            (0 until stroke.size).filter { abs(stroke.y(it)) < 1_500 }.maxOf { stroke.x(it) }
        return letters(random, right / 1_000.0 + 0.8)
    }

    /** Round, like "o", "e" or "a". */
    private fun letter(random: Random, height: Double, atX: Double): StrokePoints {
        val turns = random.nextDouble(1.0, 1.4)
        return draw(300, random) { t ->
            val angle = 2 * PI * turns * t
            atX + height * 0.4 * cos(angle) to height / 2 * sin(angle)
        }
    }

    private fun lines(random: Random, vararg corners: Pair<Double, Double>) =
        through(random, corners.toList(), 200, 0.0)

    /** Slower at the corners, like a hand. Each line is curved by [bulge]. */
    private fun through(
        random: Random,
        corners: List<Pair<Double, Double>>,
        passMs: Int,
        bulge: Double,
    ) =
        draw((corners.size - 1) * passMs, random) { t ->
            val place = t * (corners.size - 1)
            val index = place.toInt().coerceAtMost(corners.size - 2)
            val share = place - index
            val eased = (1 - cos(PI * share)) / 2
            val (fromX, fromY) = corners[index]
            val (toX, toY) = corners[index + 1]
            fromX + (toX - fromX) * eased to fromY + (toY - fromY) * eased + bulge * sin(PI * share)
        }

    private fun draw(
        durationMs: Int,
        random: Random,
        place: (Double) -> Pair<Double, Double>,
    ): StrokePoints {
        val size = durationMs / 4 + 1
        val places = List(size) { place(it / (size - 1).toDouble()) }
        fun point(value: Double) = ((value + random.nextDouble(-0.05, 0.05)) * 1_000).roundToInt()
        return StrokePoints(
            IntArray(size) { point(places[it].first) },
            IntArray(size) { point(places[it].second) },
            IntArray(size) { it * 4 },
        )
    }

    private fun StrokePoints.moved(xMm: Double, yMm: Double) =
        StrokePoints(
            IntArray(size) { x(it) + (xMm * 1_000).toInt() },
            IntArray(size) { y(it) + (yMm * 1_000).toInt() },
            IntArray(size) { t(it) },
        )

    private fun StrokePoints.turned(angle: Double) =
        StrokePoints(
            IntArray(size) { (x(it) * cos(angle) - y(it) * sin(angle)).roundToInt() },
            IntArray(size) { (x(it) * sin(angle) + y(it) * cos(angle)).roundToInt() },
            IntArray(size) { t(it) },
        )

    private fun pen(points: StrokePoints) = stroke(points, 500, StrokeTool.PEN)

    private fun stroke(points: StrokePoints, width: Int, tool: StrokeTool) =
        Stroke(
            id = UUID.randomUUID(),
            deviceId = TEST_DEVICE_ID,
            createdAt = 0,
            updatedAt = 0,
            deletedAt = null,
            orderKey = FractionalIndex.between(null, null),
            tool = tool,
            brushVersion = 1,
            color = 0,
            width = width,
            points = points,
        )
}
