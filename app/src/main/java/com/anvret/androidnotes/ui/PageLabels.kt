package com.anvret.androidnotes.ui

import androidx.annotation.StringRes
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation

@get:StringRes
val PageFormat.label: Int
    get() =
        when (this) {
            PageFormat.A4 -> R.string.format_a4
            PageFormat.A5 -> R.string.format_a5
            PageFormat.LETTER -> R.string.format_letter
            PageFormat.CUSTOM -> R.string.format_custom
        }

@get:StringRes
val PageOrientation.label: Int
    get() =
        when (this) {
            PageOrientation.PORTRAIT -> R.string.orientation_portrait
            PageOrientation.LANDSCAPE -> R.string.orientation_landscape
        }

@get:StringRes
val PageBackground.label: Int
    get() =
        when (this) {
            PageBackground.BLANK -> R.string.background_blank
            PageBackground.LINED -> R.string.background_lined
            PageBackground.GRID -> R.string.background_grid
            PageBackground.DOTTED -> R.string.background_dotted
        }
