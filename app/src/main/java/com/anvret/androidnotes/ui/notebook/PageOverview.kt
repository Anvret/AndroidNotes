package com.anvret.androidnotes.ui.notebook

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.ui.PageThumbnail
import com.anvret.androidnotes.ui.theme.AppTheme
import java.util.UUID
import kotlinx.coroutines.flow.Flow

private const val COLUMNS = 2
private const val LIFTED_SCALE = 1.05f

/**
 * The thumbnails of all the pages, in a panel over the notebook, to reorder them and to go to one.
 * Shows nothing while it is closed, except that a move failed.
 */
@Composable
internal fun PageOverview(uiState: State<NotebookUiState>, viewModel: NotebookViewModel) {
    val overview by remember(uiState) { derivedStateOf { uiState.value.pageOverview } }
    val moveFailed by remember(uiState) { derivedStateOf { uiState.value.pageMoveFailed } }

    BackHandler(enabled = overview != null, onBack = viewModel::closePageOverview)
    Box(Modifier.fillMaxSize()) {
        overview?.let { shown ->
            // Keeps the touches away from the pages. A tap beside the panel closes it.
            Box(
                Modifier.fillMaxSize()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClickLabel = stringResource(R.string.pages_close),
                        onClick = viewModel::closePageOverview,
                    ),
            )
            PagePanel(shown, viewModel)
        }
        MoveErrorHost(
            failed = moveFailed,
            onShown = viewModel::onPageMoveErrorShown,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun PagePanel(overview: PageOverviewUiState, viewModel: NotebookViewModel) {
    Surface(
        modifier =
            Modifier.widthIn(max = dimensionResource(R.dimen.page_panel_width)).fillMaxSize(),
        color = AppTheme.colors.sidebar,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f)) {
                PanelHeader(onClose = viewModel::closePageOverview)
                PageGrid(
                    overview = overview,
                    thumbnail = viewModel::thumbnail,
                    onOpen = viewModel::openPage,
                    onMove = viewModel::movePage,
                )
            }
            VerticalDivider()
        }
    }
}

@Composable
private fun PanelHeader(onClose: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .height(dimensionResource(R.dimen.page_panel_header_height))
                .padding(
                    start = dimensionResource(R.dimen.spacing_20),
                    end = dimensionResource(R.dimen.spacing_8),
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.pages_title),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        IconButton(onClick = onClose) {
            Icon(
                painterResource(R.drawable.ic_x),
                contentDescription = stringResource(R.string.pages_close),
            )
        }
    }
}

/** @param onMove gets the page to move, then the page it goes after, or null for the start */
@Composable
private fun PageGrid(
    overview: PageOverviewUiState,
    thumbnail: (Page) -> Flow<ByteArray?>,
    onOpen: (UUID) -> Unit,
    onMove: (UUID, UUID?) -> Unit,
) {
    val pages = overview.pages
    val currentIndex = pages.indexOfFirst { it.id == overview.currentPageId }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = currentIndex.coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val drag = remember(grid, scope) { PageDragState(grid, scope) }
    val density = LocalDensity.current
    val scrollZone = with(density) { dimensionResource(R.dimen.page_scroll_zone).toPx() }
    val scrollSpeed = with(density) { dimensionResource(R.dimen.page_scroll_speed).toPx() }
    LaunchedEffect(drag, scrollZone, scrollSpeed) { drag.autoScroll(scrollZone, scrollSpeed) }

    val draggedId = drag.pageId
    val draggedIndex = drag.index
    val shownPages =
        remember(pages, draggedId, draggedIndex) {
            if (draggedId == null) pages else pages.withPageAt(draggedId, draggedIndex)
        }

    val haptics = LocalHapticFeedback.current
    LazyVerticalGrid(
        columns = GridCells.Fixed(COLUMNS),
        // No horizontal content padding: the drag finds the gaps from the width of the grid.
        modifier =
            Modifier.fillMaxSize()
                .padding(horizontal = dimensionResource(R.dimen.spacing_20))
                .dragPages(
                    drag = drag,
                    onStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDrop = {
                        // Not shownPages, which may be late by one frame.
                        val id = drag.pageId
                        val newPages = if (id == null) pages else pages.withPageAt(id, drag.index)
                        // Same instance: the page is back in its place, or was deleted.
                        if (id != null && newPages !== pages) onMove(id, newPages.pageBefore(id))
                    },
                ),
        state = grid,
        contentPadding = PaddingValues(vertical = dimensionResource(R.dimen.spacing_20)),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_20)),
    ) {
        itemsIndexed(shownPages, key = { _, page -> page.id }) { index, page ->
            val lifted = page.id == draggedId
            PageCell(
                page = page,
                number = index + 1,
                isCurrent = page.id == overview.currentPageId,
                isLifted = lifted,
                thumbnail = thumbnail,
                onClick = { onOpen(page.id) },
                modifier =
                    if (lifted) {
                        Modifier.zIndex(1f).graphicsLayer {
                            val translation = drag.translation
                            translationX = translation.x
                            translationY = translation.y
                            scaleX = LIFTED_SCALE
                            scaleY = LIFTED_SCALE
                        }
                    } else {
                        // The others make room. No fade: pages neither appear nor leave here.
                        Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                    },
            )
        }
    }
}

/** A page and its number. Every cell has the same height, whatever the page format. */
@Composable
private fun PageCell(
    page: Page,
    number: Int,
    isCurrent: Boolean,
    isLifted: Boolean,
    thumbnail: (Page) -> Flow<ByteArray?>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.pages_page, number)
    // Moving a page does not change its picture: it must not be read again.
    val picture =
        remember(page.id, page.format, page.orientation, page.background) { thumbnail(page) }
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
            modifier.fillMaxWidth().clickable(onClick = onClick).semantics {
                contentDescription = label
                selected = isCurrent
            },
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_8)),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().height(dimensionResource(R.dimen.page_cell_height)),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.aspectRatio(page.size.widthMm / page.size.heightMm),
                shape = RoundedCornerShape(dimensionResource(R.dimen.radius_page)),
                color = AppTheme.colors.paperCream,
                shadowElevation =
                    dimensionResource(if (isLifted) R.dimen.spacing_8 else R.dimen.no_elevation),
                border =
                    if (isCurrent) {
                        BorderStroke(
                            dimensionResource(R.dimen.border_width_selected),
                            colors.primary,
                        )
                    } else {
                        BorderStroke(dimensionResource(R.dimen.border_width), colors.outline)
                    },
            ) {
                PageThumbnail(thumbnail = picture, modifier = Modifier.fillMaxSize())
            }
        }
        Text(text = number.toString(), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

@Composable
private fun MoveErrorHost(failed: Boolean, onShown: () -> Unit, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val message = stringResource(R.string.pages_move_error)
    LaunchedEffect(failed) {
        if (failed) {
            snackbar.showSnackbar(message)
            onShown()
        }
    }
    SnackbarHost(snackbar, modifier)
}
