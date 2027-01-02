package com.anvret.androidnotes.ui.notebook

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.ink.CoveredArea
import com.anvret.androidnotes.ink.InkCanvasView
import com.anvret.androidnotes.ui.CenteredMessage
import com.anvret.androidnotes.ui.export.PdfExportDialog
import com.anvret.androidnotes.ui.theme.AppTheme
import com.anvret.androidnotes.ui.theme.pageColors
import com.anvret.androidnotes.ui.theme.rulerColors
import java.util.UUID

private val IMAGE_TYPES = arrayOf("image/jpeg", "image/png")

/**
 * An open notebook: its pages, and what floats over them. The state is read only by what shows it:
 * the canvas must not recompose with the toolbar or the counter.
 */
@Composable
fun NotebookScreen(viewModel: NotebookViewModel, onBack: () -> Unit, onOpenSettings: () -> Unit) {
    val uiState = viewModel.uiState.collectAsStateWithLifecycle()
    val loadFailed by remember { derivedStateOf { uiState.value.loadFailed } }
    val toolbarPlacement = remember { ToolbarPlacement() }
    val selectionPlacement = remember(toolbarPlacement) { SelectionBarPlacement(toolbarPlacement) }
    val panelPlacement = remember { PanelPlacement() }
    // Another screen of the app removes this one before its lifecycle stops.
    LifecycleStartEffect(viewModel) {
        viewModel.onStart()
        onStopOrDispose { viewModel.onStop() }
    }

    Scaffold(
        containerColor = AppTheme.colors.canvas,
        contentColor = MaterialTheme.colorScheme.onSurface,
        snackbarHost = { PageErrorHost(uiState, viewModel::onPageErrorShown) },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            if (loadFailed) {
                CenteredMessage(stringResource(R.string.notebook_load_error)) {
                    OutlinedButton(onClick = viewModel::load) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            } else {
                PageCanvas(
                    viewModel,
                    toolbarPlacement,
                    selectionPlacement,
                    panelPlacement,
                    Modifier.fillMaxSize().onGloballyPositioned {
                        panelPlacement.canvasOffset = it.positionInRoot()
                    },
                )
                NewPageInvitation(uiState, Modifier.align(Alignment.BottomCenter))
                Notices(
                    uiState = uiState,
                    placement = panelPlacement,
                    viewModel = viewModel,
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .padding(
                                horizontal = dimensionResource(R.dimen.spacing_20),
                                vertical = dimensionResource(R.dimen.ink_warning_bottom),
                            ),
                )
                PageCounter(
                    uiState = uiState,
                    onClick = viewModel::openPageOverview,
                    modifier =
                        Modifier.align(Alignment.BottomStart)
                            .padding(dimensionResource(R.dimen.spacing_20)),
                )
            }
            CloseImageMode(uiState, viewModel)
            SelectionBar(uiState, selectionPlacement, viewModel)
            NotebookToolbar(uiState, toolbarPlacement, viewModel, onBack, onOpenSettings)
            PageMenu(uiState, viewModel)
            ImageMenu(uiState, viewModel)
            PageOverview(uiState, viewModel)
        }
    }
    PageExport(uiState, viewModel)
}

@Composable
private fun PageExport(uiState: State<NotebookUiState>, viewModel: NotebookViewModel) {
    val export by remember(uiState) { derivedStateOf { uiState.value.export } }
    PdfExportDialog(export, onClose = viewModel::closeExport)
}

@Composable
private fun NotebookToolbar(
    uiState: State<NotebookUiState>,
    placement: ToolbarPlacement,
    viewModel: NotebookViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val toolbar by remember(uiState) { derivedStateOf { uiState.value.toolbar } }
    var editor by rememberSaveable { mutableStateOf<ToolEditor?>(null) }
    val pickImage = rememberImagePicker(viewModel)
    FloatingToolbar(
        uiState = toolbar,
        placement = placement,
        actions =
            ToolbarActions(
                onBack = {
                    viewModel.onLeaving()
                    onBack()
                },
                onOpenSettings = {
                    viewModel.onLeaving()
                    onOpenSettings()
                },
                onUndo = viewModel::undo,
                onRedo = viewModel::redo,
                onSelectTool = viewModel::selectTool,
                onImage = pickImage,
                onRuler = viewModel::showRuler,
                onChangeSettings = viewModel::changeToolSettings,
                onEdit = { editor = it },
            ),
        onMoved = viewModel::moveToolbar,
    )
    val shownEditor = editor
    // Without a position, the settings are not loaded yet.
    if (shownEditor != null && toolbar.position != null) {
        ToolEditorDialog(
            editor = shownEditor,
            settings = toolbar.toolSettings,
            onChange = viewModel::changeToolSettings,
            onDismiss = { editor = null },
        )
    }
}

/** Opens the file picker of Android, which needs no permission, then imports what is chosen. */
@Composable
private fun rememberImagePicker(viewModel: NotebookViewModel): () -> Unit {
    // The app can be killed while the picker is open: the image still goes to the same page.
    var pageId by rememberSaveable { mutableStateOf<String?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val target = pageId
            pageId = null
            if (uri != null && target != null) {
                viewModel.importImage(uri.toString(), UUID.fromString(target))
            }
        }
    return {
        val target = viewModel.pageForImage()
        if (target != null) {
            pageId = target.toString()
            try {
                picker.launch(IMAGE_TYPES)
            } catch (_: ActivityNotFoundException) {
                pageId = null
                viewModel.onImagePickerMissing()
            }
        }
    }
}

/** The View that draws the pages. Scroll and zoom happen inside it, without recomposition. */
@Composable
private fun PageCanvas(
    viewModel: NotebookViewModel,
    toolbarPlacement: ToolbarPlacement,
    selectionPlacement: SelectionBarPlacement,
    panelPlacement: PanelPlacement,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors.pageColors
    val theme = AppTheme.colors.pageTheme
    val rulerColors = MaterialTheme.colorScheme.rulerColors
    AndroidView(
        factory = { context ->
            val covered = CoveredArea { x, y ->
                toolbarPlacement.covers(x, y) ||
                    selectionPlacement.covers(x, y) ||
                    panelPlacement.covers(x, y)
            }
            InkCanvasView(
                    context,
                    viewModel.session,
                    covered,
                    toolbarPlacement::covers,
                    viewModel::findAsset,
                )
                .apply {
                    onSelectionFrame = selectionPlacement::follow
                    onNewPageInvitation = viewModel::showNewPageInvitation
                    onNewPage = viewModel::createPage
                    onPageLongPress = viewModel::openPageMenu
                    onImageLongPress = viewModel::openImageMenu
                    onUndo = viewModel::undo
                    onRedo = viewModel::redo
                    onReadOnlyPage = viewModel::onReadOnlyPageTouched
                }
        },
        update = {
            it.setColors(colors, theme)
            it.setRulerColors(rulerColors)
        },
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

/** What is done to the images and what is wrong with the ink, for as long as it lasts. */
@Composable
private fun Notices(
    uiState: State<NotebookUiState>,
    placement: PanelPlacement,
    viewModel: NotebookViewModel,
    modifier: Modifier = Modifier,
) {
    val isImporting by remember(uiState) { derivedStateOf { uiState.value.isImportingImage } }
    val hasUnsavedInk by remember(uiState) { derivedStateOf { uiState.value.hasUnsavedInk } }
    val readOnly by remember(uiState) { derivedStateOf { uiState.value.readOnly } }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_8)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ImageModeBar(uiState, placement, viewModel)
        if (isImporting) ImageImport(placement, viewModel::cancelImageImport)
        if (hasUnsavedInk) InkWarning(stringResource(R.string.ink_unsaved))
        when (readOnly) {
            ReadOnlyReason.UNREADABLE -> InkWarning(stringResource(R.string.ink_unreadable))
            ReadOnlyReason.NEWER_VERSION -> InkWarning(stringResource(R.string.ink_newer_version))
            null -> {}
        }
    }
}

@Composable
private fun ImageImport(placement: PanelPlacement, onCancel: () -> Unit) {
    FloatingPanel(
        shape = RoundedCornerShape(dimensionResource(R.dimen.radius_dialog)),
        modifier = Modifier.coversCanvas(placement),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = dimensionResource(R.dimen.spacing_16)),
            horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.image_importing),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

@Composable
private fun InkWarning(text: String) {
    FloatingPanel(RoundedCornerShape(dimensionResource(R.dimen.radius_dialog))) {
        Text(
            text = text,
            modifier =
                Modifier.padding(
                    horizontal = dimensionResource(R.dimen.spacing_16),
                    vertical = dimensionResource(R.dimen.spacing_12),
                ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** Says which page is on screen. Also the button that shows the thumbnails of all the pages. */
@Composable
private fun PageCounter(
    uiState: State<NotebookUiState>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentPage = uiState.value.currentPage
    val pageCount = uiState.value.pageCount
    if (pageCount == 0) return
    FloatingPanel(
        shape = RoundedCornerShape(dimensionResource(R.dimen.radius_dialog)),
        modifier = modifier,
    ) {
        Row(
            modifier =
                Modifier.clickable(role = Role.Button, onClick = onClick)
                    .padding(
                        horizontal = dimensionResource(R.dimen.spacing_16),
                        vertical = dimensionResource(R.dimen.spacing_12),
                    ),
            horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_10)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.notebook_page_counter, currentPage, pageCount),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                painterResource(R.drawable.ic_grid),
                contentDescription = stringResource(R.string.pages_show),
                modifier = Modifier.size(dimensionResource(R.dimen.spacing_20)),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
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
