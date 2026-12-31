package com.anvret.androidnotes.ui.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.ui.label
import com.anvret.androidnotes.ui.theme.AppTheme
import com.anvret.androidnotes.ui.theme.shownPaper
import com.anvret.androidnotes.ui.theme.shownPattern

@Composable
internal fun BackgroundPicker(
    selected: PageBackground,
    pageSize: PageSize,
    onSelect: (PageBackground) -> Unit,
) {
    Row(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_20)),
    ) {
        PageBackground.entries.forEach { background ->
            BackgroundOption(
                background = background,
                pageSize = pageSize,
                selected = background == selected,
                onSelect = { onSelect(background) },
            )
        }
    }
}

@Composable
private fun BackgroundOption(
    background: PageBackground,
    pageSize: PageSize,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier =
            Modifier.clip(MaterialTheme.shapes.small)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_8)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier =
                Modifier.size(
                    dimensionResource(R.dimen.paper_preview_width),
                    dimensionResource(R.dimen.paper_preview_height),
                ),
            contentAlignment = Alignment.Center,
        ) {
            PaperPreview(background, pageSize, selected)
        }
        Text(
            text = stringResource(background.label),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) scheme.primary else scheme.onSurfaceVariant,
        )
    }
}

/** A sketch of the paper, in the proportions of [pageSize]. */
@Composable
private fun PaperPreview(background: PageBackground, pageSize: PageSize, selected: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(dimensionResource(R.dimen.radius_page))
    val lineColor = AppTheme.colors.shownPattern
    val spacing = dimensionResource(R.dimen.paper_preview_line_spacing)
    val dotRadius = dimensionResource(R.dimen.paper_preview_dot_radius)
    val borderWidth =
        dimensionResource(if (selected) R.dimen.border_width_selected else R.dimen.border_width)
    Canvas(
        Modifier.aspectRatio(pageSize.widthMm / pageSize.heightMm)
            .clip(shape)
            .background(AppTheme.colors.shownPaper)
            .border(borderWidth, if (selected) scheme.primary else scheme.outline, shape),
    ) {
        val step = spacing.toPx()
        val columns = (1..(size.width / step).toInt()).map { it * step }
        val rows = (1..(size.height / step).toInt()).map { it * step }
        if (background == PageBackground.LINED || background == PageBackground.GRID) {
            rows.forEach { drawLine(lineColor, Offset(0f, it), Offset(size.width, it)) }
        }
        if (background == PageBackground.GRID) {
            columns.forEach { drawLine(lineColor, Offset(it, 0f), Offset(it, size.height)) }
        }
        if (background == PageBackground.DOTTED) {
            rows.forEach { y ->
                columns.forEach { x -> drawCircle(lineColor, dotRadius.toPx(), Offset(x, y)) }
            }
        }
    }
}
