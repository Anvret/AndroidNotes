package com.anvret.androidnotes.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.anvret.androidnotes.R

private val PreviewIcons =
    listOf(
        R.drawable.ic_home,
        R.drawable.ic_folder,
        R.drawable.ic_trash,
        R.drawable.ic_settings,
        R.drawable.ic_plus,
        R.drawable.ic_chevron_down,
        R.drawable.ic_chevron_right,
        R.drawable.ic_x,
        R.drawable.ic_check_circle,
        R.drawable.ic_pen,
        R.drawable.ic_highlighter,
        R.drawable.ic_eraser,
        R.drawable.ic_lasso,
        R.drawable.ic_ruler,
        R.drawable.ic_undo,
        R.drawable.ic_redo,
        R.drawable.ic_more,
        R.drawable.ic_grid,
        R.drawable.ic_duplicate,
        R.drawable.ic_share,
    )

@PreviewLightDark
@Composable
private fun ThemePreview() {
    AppTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(dimensionResource(R.dimen.spacing_16)),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
            ) {
                PreviewTexts()
                PreviewSwatches()
                PreviewIcons.chunked(size = 7).forEach { icons ->
                    PreviewRow {
                        icons.forEach { Icon(painterResource(it), contentDescription = null) }
                    }
                }
                PreviewRow {
                    Button(onClick = {}) { Text(stringResource(R.string.app_name)) }
                    OutlinedButton(onClick = {}) { Text(stringResource(R.string.app_name)) }
                }
            }
        }
    }
}

@Composable
private fun PreviewTexts() {
    val typography = MaterialTheme.typography
    val styles =
        listOf(
            typography.headlineLarge,
            typography.headlineMedium,
            typography.titleLarge,
            typography.titleMedium,
            typography.bodyLarge,
            typography.bodySmall,
        )
    styles.forEach { Text(stringResource(R.string.app_name), style = it) }
}

@Composable
private fun PreviewSwatches() {
    val scheme = MaterialTheme.colorScheme
    val colors = AppTheme.colors
    PreviewRow {
        Swatch(scheme.surface)
        Swatch(scheme.surfaceContainerHighest)
        Swatch(scheme.primary)
        Swatch(scheme.primaryContainer)
        Swatch(scheme.outline)
        Swatch(scheme.error)
    }
    PreviewRow {
        Swatch(colors.canvas)
        Swatch(colors.sidebar)
        Swatch(colors.editorBar)
        Swatch(colors.editorTab)
        Swatch(colors.paperCream)
        Swatch(colors.coverSlate)
        Swatch(colors.coverKraft)
        Swatch(colors.coverBand)
    }
}

@Composable
private fun PreviewRow(content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12))) {
        content()
    }
}

@Composable
private fun Swatch(color: Color) {
    Box(Modifier.size(dimensionResource(R.dimen.spacing_32)).background(color))
}
