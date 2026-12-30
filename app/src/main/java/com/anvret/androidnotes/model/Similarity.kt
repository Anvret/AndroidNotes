package com.anvret.androidnotes.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A change of place, size and direction that keeps the proportions. It works in the unit of the
 * points it is given. Mutable, so that following the stylus does not allocate.
 *
 * A point goes to (a x - b y + [x], b x + a y + [y]). As y goes down, a turn is clockwise.
 */
class Similarity(a: Double = 1.0, b: Double = 0.0, x: Double = 0.0, y: Double = 0.0) {
    /** The size times the cosine of the turn. */
    var a = a
        private set

    /** The size times the sine of the turn. */
    var b = b
        private set

    var x = x
        private set

    var y = y
        private set

    /** Neither the size nor the direction changes. */
    val isMove: Boolean
        get() = a == 1.0 && b == 0.0

    val isIdentity: Boolean
        get() = isMove && x == 0.0 && y == 0.0

    val scale: Double
        get() = hypot(a, b)

    val radians: Double
        get() = atan2(b, a)

    fun mapX(x: Double, y: Double): Double = a * x - b * y + this.x

    fun mapY(x: Double, y: Double): Double = b * x + a * y + this.y

    fun set(other: Similarity) = set(other.a, other.b, other.x, other.y)

    fun setMove(x: Double, y: Double) = set(1.0, 0.0, x, y)

    /** Multiplies the size. The point at ([centerX], [centerY]) stays there. */
    fun setScale(scale: Double, centerX: Double, centerY: Double) =
        setAround(scale, 0.0, centerX, centerY)

    /** Turns around ([centerX], [centerY]). Quarter turns are exact. */
    fun setTurn(degrees: Double, centerX: Double, centerY: Double) {
        when (val turn = degrees.mod(360.0)) {
            0.0 -> setAround(1.0, 0.0, centerX, centerY)
            90.0 -> setAround(0.0, 1.0, centerX, centerY)
            180.0 -> setAround(-1.0, 0.0, centerX, centerY)
            270.0 -> setAround(0.0, -1.0, centerX, centerY)
            else -> {
                val radians = turn * PI / 180
                setAround(cos(radians), sin(radians), centerX, centerY)
            }
        }
    }

    /** Does [first], then [second]. */
    fun setBoth(first: Similarity, second: Similarity) =
        set(
            second.a * first.a - second.b * first.b,
            second.b * first.a + second.a * first.b,
            second.mapX(first.x, first.y),
            second.mapY(first.x, first.y),
        )

    /** Goes this much further. */
    fun moveBy(dx: Double, dy: Double) = set(a, b, x + dx, y + dy)

    /** Does this one, then [next]. */
    fun then(next: Similarity) = Similarity().also { it.setBoth(this, next) }

    fun inverse(): Similarity {
        val square = a * a + b * b
        val inverseA = a / square
        val inverseB = -b / square
        return Similarity(
            inverseA,
            inverseB,
            -(inverseA * x - inverseB * y),
            -(inverseB * x + inverseA * y),
        )
    }

    /**
     * The same change for other coordinates of the same points: [unit] times larger, with the
     * origin at ([originX], [originY]).
     */
    fun inUnits(unit: Double, originX: Double, originY: Double) =
        Similarity(
            a,
            b,
            originX - (a * originX - b * originY) + unit * x,
            originY - (b * originX + a * originY) + unit * y,
        )

    fun isSameAs(other: Similarity): Boolean =
        a == other.a && b == other.b && x == other.x && y == other.y

    private fun setAround(a: Double, b: Double, centerX: Double, centerY: Double) =
        set(a, b, centerX - (a * centerX - b * centerY), centerY - (b * centerX + a * centerY))

    private fun set(a: Double, b: Double, x: Double, y: Double) {
        this.a = a
        this.b = b
        this.x = x
        this.y = y
    }
}
