package com.anvret.androidnotes.model

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** How light a white page is on a dark screen. Black would not stand out from what is behind it. */
private const val DARKEST = 0.08f

/** A dark color stays as readable as on white paper, up to this contrast ratio of WCAG 2. */
private const val ENOUGH_CONTRAST = 5f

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
     * The color to show for a real ARGB [color]: ink, paper, or lines. The only place that decides
     * it, for everything that shows a page. The alpha does not change.
     */
    fun shown(color: Int): Int = if (this == LIGHT) color else inverted(color)
}

/**
 * Moves the three channels together, which keeps the hue. White becomes [DARKEST]. A saturated blue
 * or red is dark to the eye at a medium lightness, so it is made lighter still.
 */
private fun inverted(color: Int): Int {
    val red = channel(color, 16)
    val green = channel(color, 8)
    val blue = channel(color, 0)
    val max = maxOf(red, green, blue)
    val min = minOf(red, green, blue)
    val lightness = (max + min) / 2
    val chroma = max - min

    /** A channel at the lightness [to]. Near black and white, there is less room for the hue. */
    fun moved(channel: Float, to: Float): Float {
        val room = 1 - abs(2 * to - 1)
        val scale = if (chroma > room) room / chroma else 1f
        return to + (channel - lightness) * scale
    }
    fun luminanceAt(to: Float) = luminance(moved(red, to), moved(green, to), moved(blue, to))

    val contrastOnPaper = contrast(1f, luminance(red, green, blue))
    val enough = minOf(contrastOnPaper, ENOUGH_CONTRAST)
    val page = luminance(DARKEST, DARKEST, DARKEST)
    var shown = DARKEST + (1 - DARKEST) * (1 - lightness)
    if (contrast(luminanceAt(shown), page) < enough) {
        var tooDark = shown
        shown = 1f
        repeat(SEARCH_STEPS) {
            val middle = (tooDark + shown) / 2
            if (contrast(luminanceAt(middle), page) < enough) tooDark = middle else shown = middle
        }
    }
    return (color and (0xFF shl 24)) or
        (level(moved(red, shown)) shl 16) or
        (level(moved(green, shown)) shl 8) or
        level(moved(blue, shown))
}

private fun channel(color: Int, shift: Int): Float = (color shr shift and 0xFF) / 255f

private fun level(channel: Float): Int = (channel * 255).roundToInt().coerceIn(0, 255)

/** The relative luminance of WCAG 2. */
private fun luminance(red: Float, green: Float, blue: Float): Float =
    0.2126f * linear(red) + 0.7152f * linear(green) + 0.0722f * linear(blue)

private fun linear(channel: Float): Float =
    if (channel <= 0.04045f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)

private fun contrast(lighter: Float, darker: Float): Float = (lighter + 0.05f) / (darker + 0.05f)
