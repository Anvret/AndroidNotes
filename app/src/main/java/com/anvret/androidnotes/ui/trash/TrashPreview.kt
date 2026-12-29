package com.anvret.androidnotes.ui.trash

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.anvret.androidnotes.ui.LibrarySection
import com.anvret.androidnotes.ui.SidebarLayout
import com.anvret.androidnotes.ui.theme.AppTheme
import java.util.UUID

@PreviewLightDark
@Composable
private fun TrashPreview() {
    TrashPreview(
        listOf(
            TrashedNotebook(UUID.randomUUID(), "PODM", daysLeft = 30),
            TrashedNotebook(UUID.randomUUID(), "Analyse", daysLeft = 1),
        ),
    )
}

@PreviewLightDark
@Composable
private fun EmptyTrashPreview() {
    TrashPreview(emptyList())
}

@Composable
private fun TrashPreview(notebooks: List<TrashedNotebook>) {
    AppTheme {
        SidebarLayout(selected = LibrarySection.TRASH, onSelect = {}) {
            TrashContent(
                uiState = TrashUiState(notebooks),
                onEmpty = {},
                onRetry = {},
                onErrorShown = {},
                onRestore = {},
            )
        }
    }
}
