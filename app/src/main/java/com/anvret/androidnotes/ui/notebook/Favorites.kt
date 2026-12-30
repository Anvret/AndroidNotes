package com.anvret.androidnotes.ui.notebook

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.BrushSettings
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.ui.theme.AppTheme

private const val SELECTED_ALPHA = 0.08f

/** The first [count] favorite widths of the brush. [onTap] gets the index and the width. */
@Composable
internal fun FavoriteWidths(
    tool: StrokeTool,
    brush: BrushSettings,
    count: Int,
    onTap: (Int, Int) -> Unit,
) {
    FavoriteRow {
        brush.favoriteWidths.take(count).forEachIndexed { index, width ->
            Favorite(
                label = stringResource(R.string.toolbar_favorite_width, width.toMm()),
                selected = width == brush.width,
                shape = MaterialTheme.shapes.small,
                onTap = { onTap(index, width) },
            ) {
                WidthMark(tool, width, MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/**
 * The first [count] favorite colors of the brush, as they show on the page. [onTap] gets the index
 * and the color.
 */
@Composable
internal fun FavoriteColors(
    tool: StrokeTool,
    brush: BrushSettings,
    count: Int,
    onTap: (Int, Int) -> Unit,
) {
    FavoriteRow {
        brush.favoriteColors.take(count).forEachIndexed { index, color ->
            Favorite(
                label = stringResource(R.string.toolbar_favorite_color, index + 1),
                selected = color == brush.color,
                shape = CircleShape,
                onTap = { onTap(index, color) },
                modifier = Modifier.size(dimensionResource(R.dimen.color_swatch_size)),
            ) {
                ColorSwatch(AppTheme.colors.pageTheme.shown(tool, color))
            }
        }
    }
}

/** A disc of this ARGB color. */
@Composable
internal fun ColorSwatch(color: Int) {
    Box(
        Modifier.size(dimensionResource(R.dimen.color_swatch_disc))
            .clip(CircleShape)
            .background(Color(color))
            .border(
                dimensionResource(R.dimen.border_width),
                MaterialTheme.colorScheme.outline,
                CircleShape,
            ),
    )
}

@Composable
private fun FavoriteRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_6)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

@Composable
private fun Favorite(
    label: String,
    selected: Boolean,
    shape: Shape,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = SELECTED_ALPHA)
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(if (selected) highlight else Color.Transparent)
                .selectable(selected, role = Role.RadioButton, onClick = onTap)
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
