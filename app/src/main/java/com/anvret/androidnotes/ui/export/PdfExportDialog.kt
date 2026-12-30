package com.anvret.androidnotes.ui.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.anvret.androidnotes.R
import java.io.File

/**
 * Shows an export over the screen, then opens the share sheet.
 *
 * @param onClose cancels the export, or ends it once it is shared or its error is read
 */
@Composable
internal fun PdfExportDialog(uiState: PdfExportUiState?, onClose: () -> Unit) {
    when (uiState) {
        null -> {}
        is PdfExportUiState.Running -> ProgressDialog(uiState, onClose)
        is PdfExportUiState.Ready -> {
            val context = LocalContext.current
            LaunchedEffect(uiState.file) {
                context.sharePdf(uiState.file)
                onClose()
            }
        }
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

/** Only the app chosen in the share sheet may read [file], and only this file. */
private fun Context.sharePdf(file: File) {
    val uri = FileProvider.getUriForFile(this, "$packageName.export", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The permission goes with the clip data.
    send.clipData = ClipData.newRawUri(file.name, uri)
    startActivity(Intent.createChooser(send, null))
}
