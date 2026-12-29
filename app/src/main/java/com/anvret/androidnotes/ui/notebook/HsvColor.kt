package com.anvret.androidnotes.ui.notebook

import java.io.Serializable
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DEGREES_PER_RADIAN = (180 / PI).toFloat()

/**
 * An opaque color as the color wheel shows it. Unlike an ARGB one, it keeps its hue when it becomes
 * gray or black. Serializable to survive a rotation.
 */
data class HsvColor(
    /** The angle on the wheel in degrees, clockwise from the right. */
    val hue: Float,
    /** The distance from the center of the wheel: 0 is gray, 1 is on the edge. */
    val saturation: Float,
    /** The lightness: 0 is black. */
    val value: Float,
) : Serializable {
    fun toArgb(): Int = (0xFF shl 24) or (channel(5) shl 16) or (channel(3) shl 8) or channel(1)

    /** One channel, from 0 to 255. [shift] is where its part of the wheel starts, in sixths. */
    private fun channel(shift: Int): Int {
        val k = (shift + hue / 60) % 6
        val distance = minOf(k, 4 - k, 1f).coerceAtLeast(0f)
        return (255 * value * (1 - saturation * distance)).roundToInt()
    }

    /**
     * The color at ([dx], [dy]) from the center of a wheel of this [radius], with the same [value].
     * Outside the wheel, it is the closest color of the edge.
     */
    fun pickedAt(dx: Float, dy: Float, radius: Float): HsvColor =
        copy(
            hue = (atan2(dy, dx) * DEGREES_PER_RADIAN).mod(360f),
            saturation = (hypot(dx, dy) / radius).coerceAtMost(1f),
        )

    /** Where the color is on a wheel of this [radius], to the right of its center. */
    fun wheelX(radius: Float): Float = radius * saturation * cos(hue / DEGREES_PER_RADIAN)

    /** Where the color is on a wheel of this [radius], below its center. */
    fun wheelY(radius: Float): Float = radius * saturation * sin(hue / DEGREES_PER_RADIAN)

    companion object {
        /** The alpha of [argb] is ignored. */
        fun of(argb: Int): HsvColor {
            val red = (argb shr 16 and 0xFF) / 255f
            val green = (argb shr 8 and 0xFF) / 255f
            val blue = (argb and 0xFF) / 255f
            val max = maxOf(red, green, blue)
            val range = max - minOf(red, green, blue)
            val sixth =
                when {
                    range == 0f -> 0f
                    max == red -> (green - blue) / range
                    max == green -> (blue - red) / range + 2
                    else -> (red - green) / range + 4
                }
            return HsvColor(
                hue = (60 * sixth).mod(360f),
                saturation = if (max == 0f) 0f else range / max,
                value = max,
            )
        }
    }
}
