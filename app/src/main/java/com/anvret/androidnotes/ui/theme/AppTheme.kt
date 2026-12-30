package com.anvret.androidnotes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightColors = lightColorScheme()
private val DarkColors = darkColorScheme()

/** Material 3 theme of the app. It follows the system's light or dark mode. */
@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colorSchemeFor(darkTheme), content = content)
}

/** The color scheme for the given mode. The wallpaper colors are not used, on purpose. */
internal fun colorSchemeFor(dark: Boolean): ColorScheme = if (dark) DarkColors else LightColors
