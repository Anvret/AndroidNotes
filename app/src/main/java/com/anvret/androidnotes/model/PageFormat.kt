package com.anvret.androidnotes.model

/** Paper sizes. Stored by [name], so an entry is never renamed. */
enum class PageFormat(private val portraitSize: PageSize?) {
    A4(PageSize(210f, 297f)),
    A5(PageSize(148f, 210f)),
    LETTER(PageSize(215.9f, 279.4f)),
    /** The size of an imported page. Only [Page.size] knows it. */
    CUSTOM(null);

    /** Fails for [CUSTOM]. */
    fun size(orientation: PageOrientation): PageSize {
        val size = requireNotNull(portraitSize) { "$this has no size of its own" }
        return when (orientation) {
            PageOrientation.PORTRAIT -> size
            PageOrientation.LANDSCAPE -> PageSize(size.heightMm, size.widthMm)
        }
    }

    companion object {
        /** The formats the user can choose. */
        val PRESETS: List<PageFormat> = entries - CUSTOM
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
