package com.anvret.androidnotes.ui.trash

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ui.library.LoadError
import com.anvret.androidnotes.ui.theme.notebookTitle

/** The deleted notebooks, to restore them or delete them for good. */
@Composable
fun TrashScreen(viewModel: TrashViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var confirming by rememberSaveable { mutableStateOf(false) }

    TrashContent(
        uiState = uiState,
        onEmpty = { confirming = true },
        onRetry = viewModel::load,
        onErrorShown = viewModel::onErrorShown,
        onRestore = { viewModel.restoreNotebook(it.id) },
    )

    if (confirming) {
        EmptyTrashDialog(
            onDismiss = { confirming = false },
            onConfirm = {
                confirming = false
                viewModel.emptyTrash()
            },
        )
    }
}

@Composable
internal fun TrashContent(
    uiState: TrashUiState,
    onEmpty: () -> Unit,
    onRetry: () -> Unit,
    onErrorShown: () -> Unit,
    onRestore: (TrashedNotebook) -> Unit,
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
            val canEmpty = !uiState.loadFailed && !uiState.notebooks.isNullOrEmpty()
            TrashHeader(canEmpty = canEmpty, onEmpty = onEmpty)
            when {
                uiState.loadFailed -> LoadError(onRetry)
                // Loading takes an instant: showing nothing avoids a flash.
                uiState.notebooks == null -> Unit
                uiState.notebooks.isEmpty() -> EmptyTrash()
                else -> TrashedNotebooks(uiState.notebooks, onRestore)
            }
        }
    }
}

@Composable
private fun TrashHeader(canEmpty: Boolean, onEmpty: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    top = dimensionResource(R.dimen.spacing_24),
                    bottom = dimensionResource(R.dimen.spacing_20),
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.trash_title),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.headlineLarge,
        )
        if (canEmpty) {
            OutlinedButton(onClick = onEmpty) {
                Text(
                    text = stringResource(R.string.trash_empty),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun TrashedNotebooks(
    notebooks: List<TrashedNotebook>,
    onRestore: (TrashedNotebook) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(notebooks, key = { it.id }) { notebook ->
            TrashedNotebookRow(notebook, onRestore = { onRestore(notebook) })
            HorizontalDivider()
        }
    }
}

@Composable
private fun TrashedNotebookRow(notebook: TrashedNotebook, onRestore: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth().padding(vertical = dimensionResource(R.dimen.spacing_12)),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_4)),
        ) {
            Text(
                text = notebook.title,
                style = MaterialTheme.typography.notebookTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text =
                    pluralStringResource(
                        R.plurals.trash_days_left,
                        notebook.daysLeft,
                        notebook.daysLeft,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onRestore) { Text(stringResource(R.string.trash_restore)) }
    }
}

@Composable
private fun EmptyTrash() {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement =
            Arrangement.spacedBy(
                dimensionResource(R.dimen.spacing_16),
                Alignment.CenterVertically,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier =
                Modifier.size(dimensionResource(R.dimen.empty_illustration_size))
                    .background(scheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_trash),
                contentDescription = null,
                modifier = Modifier.size(dimensionResource(R.dimen.empty_illustration_icon_size)),
                tint = scheme.primary,
            )
        }
        Text(
            text = stringResource(R.string.trash_empty_title),
            style = MaterialTheme.typography.headlineSmall,
        )
    }
}

@Composable
internal fun EmptyTrashDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.trash_empty_confirm_title)) },
        text = { Text(stringResource(R.string.trash_empty_confirm_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.trash_empty_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@get:StringRes
private val TrashError.message: Int
    get() =
        when (this) {
            TrashError.RESTORE -> R.string.trash_restore_error
            TrashError.EMPTY -> R.string.trash_empty_error
        }
