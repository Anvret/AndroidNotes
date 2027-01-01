package com.anvret.androidnotes.ui.notebook

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.anvret.androidnotes.R

/** The menu of the image that was pressed, near the finger. To place like [PageMenu]. */
@Composable
internal fun ImageMenu(uiState: State<NotebookUiState>, viewModel: NotebookViewModel) {
    val openMenu by remember(uiState) { derivedStateOf { uiState.value.imageMenu } }
    val menu = openMenu ?: return
    MenuAt(menu.xPx, menu.yPx, onDismiss = viewModel::closeImageMenu) {
        MenuTitle(stringResource(R.string.image_menu_title))
        MenuItem(R.drawable.ic_crop, R.string.image_menu_crop, viewModel::cropImage)
        MenuItem(R.drawable.ic_lock, R.string.image_menu_lock, viewModel::lockImage)
        MenuItem(
            icon = R.drawable.ic_bring_forward,
            label = R.string.image_menu_forward,
            onClick = viewModel::bringImageForward,
            enabled = menu.canBringForward,
        )
        MenuItem(
            icon = R.drawable.ic_send_backward,
            label = R.string.image_menu_backward,
            onClick = viewModel::sendImageBackward,
            enabled = menu.canSendBackward,
        )
        HorizontalDivider()
        MenuItem(
            icon = R.drawable.ic_trash,
            label = R.string.image_menu_delete,
            onClick = viewModel::deleteImage,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
