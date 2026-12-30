package com.anvret.androidnotes.model

/** Paper sizes. Stored by [name], so an entry is never renamed. */
enum class PageFormat(private val shortSideMm: Float, private val longSideMm: Float) {
    A4(210f, 297f),
    A5(148f, 210f),
    LETTER(215.9f, 279.4f);

    fun size(orientation: PageOrientation): PageSize =
        when (orientation) {
            PageOrientation.PORTRAIT -> PageSize(shortSideMm, longSideMm)
            PageOrientation.LANDSCAPE -> PageSize(longSideMm, shortSideMm)
        }
}

/** Stored by [name], so an entry is never renamed. */
enum class PageOrientation {
    PORTRAIT,
    LANDSCAPE,
}

/** The paper template under the ink. Stored by [name], so an entry is never renamed. */
enum class PageBackground {
    BLANK,
    LINED,
    GRID,
    DOTTED,
}

/** The size of a page in page units (millimeters). */
data class PageSize(val widthMm: Float, val heightMm: Float)
