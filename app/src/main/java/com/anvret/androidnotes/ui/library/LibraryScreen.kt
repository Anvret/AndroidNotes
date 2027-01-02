package com.anvret.androidnotes.ui.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.ui.CenteredMessage
import com.anvret.androidnotes.ui.export.PdfExportDialog
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * The home screen: the notebooks, the dialogs to create and rename them, and the offer to choose a
 * folder for the automatic backup.
 */
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    backupOfferViewModel: BackupOfferViewModel,
    onOpenNotebook: (UUID) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var renamingId by rememberSaveable { mutableStateOf<UUID?>(null) }

    LibraryContent(
        uiState = uiState,
        thumbnail = { notebook, theme -> viewModel.thumbnail(notebook.id, theme) },
        onNew = { creating = true },
        onOpenSettings = onOpenSettings,
        onRetry = viewModel::load,
        onErrorShown = viewModel::onErrorShown,
        onOpen = { onOpenNotebook(it.id) },
        onRename = { renamingId = it.id },
        onExport = { viewModel.exportNotebook(it.id) },
        onDelete = { viewModel.deleteNotebook(it.id) },
    )
    PdfExportDialog(uiState.export, onClose = viewModel::closeExport)
    BackupOffer(backupOfferViewModel)

    if (creating) {
        CreateNotebookDialog(
            settings = uiState.settings,
            onDismiss = { creating = false },
            onCreate = { title, format, orientation, background ->
                creating = false
                viewModel.createNotebook(title, format, orientation, background)
            },
        )
    }
    uiState.notebooks
        ?.find { it.id == renamingId }
        ?.let { notebook ->
            RenameNotebookDialog(
                currentTitle = notebook.title,
                onDismiss = { renamingId = null },
                onRename = { title ->
                    renamingId = null
                    viewModel.renameNotebook(notebook.id, title)
                },
            )
        }
}

@Composable
internal fun LibraryContent(
    uiState: LibraryUiState,
    thumbnail: (Notebook, PageTheme) -> Flow<ByteArray?>,
    onNew: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    onErrorShown: () -> Unit,
    onOpen: (Notebook) -> Unit,
    onRename: (Notebook) -> Unit,
    onExport: (Notebook) -> Unit,
    onDelete: (Notebook) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val errorMessage = uiState.error?.let { stringResource(it.message) }
    LaunchedEffect(errorMessage) {
        if (errorMessage != null) {
            snackbar.showSnackbar(errorMessage)
            onErrorShown()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
        Column(
            Modifier.fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = dimensionResource(R.dimen.spacing_40)),
        ) {
            LibraryHeader(onNew = onNew, onOpenSettings = onOpenSettings)
            when {
                uiState.loadFailed -> LoadError(onRetry)
                // Loading takes an instant: showing nothing avoids a flash.
                uiState.notebooks == null -> Unit
                uiState.notebooks.isEmpty() -> EmptyLibrary()
                else ->
                    NotebookGrid(uiState.notebooks, thumbnail, onOpen, onRename, onExport, onDelete)
            }
        }
    }
}

@Composable
private fun EmptyLibrary() {
    CenteredMessage(stringResource(R.string.library_empty_title)) {
        Text(
            text = stringResource(R.string.library_empty_message),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun LoadError(onRetry: () -> Unit) {
    CenteredMessage(stringResource(R.string.library_load_error)) {
        OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

@get:StringRes
private val LibraryError.message: Int
    get() =
        when (this) {
            LibraryError.CREATE -> R.string.create_notebook_error
            LibraryError.RENAME -> R.string.rename_notebook_error
            LibraryError.DELETE -> R.string.delete_notebook_error
        }
