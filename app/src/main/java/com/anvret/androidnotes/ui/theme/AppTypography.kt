package com.anvret.androidnotes.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Roboto is Android's sans serif font. The mockups use its natural line height and spacing. */
private fun roboto(size: TextUnit, weight: FontWeight = FontWeight.Normal) =
    TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = weight,
        fontSize = size,
        letterSpacing = 0.sp,
    )

/** The text sizes of the mockups. The display styles, unused there, keep their defaults. */
internal val AppTypography =
    Typography(
        // Title of a library screen.
        headlineLarge = roboto(40.sp, FontWeight.Bold),
        // App name in the sidebar.
        headlineMedium = roboto(28.sp, FontWeight.SemiBold),
        // Title of a dialog or of an empty screen.
        headlineSmall = roboto(22.sp, FontWeight.Medium),
        titleLarge = roboto(22.sp, FontWeight.Medium),
        // Section title, selected sidebar item.
        titleMedium = roboto(18.sp, FontWeight.Medium),
        // Small section title.
        titleSmall = roboto(15.sp, FontWeight.Medium),
        // Menu item, text field.
        bodyLarge = roboto(16.sp),
        // Chip, tool option.
        bodyMedium = roboto(15.sp),
        // Date under a notebook.
        bodySmall = roboto(13.sp),
        // Button, tab.
        labelLarge = roboto(16.sp, FontWeight.Medium),
        // Page counter, caption.
        labelMedium = roboto(14.sp),
        labelSmall = roboto(13.sp),
    )

// Mockup styles that no Material role holds.
private val SidebarItem = roboto(18.sp)
private val NotebookTitle = roboto(17.sp)
private val ProminentButton = roboto(17.sp, FontWeight.Medium)
private val MenuSection = roboto(14.sp, FontWeight.Medium)

/** A sidebar item that is not selected. The selected one uses `titleMedium`. */
val Typography.sidebarItem: TextStyle
    get() = SidebarItem

/** The title under a notebook cover. */
val Typography.notebookTitle: TextStyle
    get() = NotebookTitle

/** The main button of a screen ("Nouveau"). */
val Typography.prominentButton: TextStyle
    get() = ProminentButton

/** The header of a group of menu items. */
val Typography.menuSection: TextStyle
    get() = MenuSection
