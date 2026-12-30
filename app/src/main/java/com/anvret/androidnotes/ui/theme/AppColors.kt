package com.anvret.androidnotes.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.anvret.androidnotes.model.PageTheme

/**
 * The Figma colors that have no Material role. Read them with `AppTheme.colors`.
 *
 * Paper and covers are real colors, the same in both modes. [pageTheme] says how to show the paper
 * and the ink.
 */
@Immutable
data class AppColors(
    /** Behind the pages of a notebook. */
    val canvas: Color,
    val sidebar: Color,
    /** Top strip of the editor, behind the tabs. */
    val editorBar: Color,
    /** Active tab and toolbar of the editor. */
    val editorTab: Color,
    /** Text and icons on [editorBar] and [editorTab]. */
    val onEditor: Color,
    val pageTheme: PageTheme,
    val paperCream: Color = Color(0xFFFAF7EC),
    val coverSlate: Color = Color(0xFF373B45),
    val coverKraft: Color = Color(0xFFB39E82),
    val coverBand: Color = Color(0xFF8BC34A),
)

internal val LocalAppColors =
    staticCompositionLocalOf<AppColors> { error("AppColors are only available inside AppTheme") }

// Light: the variables of the Figma collection "AndroidNotes / Couleurs".
private val LightApp = Color(0xFFF5F4F1)
private val LightSurface = Color(0xFFFFFFFF)
private val LightSidebar = Color(0xFFF0EFEC)
private val LightCanvas = Color(0xFFE8E7E4)
private val LightOverlay = Color(0xFF1C1B1F)
private val LightText = Color(0xFF1C1B1F)
private val LightTextSecondary = Color(0xFF6B6A70)
private val LightOnPrimary = Color(0xFFFFFFFF)
private val LightAccent = Color(0xFF3F51B5)
private val LightAccentContainer = Color(0xFFDDE3F8)
private val LightEditorBar = Color(0xFF2F3F73)
private val LightEditorTab = Color(0xFF3E5190)
private val LightBorder = Color(0xFFDDDCD8)
private val LightDanger = Color(0xFFD93025)

// Dark: Figma has none. The owner chose these five.
private val DarkApp = Color(0xFF141218)
private val DarkSurface = Color(0xFF1F1E23)
private val DarkSidebar = Color(0xFF1A191D)
private val DarkText = Color(0xFFE6E1E5)
private val DarkAccent = Color(0xFFB8C3FF)

// Dark: derived from the five above.
private val DarkCanvas = Color(0xFF0F0E12)
private val DarkOverlay = Color(0xFF000000)
private val DarkSurfaceRaised = Color(0xFF2A292F)
private val DarkSurfaceHighest = Color(0xFF36353B)
private val DarkTextSecondary = Color(0xFFA9A6AE)
private val DarkOnPrimary = Color(0xFF1B2559)
private val DarkAccentContainer = Color(0xFF343E6B)
private val DarkEditorBar = Color(0xFF1E2747)
private val DarkEditorTab = Color(0xFF2E3A66)
private val DarkBorder = Color(0xFF3C3B41)
private val DarkDanger = Color(0xFFF2B8B5)
private val DarkOnDanger = Color(0xFF601410)

// The error containers keep their Material defaults: Figma has no color for them.
private val LightColors =
    lightColorScheme(
        primary = LightAccent,
        onPrimary = LightOnPrimary,
        primaryContainer = LightAccentContainer,
        onPrimaryContainer = LightText,
        inversePrimary = DarkAccent,
        secondary = LightAccent,
        onSecondary = LightOnPrimary,
        secondaryContainer = LightAccentContainer,
        onSecondaryContainer = LightText,
        tertiary = LightAccent,
        onTertiary = LightOnPrimary,
        tertiaryContainer = LightAccentContainer,
        onTertiaryContainer = LightText,
        background = LightApp,
        onBackground = LightText,
        surface = LightSurface,
        onSurface = LightText,
        surfaceVariant = LightSidebar,
        onSurfaceVariant = LightTextSecondary,
        surfaceTint = LightAccent,
        inverseSurface = LightOverlay,
        inverseOnSurface = LightOnPrimary,
        error = LightDanger,
        onError = LightOnPrimary,
        outline = LightBorder,
        outlineVariant = LightBorder,
        scrim = LightOverlay,
        surfaceBright = LightSurface,
        surfaceDim = LightCanvas,
        surfaceContainerLowest = LightSurface,
        surfaceContainerLow = LightSurface,
        surfaceContainer = LightSurface,
        surfaceContainerHigh = LightSurface,
        surfaceContainerHighest = LightSidebar,
    )

private val DarkColors =
    darkColorScheme(
        primary = DarkAccent,
        onPrimary = DarkOnPrimary,
        primaryContainer = DarkAccentContainer,
        onPrimaryContainer = DarkText,
        inversePrimary = LightAccent,
        secondary = DarkAccent,
        onSecondary = DarkOnPrimary,
        secondaryContainer = DarkAccentContainer,
        onSecondaryContainer = DarkText,
        tertiary = DarkAccent,
        onTertiary = DarkOnPrimary,
        tertiaryContainer = DarkAccentContainer,
        onTertiaryContainer = DarkText,
        background = DarkApp,
        onBackground = DarkText,
        surface = DarkSurface,
        onSurface = DarkText,
        surfaceVariant = DarkSurfaceRaised,
        onSurfaceVariant = DarkTextSecondary,
        surfaceTint = DarkAccent,
        inverseSurface = DarkText,
        inverseOnSurface = DarkApp,
        error = DarkDanger,
        onError = DarkOnDanger,
        outline = DarkBorder,
        outlineVariant = DarkBorder,
        scrim = DarkOverlay,
        surfaceBright = DarkSurfaceHighest,
        surfaceDim = DarkApp,
        surfaceContainerLowest = DarkApp,
        surfaceContainerLow = DarkSurface,
        // Shadows barely show in dark mode: menus and dialogs stand out by being lighter.
        surfaceContainer = DarkSurfaceRaised,
        surfaceContainerHigh = DarkSurfaceRaised,
        surfaceContainerHighest = DarkSurfaceHighest,
    )

private val LightAppColors =
    AppColors(
        canvas = LightCanvas,
        sidebar = LightSidebar,
        editorBar = LightEditorBar,
        editorTab = LightEditorTab,
        onEditor = LightOnPrimary,
        pageTheme = PageTheme.LIGHT,
    )

private val DarkAppColors =
    AppColors(
        canvas = DarkCanvas,
        sidebar = DarkSidebar,
        editorBar = DarkEditorBar,
        editorTab = DarkEditorTab,
        onEditor = DarkText,
        pageTheme = PageTheme.DARK,
    )

/** The color scheme for the given mode. The wallpaper colors are not used, on purpose. */
internal fun colorSchemeFor(dark: Boolean): ColorScheme = if (dark) DarkColors else LightColors

internal fun appColorsFor(dark: Boolean): AppColors = if (dark) DarkAppColors else LightAppColors
