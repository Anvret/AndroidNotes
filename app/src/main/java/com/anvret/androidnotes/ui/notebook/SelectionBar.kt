package com.anvret.androidnotes.ui.notebook

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import com.anvret.androidnotes.R

/**
 * What can be done with the selected strokes and images, next to them. To place over the canvas, in
 * the same area. [placement] moves it without recomposition.
 */
@Composable
internal fun SelectionBar(
    uiState: State<NotebookUiState>,
    placement: SelectionBarPlacement,
    viewModel: NotebookViewModel,
) {
    val isShown by remember(uiState) { derivedStateOf { uiState.value.hasSelection } }
    val canRecolor by remember(uiState) { derivedStateOf { uiState.value.canRecolorSelection } }
    if (!isShown) return
    DisposableEffect(placement) { onDispose { placement.remove() } }
    var isChoosingColor by rememberSaveable { mutableStateOf(false) }
    FloatingPanel(MaterialTheme.shapes.large, Modifier.placedBy(placement)) {
        Row(Modifier.padding(dimensionResource(R.dimen.spacing_6))) {
            BarButton(R.drawable.ic_copy, R.string.selection_copy, viewModel::copySelection)
            // Images have no color.
            if (canRecolor) {
                BarButton(
                    icon = R.drawable.ic_palette,
                    label = R.string.selection_color,
                    onClick = { isChoosingColor = true },
                )
            }
            BarButton(
                icon = R.drawable.ic_trash,
                label = R.string.selection_delete,
                onClick = viewModel::deleteSelection,
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
    val color = viewModel.selectionColor
    if (isChoosingColor && color != null) {
        SelectionColorDialog(
            initialColor = color,
            tools = viewModel.selectionTools,
            onConfirm = viewModel::recolorSelection,
            onDismiss = { isChoosingColor = false },
        )
    }
}

@Composable
private fun BarButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    Box(
        modifier =
            Modifier.size(
                    dimensionResource(R.dimen.tool_button_width),
                    dimensionResource(R.dimen.tool_button_height),
                )
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = stringResource(label), tint = tint)
    }
}

@Composable
private fun Modifier.placedBy(placement: SelectionBarPlacement): Modifier {
    val marginDp = dimensionResource(R.dimen.spacing_12)
    return fillMaxSize().layout { measurable, constraints ->
        val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val place =
                placement.place(
                    area = IntSize(constraints.maxWidth, constraints.maxHeight),
                    bar = IntSize(bar.width, bar.height),
                    margin = marginDp.roundToPx(),
                )
            // Nowhere while the selection moves, or is not on screen.
            if (place != null) bar.placeWithLayer(place)
        }
    }
}
