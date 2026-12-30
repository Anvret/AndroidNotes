package com.anvret.androidnotes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.dimensionResource
import com.anvret.androidnotes.R

/**
 * Material 3 theme of the app. The theme setting reaches it through the configuration: see
 * `AndroidNotesApp.followThemeSetting`.
 */
@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppColors provides appColorsFor(darkTheme)) {
        MaterialTheme(
            colorScheme = colorSchemeFor(darkTheme),
            shapes = appShapes(),
            typography = AppTypography,
            content = content,
        )
    }
}

/** What the theme adds to [MaterialTheme]. */
object AppTheme {
    val colors: AppColors
        @Composable @ReadOnlyComposable get() = LocalAppColors.current
}

@Composable
@ReadOnlyComposable
private fun appShapes(): Shapes {
    val item = RoundedCornerShape(dimensionResource(R.dimen.radius_item))
    return Shapes(
        extraSmall = item,
        small = item,
        medium = RoundedCornerShape(dimensionResource(R.dimen.radius_menu)),
        large = RoundedCornerShape(dimensionResource(R.dimen.radius_panel)),
        extraLarge = RoundedCornerShape(dimensionResource(R.dimen.radius_dialog)),
    )
}
