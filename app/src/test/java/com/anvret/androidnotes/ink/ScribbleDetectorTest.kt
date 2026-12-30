package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokePoints
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Between two measures of the screen. */
private const val SAMPLE_MS = 4

/**
 * No stroke recorded on the tablet exists yet: these are computed, with the speed, the irregularity
 * and the tremor of a hand. Each shape is tried in every direction, with several hands.
 */
class ScribbleDetectorTest {
    @Test
    fun `a zigzag over a word is a scribble`() {
        assertScribble("wide") { zigzag(it, passes = 8, length = 25.0, advance = 0.7) }
        assertScribble("long") { zigzag(it, passes = 16, length = 40.0, advance = 1.0) }
        assertScribble("small") { zigzag(it, passes = 9, length = 7.5, advance = 0.5, passMs = 90) }
        assertScribble("across") { zigzag(it, passes = 14, length = 11.0, advance = 1.1) }
        assertScribble("slow") {
            zigzag(it, passes = 8, length = 20.0, advance = 0.8, passMs = 190)
        }
    }

    @Test
    fun `a scribble that stays in place, with round ends, is one too`() =
        assertScribble("flat loops") { random ->
            draw(9 * 120, random) { t ->
                val angle = t * 9 * PI
                Mm(11 * cos(angle), 0.9 * sin(angle) + 3 * t)
            }
        }

    @Test
    fun `a zigzag of 2 or 3 back-and-forths crosses out a word`() {
        for (passes in 1..6) {
            assertInk("$passes") { zigzag(it, passes, length = 25.0, advance = 0.8) }
        }
    }

    @Test
    fun `large letters written in one stroke are not scribbles`() {
        for (height in listOf(2.0, 3.0, 5.0, 8.0, 12.0)) {
            assertInk("www $height") { zigzag(it, 16, height, advance = height * 0.27, 100) }
            assertInk("mmm $height") { mmm(it, height) }
            assertInk("eee $height") { loops(it, 8, height, width = 0.6, advance = 0.6) }
            assertInk("lll $height") { loops(it, 8, height, width = 0.25, advance = 0.3) }
        }
    }

    @Test
    fun `words are not scribbles`() =
        assertInk("word", hands = 2_000) { random ->
            word(random, letterHeight = random.nextDouble(1.5, 5.0))
        }

    @Test
    fun `lines, underlines and circles are not scribbles`() {
        assertInk("line") { zigzag(it, 1, length = 150.0, advance = 1.0, passMs = 900) }
        assertInk("zigzag") { zigzag(it, 30, length = 3.0, advance = 1.5, passMs = 80) }
        assertInk("large zigzag") { zigzag(it, 14, length = 7.0, advance = 2.5) }
        assertInk("line made thicker") { zigzag(it, 8, length = 40.0, advance = 0.03) }
        assertInk("circles") { loops(it, 8, height = 15.0, width = 1.0, advance = 0.02) }
        assertInk("spiral") { random ->
            draw(3_000, random) { t ->
                Mm(15 * t * cos(t * 12 * PI), 15 * t * sin(t * 12 * PI))
            }
        }
    }

    @Test
    fun `hatching is not a scribble when it is wide, slow or long`() {
        assertInk("wide") { zigzag(it, 12, length = 12.0, advance = 3.0) }
        assertInk("slow") { zigzag(it, 16, length = 10.0, advance = 0.8, passMs = 320) }
        assertInk("long") { zigzag(it, 40, length = 10.0, advance = 0.5, passMs = 90) }
    }

    @Test
    fun `a signature is not a scribble`() =
        assertInk("signature", hands = 1_000) { random ->
            val waves =
                List(6) {
                    Triple(random.nextDouble(2.0, 9.0), it + 1.5, random.nextDouble(2 * PI))
                }
            draw(1_600, random) { t ->
                fun sum(part: List<Triple<Double, Double, Double>>) =
                    part.sumOf { (size, rate, phase) ->
                        size * sin(2 * PI * rate * t + phase)
                    }
                Mm(45 * t + sum(waves.take(3)), sum(waves.drop(3)))
            }
        }

    @Test
    fun `a word followed by a scribble without lifting the pen keeps its ink`() =
        assertInk("both") { random ->
            val word = word(random, letterHeight = 3.0, letters = 24)
            val scribble = zigzag(random, 7, length = 12.0, advance = 0.6)
            StrokePoints(
                IntArray(word.size) { word.x(it) } + IntArray(scribble.size) { scribble.x(it) },
                IntArray(word.size) { word.y(it) } + IntArray(scribble.size) { scribble.y(it) },
                IntArray(word.size) { word.t(it) } +
                    IntArray(scribble.size) { scribble.t(it) + word.t(word.size - 1) },
            )
        }

    @Test
    fun `a stroke without a shape is ink`() {
        fun same(size: Int) = StrokePoints(IntArray(size) { 9 }, IntArray(size), IntArray(size))
        for (size in listOf(0, 1, 2, 500)) assertFalse(findScribble(same(size)) != null)
        val far = StrokePoints(intArrayOf(0, 200_000), intArrayOf(0, 0), intArrayOf(0, 0))
        assertFalse(findScribble(far) != null)
    }

    // The strokes

    private class Mm(val x: Double, val y: Double)

    /** Passes along x, that advance along y. */
    private fun zigzag(
        random: Random,
        passes: Int,
        length: Double,
        advance: Double,
        passMs: Int = 120,
    ): StrokePoints {
        var y = 0.0
        val corners =
            List(passes + 1) {
                val side = if (it % 2 == 0) -length / 2 else length / 2
                y += advance * random.nextDouble(0.6, 1.4)
                Mm(side + length * random.nextDouble(-0.08, 0.08), y)
            }
        return through(corners, passMs, random, bulge = length * random.nextDouble(-0.04, 0.04))
    }

    /** Down, up along the same way, then an arch. */
    private fun mmm(random: Random, height: Double): StrokePoints {
        var x = 0.0
        val corners = mutableListOf(Mm(x, 0.0))
        repeat(9) {
            corners += Mm(x + height * random.nextDouble(-0.03, 0.03), height)
            corners += Mm(x + height * 0.05, 0.1 * height)
            x += height * random.nextDouble(0.35, 0.5)
        }
        return through(corners, 100, random, bulge = 0.0)
    }

    /** [width] and [advance] of each loop, compared with its height. */
    private fun loops(
        random: Random,
        count: Int,
        height: Double,
        width: Double,
        advance: Double,
    ) =
        draw(count * 220, random) { t ->
            val angle = 2 * PI * count * t
            Mm(
                height * (width / 2 * sin(angle) + advance * count * t),
                height / 2 * cos(angle),
            )
        }

    /** Handwriting goes up and down along the line: legs, loops and ascenders in any order. */
    private fun word(random: Random, letterHeight: Double, letters: Int = 10): StrokePoints {
        var x = 0.0
        val corners = mutableListOf(Mm(0.0, 0.0))
        repeat(letters) {
            val top = if (random.nextInt(4) == 0) 2.2 else random.nextDouble(0.8, 1.1)
            x += letterHeight * random.nextDouble(0.25, 0.6)
            corners += Mm(x, -letterHeight * top)
            x += letterHeight * random.nextDouble(-0.2, 0.4)
            val bottom = if (random.nextInt(8) == 0) 1.2 else random.nextDouble(-0.1, 0.1)
            corners += Mm(x, letterHeight * bottom)
        }
        return through(corners, 100, random, letterHeight * random.nextDouble(-0.2, 0.2))
    }

    /** Slower at the corners, like a hand. Each line is curved by [bulge]. */
    private fun through(corners: List<Mm>, passMs: Int, random: Random, bulge: Double) =
        draw((corners.size - 1) * passMs, random) { t ->
            val place = t * (corners.size - 1)
            val index = place.toInt().coerceAtMost(corners.size - 2)
            val share = place - index
            val eased = (1 - cos(PI * share)) / 2
            val from = corners[index]
            val to = corners[index + 1]
            val side = bulge * sin(PI * share)
            val isAlongX = abs(to.x - from.x) > abs(to.y - from.y)
            // Across the line, it moves at a constant speed: this rounds the corners.
            Mm(
                from.x +
                    (to.x - from.x) * (if (isAlongX) eased else share) +
                    if (isAlongX) 0.0 else side,
                from.y +
                    (to.y - from.y) * (if (isAlongX) share else eased) +
                    if (isAlongX) side else 0.0,
            )
        }

    /** The place at each moment, from 0 to 1, with a tremor and the errors of the screen. */
    private fun draw(durationMs: Int, random: Random, place: (Double) -> Mm): StrokePoints {
        val size = durationMs / SAMPLE_MS + 1
        val phases = List(2) { random.nextDouble(2 * PI) }
        fun point(index: Int, value: Double, phase: Double): Int {
            val tremor = 0.08 * sin(2 * PI * 9 * index * SAMPLE_MS / 1_000 + phase)
            return ((value + tremor + random.nextDouble(-0.03, 0.03)) * 1_000).roundToInt()
        }
        val places = List(size) { place(it / (size - 1).toDouble()) }
        return StrokePoints(
            IntArray(size) { point(it, places[it].x, phases[0]) },
            IntArray(size) { point(it, places[it].y, phases[1]) },
            IntArray(size) { it * SAMPLE_MS },
        )
    }

    // The checks

    private fun assertScribble(name: String, stroke: (Random) -> StrokePoints) =
        forEachHand(name, 240, stroke) { message, points ->
            assertTrue(message, (findScribble(points) != null))
        }

    private fun assertInk(name: String, hands: Int = 240, stroke: (Random) -> StrokePoints) =
        forEachHand(name, hands, stroke) { message, points ->
            assertFalse(message, (findScribble(points) != null))
        }

    private fun forEachHand(
        name: String,
        hands: Int,
        stroke: (Random) -> StrokePoints,
        check: (String, StrokePoints) -> Unit,
    ) {
        for (hand in 0 until hands) {
            val points = stroke(Random(hand)).rotated(degrees = hand * 15)
            check("$name, hand $hand: ${measureScribble(points)}", points)
        }
    }

    private fun StrokePoints.rotated(degrees: Int): StrokePoints {
        val cos = cos(Math.toRadians(degrees.toDouble()))
        val sin = sin(Math.toRadians(degrees.toDouble()))
        return StrokePoints(
            IntArray(size) { (x(it) * cos - y(it) * sin).roundToInt() + 100_000 },
            IntArray(size) { (x(it) * sin + y(it) * cos).roundToInt() + 100_000 },
            IntArray(size) { t(it) },
        )
    }
}
