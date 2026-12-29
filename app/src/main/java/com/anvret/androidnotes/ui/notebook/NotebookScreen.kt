package com.anvret.androidnotes.ui.notebook

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ink.InkCanvasView
import com.anvret.androidnotes.ink.PageColors
import com.anvret.androidnotes.ui.CenteredMessage
import com.anvret.androidnotes.ui.theme.AppTheme

/**
 * An open notebook: its pages, and what floats over them. The state is read only by what shows it:
 * the canvas must not recompose with the toolbar or the counter.
 */
@Composable
fun NotebookScreen(viewModel: NotebookViewModel, onBack: () -> Unit) {
    val uiState = viewModel.uiState.collectAsStateWithLifecycle()
    val loadFailed by remember { derivedStateOf { uiState.value.loadFailed } }
    val toolbarPlacement = remember { ToolbarPlacement() }

    Scaffold(
        containerColor = AppTheme.colors.canvas,
        contentColor = MaterialTheme.colorScheme.onSurface,
        snackbarHost = { CreatePageErrorHost(uiState, viewModel::onCreatePageErrorShown) },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            if (loadFailed) {
                CenteredMessage(stringResource(R.string.notebook_load_error)) {
                    OutlinedButton(onClick = viewModel::load) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            } else {
                PageCanvas(viewModel, toolbarPlacement, Modifier.fillMaxSize())
                NewPageInvitation(uiState, Modifier.align(Alignment.BottomCenter))
                PageCounter(
                    uiState = uiState,
                    modifier =
                        Modifier.align(Alignment.BottomStart)
                            .padding(dimensionResource(R.dimen.spacing_20)),
                )
            }
            NotebookToolbar(uiState, toolbarPlacement, viewModel, onBack)
        }
    }
}

@Composable
private fun NotebookToolbar(
    uiState: State<NotebookUiState>,
    placement: ToolbarPlacement,
    viewModel: NotebookViewModel,
    onBack: () -> Unit,
) {
    val toolbar by remember(uiState) { derivedStateOf { uiState.value.toolbar } }
    FloatingToolbar(
        uiState = toolbar,
        placement = placement,
        actions =
            ToolbarActions(
                onBack = onBack,
                // Both buttons are disabled until there is an undo history.
                onUndo = {},
                onRedo = {},
                onSelectTool = viewModel::selectTool,
                // The ruler itself does not exist yet.
                onRuler = {},
            ),
        onMoved = viewModel::moveToolbar,
    )
}

/** The View that draws the pages. Scroll and zoom happen inside it, without recomposition. */
@Composable
private fun PageCanvas(
    viewModel: NotebookViewModel,
    toolbarPlacement: ToolbarPlacement,
    modifier: Modifier = Modifier,
) {
    val paper = AppTheme.colors.paperCream
    val pattern = AppTheme.colors.coverSlate.copy(alpha = 0.3f).compositeOver(paper)
    val colors = PageColors(paper = paper.toArgb(), pattern = pattern.toArgb())
    AndroidView(
        factory = { context ->
            InkCanvasView(context, viewModel.session, toolbarPlacement::covers).apply {
                onNewPageInvitation = viewModel::showNewPageInvitation
                onNewPage = viewModel::createPage
            }
        },
        update = { it.setColors(colors) },
        modifier = modifier.clipToBounds(),
    )
}

/** Fills the background that a first swipe past the last page leaves open. */
@Composable
private fun NewPageInvitation(uiState: State<NotebookUiState>, modifier: Modifier = Modifier) {
    val isShown by remember(uiState) { derivedStateOf { uiState.value.invitesToCreatePage } }
    if (!isShown) return
    Box(
        modifier = modifier.height(dimensionResource(R.dimen.new_page_overscroll)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.notebook_new_page_invitation),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CreatePageErrorHost(uiState: State<NotebookUiState>, onShown: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    val failed by remember(uiState) { derivedStateOf { uiState.value.createPageFailed } }
    val message = stringResource(R.string.create_page_error)
    LaunchedEffect(failed) {
        if (failed) {
            snackbar.showSnackbar(message)
            onShown()
        }
    }
    SnackbarHost(snackbar)
}

@Composable
private fun PageCounter(uiState: State<NotebookUiState>, modifier: Modifier = Modifier) {
    val currentPage = uiState.value.currentPage
    val pageCount = uiState.value.pageCount
    if (pageCount == 0) return
    FloatingPanel(
        shape = RoundedCornerShape(dimensionResource(R.dimen.radius_dialog)),
        modifier = modifier,
    ) {
        Text(
            text = stringResource(R.string.notebook_page_counter, currentPage, pageCount),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                Modifier.padding(
                    horizontal = dimensionResource(R.dimen.spacing_16),
                    vertical = dimensionResource(R.dimen.spacing_8),
                ),
        )
    }
}

/** The look of everything that floats over the pages. */
@Composable
internal fun FloatingPanel(
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = dimensionResource(R.dimen.floating_elevation),
        border =
            BorderStroke(
                dimensionResource(R.dimen.border_width),
                MaterialTheme.colorScheme.outline,
            ),
        content = content,
    )
}
