package com.anvret.androidnotes.ui.library

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ui.theme.AppTheme

/** The offer to choose the folder of the automatic backup, once. See [BackupOfferViewModel]. */
@Composable
internal fun BackupOffer(viewModel: BackupOfferViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            viewModel.onPicked(uri?.toString())
        }
    if (!uiState.isShown) return
    BackupOfferDialog(
        folderFailed = uiState.folderFailed,
        onChoose = {
            viewModel.onChoose()
            try {
                picker.launch(null)
            } catch (_: ActivityNotFoundException) {
                // The settings say it when the user tries there.
                viewModel.onPicked(null)
            }
        },
        onLater = viewModel::onLater,
    )
}

@Composable
private fun BackupOfferDialog(folderFailed: Boolean, onChoose: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text(stringResource(R.string.auto_backup_offer_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
            ) {
                Text(stringResource(R.string.auto_backup_offer_message))
                if (folderFailed) {
                    Text(
                        stringResource(R.string.backup_folder_error),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onChoose) { Text(stringResource(R.string.backup_choose_folder)) }
        },
        dismissButton = {
            TextButton(onClick = onLater) {
                Text(stringResource(R.string.auto_backup_offer_later))
            }
        },
    )
}

@PreviewLightDark
@Composable
private fun BackupOfferPreview() {
    AppTheme { BackupOfferDialog(folderFailed = true, onChoose = {}, onLater = {}) }
}
