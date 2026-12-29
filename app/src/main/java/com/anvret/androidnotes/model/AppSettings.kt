package com.anvret.androidnotes.model

/** The choices of the settings screen. The default values are those of a new installation. */
data class AppSettings(
    /** How many favorite colors, and how many favorite widths, each tool has. */
    val favoriteCount: Int = 4,
    val showRulerButton: Boolean = false,
    val stylusButtonMode: StylusButtonMode = StylusButtonMode.HOLD,
    val scribbleToErase: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** What the creation dialog of a notebook starts from. */
    val defaultFormat: PageFormat = PageFormat.A4,
    val defaultOrientation: PageOrientation = PageOrientation.PORTRAIT,
    val defaultBackground: PageBackground = PageBackground.BLANK,
) {
    companion object {
        /** The allowed values of [favoriteCount]. */
        val FAVORITE_COUNTS = 2..6
    }
}

/** Stored by [name], so an entry is never renamed. */
enum class ThemeMode {
    LIGHT,
    DARK,
    SYSTEM,
}

/** How the stylus buttons work. Stored by [name], so an entry is never renamed. */
enum class StylusButtonMode {
    /** The tool is active while the button is held. */
    HOLD,
    /** A press activates the tool for one action. */
    PRESS,
}
