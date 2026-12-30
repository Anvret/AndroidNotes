package com.anvret.androidnotes.model

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** How light a white page is on a dark screen. Black would not stand out from what is behind it. */
private const val DARKEST = 0.08f

/** A dark color stays as readable as on white paper, up to this contrast ratio of WCAG 2. */
private const val ENOUGH_CONTRAST = 5f

/**
 * How light every highlighter is on a dark page, before its transparency. Lighter, the ink of the
 * pen is hard to read on it; darker, it is lost on the paper.
 */
private const val HIGHLIGHTER_LUMINANCE = 0.08f

/** Enough to be exact to one of the 255 levels. */
private const val SEARCH_STEPS = 8

/**
 * How pages and their ink are shown. This is display only: what is stored, and what is exported, is
 * always the real color.
 */
enum class PageTheme {
    /** The real colors. */
    LIGHT,
    /** Inverted lightness: black shows as white, dark blue as light blue. */
    DARK;

    /**
     * The color to show for a real ARGB [color] of the paper, its lines, or the pen. With the one
     * below, the only place that decides it, for everything that shows a page. The alpha does not
     * change.
     */
    fun shown(color: Int): Int = if (this == LIGHT) color else inverted(color)

    /** The same for the ink of a [tool]. */
    fun shown(tool: StrokeTool, color: Int): Int =
        when {
            this == LIGHT -> color
            tool == StrokeTool.HIGHLIGHTER -> darkHighlighter(color)
            else -> inverted(color)
        }
}

/**
 * White becomes [DARKEST]. A saturated blue or red is dark to the eye at a medium lightness, so it
 * is made lighter still.
 */
private fun inverted(color: Int): Int {
    val real = RealColor(color)
    val shown = DARKEST + (1 - DARKEST) * (1 - real.lightness)
    val contrastOnPaper = (1 + 0.05f) / (real.luminanceAt(real.lightness) + 0.05f)
    val page = luminance(DARKEST, DARKEST, DARKEST)
    val enough = minOf(contrastOnPaper, ENOUGH_CONTRAST) * (page + 0.05f) - 0.05f
    return real.at(real.lightnessFor(enough, from = shown))
}

/**
 * Plain inversion would turn the pale colors of a highlighter into medium ones, too close to the
 * lightened ink of the pen. Only the hue is kept, as dark for all.
 */
private fun darkHighlighter(color: Int): Int {
    val real = RealColor(color)
    return real.at(real.lightnessFor(HIGHLIGHTER_LUMINANCE, from = 0f))
}

/** Its three channels move together, which changes the lightness and keeps the hue. */
private class RealColor(private val argb: Int) {
    private val red = channel(argb, 16)
    private val green = channel(argb, 8)
    private val blue = channel(argb, 0)
    private val max = maxOf(red, green, blue)
    private val min = minOf(red, green, blue)
    val lightness = (max + min) / 2

    /** A channel at the lightness [to]. Near black and white, there is less room for the hue. */
    private fun moved(channel: Float, to: Float): Float {
        val room = 1 - abs(2 * to - 1)
        val chroma = max - min
        val scale = if (chroma > room) room / chroma else 1f
        return to + (channel - lightness) * scale
    }

    fun luminanceAt(to: Float): Float = luminance(moved(red, to), moved(green, to), moved(blue, to))

    /** The smallest lightness, [from] this one, that gives this [luminance]. */
    fun lightnessFor(luminance: Float, from: Float): Float {
        if (luminanceAt(from) >= luminance) return from
        var tooDark = from
        var enough = 1f
        repeat(SEARCH_STEPS) {
            val middle = (tooDark + enough) / 2
            if (luminanceAt(middle) < luminance) tooDark = middle else enough = middle
        }
        return enough
    }

    fun at(to: Float): Int =
        (argb and (0xFF shl 24)) or
            (level(moved(red, to)) shl 16) or
            (level(moved(green, to)) shl 8) or
            level(moved(blue, to))
}

private fun channel(color: Int, shift: Int): Float = (color shr shift and 0xFF) / 255f

private fun level(channel: Float): Int = (channel * 255).roundToInt().coerceIn(0, 255)

/** The relative luminance of WCAG 2. */
private fun luminance(red: Float, green: Float, blue: Float): Float =
    0.2126f * linear(red) + 0.7152f * linear(green) + 0.0722f * linear(blue)

private fun linear(channel: Float): Float =
    if (channel <= 0.04045f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)
