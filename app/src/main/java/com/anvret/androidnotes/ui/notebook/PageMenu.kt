package com.anvret.androidnotes.ui.notebook

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.ui.ChoiceMenu
import com.anvret.androidnotes.ui.label
import com.anvret.androidnotes.ui.library.BackgroundPicker
import com.anvret.androidnotes.ui.theme.menuSection
import kotlin.math.roundToInt

private const val DISABLED_ALPHA = 0.38f

/** What the menu shows. The format and the background are chosen in a dialog that replaces it. */
private enum class PageMenuStep {
    ENTRIES,
    FORMAT,
    BACKGROUND,
}

/** The menu of the page that was pressed, near the finger. To place over the canvas, at its top. */
@Composable
internal fun PageMenu(uiState: State<NotebookUiState>, viewModel: NotebookViewModel) {
    val openMenu by remember(uiState) { derivedStateOf { uiState.value.pageMenu } }
    val menu = openMenu ?: return
    // What is saved for a menu must not come back in another one, after the app was killed.
    key(menu.openingId) { OpenPageMenu(menu, viewModel) }
}

@Composable
private fun OpenPageMenu(menu: PageMenuUiState, viewModel: NotebookViewModel) {
    val page = menu.page
    var step by rememberSaveable { mutableStateOf(PageMenuStep.ENTRIES) }
    // The menu stays on screen until the next frame: a second tap must not act again.
    val ifOpen = { action: () -> Unit ->
        if (viewModel.uiState.value.pageMenu != null) action()
    }

    when (step) {
        PageMenuStep.ENTRIES ->
            MenuAt(menu.xPx, menu.yPx, onDismiss = viewModel::closePageMenu) {
                MenuEntries(
                    menu = menu,
                    onFormat = { step = PageMenuStep.FORMAT },
                    onBackground = { step = PageMenuStep.BACKGROUND },
                    onInsertBefore = { ifOpen { viewModel.insertPageBefore(page.id) } },
                    onInsertAfter = { ifOpen { viewModel.insertPageAfter(page.id) } },
                    onDuplicate = { ifOpen { viewModel.duplicatePage(page.id) } },
                    onExport = { ifOpen { viewModel.exportPage(page.id) } },
                    onDelete = { ifOpen { viewModel.deletePage(page.id) } },
                    onPaste = { ifOpen { viewModel.paste() } },
                    onUnlockImages = { ifOpen { viewModel.unlockImages() } },
                )
            }
        PageMenuStep.FORMAT ->
            FormatDialog(
                page = page,
                onDismiss = viewModel::closePageMenu,
                onApply = { format, orientation ->
                    ifOpen { viewModel.setPageFormat(page.id, format, orientation) }
                },
            )
        PageMenuStep.BACKGROUND ->
            PageDialog(R.string.page_menu_background, onDismiss = viewModel::closePageMenu) {
                BackgroundPicker(
                    selected = page.background,
                    pageSize = page.size,
                    onSelect = { ifOpen { viewModel.setPageBackground(page.id, it) } },
                )
            }
    }
}

/** A menu near the finger, at this place of the canvas in pixels. */
@Composable
internal fun MenuAt(
    xPx: Float,
    yPx: Float,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }) {
        DropdownMenu(
            expanded = true,
            onDismissRequest = onDismiss,
            modifier = Modifier.width(dimensionResource(R.dimen.page_menu_width)),
            shape = MaterialTheme.shapes.large,
            border =
                BorderStroke(
                    dimensionResource(R.dimen.border_width),
                    MaterialTheme.colorScheme.outline,
                ),
            content = content,
        )
    }
}

@Composable
internal fun MenuTitle(text: String) =
    Text(
        text = text,
        style = MaterialTheme.typography.menuSection,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            Modifier.padding(
                start = dimensionResource(R.dimen.spacing_20),
                top = dimensionResource(R.dimen.spacing_12),
                bottom = dimensionResource(R.dimen.spacing_4),
            ),
    )

@Composable
private fun MenuEntries(
    menu: PageMenuUiState,
    onFormat: () -> Unit,
    onBackground: () -> Unit,
    onInsertBefore: () -> Unit,
    onInsertAfter: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onPaste: () -> Unit,
    onUnlockImages: () -> Unit,
) {
    MenuTitle(stringResource(R.string.page_menu_title, menu.pageNumber))
    if (menu.canPaste) MenuItem(R.drawable.ic_paste, R.string.page_menu_paste, onPaste)
    MenuItem(
        icon = R.drawable.ic_page,
        label = R.string.page_menu_format,
        onClick = onFormat,
        enabled = menu.canChangeFormat,
    )
    MenuItem(R.drawable.ic_template, R.string.page_menu_background, onBackground)
    MenuItem(R.drawable.ic_insert_before, R.string.page_menu_insert_before, onInsertBefore)
    MenuItem(R.drawable.ic_insert_after, R.string.page_menu_insert_after, onInsertAfter)
    MenuItem(R.drawable.ic_duplicate, R.string.page_menu_duplicate, onDuplicate)
    MenuItem(R.drawable.ic_share, R.string.page_menu_export, onExport)
    if (menu.hasLockedImages) {
        MenuItem(R.drawable.ic_lock_open, R.string.page_menu_unlock_images, onUnlockImages)
    }
    HorizontalDivider()
    MenuItem(
        icon = R.drawable.ic_trash,
        label = R.string.page_menu_delete,
        onClick = onDelete,
        enabled = menu.canDelete,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
internal fun MenuItem(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val tint = if (enabled) color else color.copy(alpha = DISABLED_ALPHA)
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(enabled, role = Role.Button, onClick = onClick)
                .padding(
                    horizontal = dimensionResource(R.dimen.spacing_20),
                    vertical = dimensionResource(R.dimen.spacing_12),
                ),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint)
        Text(stringResource(label), color = tint, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun FormatDialog(
    page: Page,
    onDismiss: () -> Unit,
    onApply: (PageFormat, PageOrientation) -> Unit,
) {
    var format by rememberSaveable { mutableStateOf(page.format) }
    var orientation by rememberSaveable { mutableStateOf(page.orientation) }
    val gap = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12))

    PageDialog(R.string.page_menu_format, onDismiss) {
        Row(horizontalArrangement = gap) {
            ChoiceMenu(
                options = PageFormat.PRESETS,
                selected = format,
                label = { stringResource(it.label) },
                onSelect = { format = it },
            )
            ChoiceMenu(
                options = PageOrientation.entries,
                selected = orientation,
                label = { stringResource(it.label) },
                onSelect = { orientation = it },
            )
        }
        Row(modifier = Modifier.align(Alignment.End), horizontalArrangement = gap) {
            OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            Button(onClick = { onApply(format, orientation) }) {
                Text(stringResource(R.string.action_apply))
            }
        }
    }
}

@Composable
private fun PageDialog(
    @StringRes title: Int,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The platform width is too narrow for the four backgrounds.
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(dimensionResource(R.dimen.spacing_24)),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier =
                    Modifier.padding(
                        horizontal = dimensionResource(R.dimen.spacing_28),
                        vertical = dimensionResource(R.dimen.spacing_20),
                    ),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
            ) {
                Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
                content()
            }
        }
    }
}

/** Shows the message of a page action that failed. */
@Composable
internal fun PageErrorHost(uiState: State<NotebookUiState>, onShown: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    val error by remember(uiState) { derivedStateOf { uiState.value.pageError } }
    val message = error?.let { stringResource(it.message) }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onShown()
        }
    }
    SnackbarHost(snackbar)
}

@get:StringRes
private val PageError.message: Int
    get() =
        when (this) {
            PageError.HAS_INK -> R.string.page_error_has_ink
            PageError.IMPORTED -> R.string.page_error_imported
            PageError.MISSING -> R.string.page_error_missing
            PageError.READ_ONLY -> R.string.page_error_read_only
            PageError.NOT_WRITABLE -> R.string.page_error_not_writable
            PageError.STORAGE -> R.string.page_error_storage
            PageError.IMAGE_UNSUPPORTED -> R.string.image_error_unsupported
            PageError.IMAGE_DAMAGED -> R.string.image_error_damaged
            PageError.IMAGE_TOO_LARGE -> R.string.image_error_too_large
            PageError.IMAGE_UNREADABLE -> R.string.image_error_unreadable
            PageError.IMAGE_STORAGE -> R.string.image_error_storage
            PageError.NO_IMAGE_PICKER -> R.string.image_error_no_picker
        }
