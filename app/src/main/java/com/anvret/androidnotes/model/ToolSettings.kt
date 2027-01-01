package com.anvret.androidnotes.model

import kotlin.math.roundToInt

/** The settings of every tool, kept between sessions. The default values are those of the owner. */
data class ToolSettings(
    val pen: BrushSettings = BrushSettings.defaultFor(StrokeTool.PEN),
    val highlighter: BrushSettings = BrushSettings.defaultFor(StrokeTool.HIGHLIGHTER),
    val eraser: EraserSettings = EraserSettings(),
    val lassoMode: LassoMode = LassoMode.TOUCHED,
    /** Whether resizing a selection also changes the widths of its strokes. */
    val lassoScalesWidths: Boolean = true,
    /** Whether the lasso also selects images, those that are not locked. */
    val lassoSelectsImages: Boolean = true,
) {
    fun brush(tool: StrokeTool): BrushSettings =
        when (tool) {
            StrokeTool.PEN -> pen
            StrokeTool.HIGHLIGHTER -> highlighter
        }

    /** The same settings, with the result of [transform] as the brush of [tool]. */
    fun withBrush(tool: StrokeTool, transform: (BrushSettings) -> BrushSettings): ToolSettings =
        when (tool) {
            StrokeTool.PEN -> copy(pen = transform(pen))
            StrokeTool.HIGHLIGHTER -> copy(highlighter = transform(highlighter))
        }
}

/**
 * What a tool draws with, and its favorites. Colors are opaque ARGB: the transparency of the
 * highlighter is apart, in [opacity], the same for all its colors. Widths are in micrometers.
 *
 * There are always as many favorites as the largest number the settings allow, even when fewer are
 * shown, so that a smaller number loses none.
 */
data class BrushSettings(
    /** Maybe not a favorite: the options of the tool can choose any color. */
    val color: Int,
    /** Maybe not a favorite either. */
    val width: Int,
    val favoriteColors: List<Int>,
    val favoriteWidths: List<Int>,
    /**
     * Saved in every new stroke. From 0 to [Stroke.MAX_OPACITY], or null for the pen, which is
     * always opaque.
     */
    val opacity: Int? = null,
) {
    /** Replaces a favorite, and draws with it. */
    fun withFavoriteColor(index: Int, color: Int): BrushSettings =
        copy(color = color, favoriteColors = favoriteColors.with(index, color))

    /** Replaces a favorite, and draws with it. */
    fun withFavoriteWidth(index: Int, width: Int): BrushSettings =
        copy(width = width, favoriteWidths = favoriteWidths.with(index, width))

    private fun List<Int>.with(index: Int, value: Int) = mapIndexed { i, old ->
        if (i == index) value else old
    }

    companion object {
        private val PEN_COLORS =
            listOf(0xFF1C1B1F, 0xFF1F4EA3, 0xFFE53935, 0xFF7CB342, 0xFFFB8C00, 0xFF8E24AA)
        private val PEN_WIDTHS = listOf(300, 500, 800, 1_200, 2_000, 3_000)
        private val HIGHLIGHTER_COLORS =
            listOf(0xFFF4EB6A, 0xFF7DF57A, 0xFFF7A6D8, 0xFF74F0F5, 0xFFFFC46B, 0xFFC9A7F5)
        private val HIGHLIGHTER_WIDTHS = listOf(3_000, 5_000, 8_000, 12_000, 16_000, 20_000)

        fun defaultFor(tool: StrokeTool): BrushSettings =
            when (tool) {
                StrokeTool.PEN -> of(PEN_COLORS, PEN_WIDTHS)
                StrokeTool.HIGHLIGHTER ->
                    of(HIGHLIGHTER_COLORS, HIGHLIGHTER_WIDTHS)
                        .copy(opacity = opacityOf(DEFAULT_OPACITY_PERCENT))
            }

        /** The widths the user can choose. */
        fun widthRange(tool: StrokeTool): IntRange =
            when (tool) {
                StrokeTool.PEN -> 100..5_000
                StrokeTool.HIGHLIGHTER -> 1_000..25_000
            }

        /**
         * The opacities of the highlighter the user can choose, in percent. Lighter, it is lost on
         * the paper; stronger, it hides the pen until it is dry.
         */
        val OPACITY_PERCENTS = 30..80

        /** That of the strokes without an opacity. */
        private const val DEFAULT_OPACITY_PERCENT = 50

        /** The opacity of a stroke for a percentage. */
        fun opacityOf(percent: Int): Int = (percent * Stroke.MAX_OPACITY / 100f).roundToInt()

        /** The nearest percentage: [opacityOf] gives the same opacity back from a whole one. */
        fun percentOf(opacity: Int): Int = (opacity * 100f / Stroke.MAX_OPACITY).roundToInt()

        private fun of(colors: List<Long>, widths: List<Int>) =
            BrushSettings(
                color = colors.first().toInt(),
                width = widths.first(),
                favoriteColors = colors.map { it.toInt() },
                favoriteWidths = widths,
            )
    }
}

data class EraserSettings(
    /** The diameter on the page, in micrometers. */
    val size: Int = 5_000,
    val highlighterOnly: Boolean = false,
) {
    companion object {
        /** The allowed values of [size]. */
        val SIZES = 1_000..20_000
    }
}

/** Which strokes a lasso selects. Stored by [name], so an entry is never renamed. */
enum class LassoMode {
    /** Those it touches. */
    TOUCHED,
    /** Those entirely inside it. */
    ENCLOSED,
}
