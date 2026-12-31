package com.anvret.androidnotes.ui.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import com.anvret.androidnotes.R
import com.anvret.androidnotes.export.PDF_MIME_TYPE

/**
 * Shows an export over the screen, then says where the PDF is and offers to share it.
 *
 * @param onClose cancels the export, or ends it once its result is read
 */
@Composable
internal fun PdfExportDialog(uiState: PdfExportUiState?, onClose: () -> Unit) {
    when (uiState) {
        null -> {}
        is PdfExportUiState.Running -> ProgressDialog(uiState, onClose)
        is PdfExportUiState.Saved -> SavedDialog(uiState, onClose)
        is PdfExportUiState.Failed ->
            AlertDialog(
                onDismissRequest = onClose,
                title = { Text(stringResource(R.string.export_title)) },
                text = { Text(message(uiState)) },
                confirmButton = {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
                },
            )
    }
}

@Composable
private fun SavedDialog(saved: PdfExportUiState.Saved, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.export_title)) },
        text = {
            val missing = saved.missingImages
            Text(
                if (missing == 0) stringResource(R.string.export_saved)
                else pluralStringResource(R.plurals.export_saved_without_images, missing, missing),
            )
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    context.sharePdf(saved.uri.toUri())
                    onClose()
                },
            ) {
                Text(stringResource(R.string.export_share))
            }
        },
    )
}

@Composable
private fun ProgressDialog(progress: PdfExportUiState.Running, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        // A stray tap must not cancel a long export. The back button does.
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.export_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
            ) {
                if (progress.pageCount == 0) {
                    val text =
                        if (progress.isWriting) R.string.export_writing
                        else R.string.export_preparing
                    Text(stringResource(text))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Text(
                        stringResource(
                            R.string.export_progress,
                            progress.donePages,
                            progress.pageCount,
                        ),
                    )
                    LinearProgressIndicator(
                        progress = { progress.donePages / progress.pageCount.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun message(failure: PdfExportUiState.Failed): String =
    when (failure.error) {
        PdfExportError.MISSING -> stringResource(R.string.export_error_missing)
        PdfExportError.PAGE_READ_ONLY ->
            stringResource(R.string.export_error_read_only, failure.pageNumber ?: 0)
        PdfExportError.STORAGE -> stringResource(R.string.export_error_storage)
    }

/** Only the app chosen in the share sheet may read the PDF at [uri], and only this file. */
private fun Context.sharePdf(uri: Uri) {
    val send =
        Intent(Intent.ACTION_SEND)
            .setType(PDF_MIME_TYPE)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The permission goes with the clip data.
    send.clipData = ClipData.newRawUri(null, uri)
    startActivity(Intent.createChooser(send, null))
}
