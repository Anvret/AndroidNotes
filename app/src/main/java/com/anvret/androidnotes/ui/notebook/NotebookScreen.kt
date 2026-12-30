package com.anvret.androidnotes.ui.notebook

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ink.EditorSession
import com.anvret.androidnotes.ink.InkCanvasView
import com.anvret.androidnotes.ink.PageColors
import com.anvret.androidnotes.ui.CenteredMessage
import com.anvret.androidnotes.ui.theme.AppTheme

/** An open notebook: its pages, and what floats over them. */
@Composable
fun NotebookScreen(viewModel: NotebookViewModel, onBack: () -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = AppTheme.colors.canvas,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            if (uiState.loadFailed) {
                CenteredMessage(stringResource(R.string.notebook_load_error)) {
                    OutlinedButton(onClick = viewModel::load) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            } else {
                PageCanvas(viewModel.session, Modifier.fillMaxSize())
            }
            // The only way back until the toolbar exists.
            FloatingPanel(
                shape = MaterialTheme.shapes.large,
                modifier =
                    Modifier.align(Alignment.TopStart)
                        .padding(dimensionResource(R.dimen.spacing_16)),
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        painterResource(R.drawable.ic_home),
                        contentDescription = stringResource(R.string.notebook_back),
                    )
                }
            }
            if (uiState.pageCount > 0 && !uiState.loadFailed) {
                PageCounter(
                    currentPage = uiState.currentPage,
                    pageCount = uiState.pageCount,
                    modifier =
                        Modifier.align(Alignment.BottomStart)
                            .padding(dimensionResource(R.dimen.spacing_20)),
                )
            }
        }
    }
}

/** The View that draws the pages. Scroll and zoom happen inside it, without recomposition. */
@Composable
private fun PageCanvas(session: EditorSession, modifier: Modifier = Modifier) {
    val paper = AppTheme.colors.paperCream
    val pattern = AppTheme.colors.coverSlate.copy(alpha = 0.3f).compositeOver(paper)
    val colors = PageColors(paper = paper.toArgb(), pattern = pattern.toArgb())
    AndroidView(
        factory = { context -> InkCanvasView(context, session) },
        update = { it.setColors(colors) },
        modifier = modifier.clipToBounds(),
    )
}

@Composable
private fun PageCounter(currentPage: Int, pageCount: Int, modifier: Modifier = Modifier) {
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
private fun FloatingPanel(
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
