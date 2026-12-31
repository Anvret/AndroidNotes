package com.anvret.androidnotes.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.ui.theme.AppTheme
import java.util.UUID
import kotlinx.coroutines.flow.emptyFlow

@PreviewLightDark
@Composable
private fun LibraryPreview() {
    LibraryPreview(listOf("PODM", "Bloc-notes sans titre", "Analyse").map(::previewNotebook))
}

@PreviewLightDark
@Composable
private fun EmptyLibraryPreview() {
    LibraryPreview(emptyList())
}

@PreviewLightDark
@Composable
private fun CreateNotebookPreview() {
    AppTheme {
        CreateNotebookDialog(AppSettings(), onDismiss = {}, onCreate = { _, _, _, _ -> })
    }
}

@Composable
private fun LibraryPreview(notebooks: List<Notebook>) {
    AppTheme {
        LibraryContent(
            uiState = LibraryUiState(notebooks),
            thumbnail = { _, _ -> emptyFlow() },
            onNew = {},
            onOpenSettings = {},
            onRetry = {},
            onErrorShown = {},
            onOpen = {},
            onRename = {},
            onExport = {},
            onDelete = {},
        )
    }
}

private fun previewNotebook(title: String) =
    Notebook(
        id = UUID.randomUUID(),
        title = title,
        defaultFormat = PageFormat.A4,
        defaultOrientation = PageOrientation.PORTRAIT,
        defaultBackground = PageBackground.BLANK,
        createdAt = 0,
        updatedAt = 0,
        deletedAt = null,
        deviceId = UUID.randomUUID(),
    )
