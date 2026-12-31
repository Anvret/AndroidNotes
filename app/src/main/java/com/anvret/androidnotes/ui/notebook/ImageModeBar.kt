package com.anvret.androidnotes.ui.notebook

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import com.anvret.androidnotes.R

/** "Back" leaves what is being done to the images, before the notebook. */
@Composable
internal fun CloseImageMode(uiState: State<NotebookUiState>, viewModel: NotebookViewModel) {
    val mode by remember(uiState) { derivedStateOf { uiState.value.imageMode } }
    BackHandler(enabled = mode != null, onBack = viewModel::closeImageMode)
}

/** Says what the fingers do to the images, and ends it. Shows nothing without an [ImageMode]. */
@Composable
internal fun ImageModeBar(
    uiState: State<NotebookUiState>,
    placement: PanelPlacement,
    viewModel: NotebookViewModel,
) {
    val shownMode by remember(uiState) { derivedStateOf { uiState.value.imageMode } }
    val mode = shownMode ?: return
    FloatingPanel(
        shape = RoundedCornerShape(dimensionResource(R.dimen.radius_dialog)),
        modifier = Modifier.coversCanvas(placement),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = dimensionResource(R.dimen.spacing_16)),
            horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (mode) {
                ImageMode.CROP -> {
                    ModeText(stringResource(R.string.image_crop_title))
                    ModeButton(R.string.image_crop_whole, viewModel::cropToWholeImage)
                    ModeButton(R.string.action_cancel, viewModel::closeImageMode)
                    ModeButton(R.string.action_confirm, viewModel::confirmImageCrop)
                }
                ImageMode.UNLOCK -> {
                    ModeText(stringResource(R.string.image_unlock_title))
                    ModeButton(R.string.image_unlock_end, viewModel::closeImageMode)
                }
            }
        }
    }
}

@Composable
private fun ModeText(text: String) =
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
private fun ModeButton(@StringRes label: Int, onClick: () -> Unit) =
    TextButton(onClick = onClick) { Text(stringResource(label)) }
