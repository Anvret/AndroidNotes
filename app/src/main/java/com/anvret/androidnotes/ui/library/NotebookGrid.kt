package com.anvret.androidnotes.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.ui.PageThumbnail
import com.anvret.androidnotes.ui.theme.AppTheme
import com.anvret.androidnotes.ui.theme.notebookTitle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.Flow

@Composable
internal fun NotebookGrid(
    notebooks: List<Notebook>,
    thumbnail: (Notebook, PageTheme) -> Flow<ByteArray?>,
    onOpen: (Notebook) -> Unit,
    onRename: (Notebook) -> Unit,
    onExport: (Notebook) -> Unit,
    onDelete: (Notebook) -> Unit,
) {
    val gap = dimensionResource(R.dimen.spacing_28)
    val theme = AppTheme.colors.pageTheme
    LazyVerticalGrid(
        columns = GridCells.FixedSize(dimensionResource(R.dimen.notebook_card_width)),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = dimensionResource(R.dimen.spacing_32)),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        items(notebooks, key = { it.id }) { notebook ->
            NotebookCard(
                notebook = notebook,
                thumbnail = remember(notebook.id, theme) { thumbnail(notebook, theme) },
                onOpen = { onOpen(notebook) },
                onRename = { onRename(notebook) },
                onExport = { onExport(notebook) },
                onDelete = { onDelete(notebook) },
            )
        }
    }
}

/** Tapping the cover opens the notebook, tapping its title opens its menu. */
@Composable
private fun NotebookCard(
    notebook: Notebook,
    thumbnail: Flow<ByteArray?>,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        NotebookCover(title = notebook.title, thumbnail = thumbnail, onClick = onOpen)
        NotebookTitle(
            title = notebook.title,
            onRename = onRename,
            onExport = onExport,
            onDelete = onDelete,
        )
        Text(
            text = modifiedDate(notebook.updatedAt),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The first page of the notebook, or a plain cover until its picture is ready. */
@Composable
private fun NotebookCover(title: String, thumbnail: Flow<ByteArray?>, onClick: () -> Unit) {
    val spine = dimensionResource(R.dimen.radius_cover_spine)
    val edge = dimensionResource(R.dimen.radius_item)
    Surface(
        onClick = onClick,
        modifier =
            Modifier.size(
                    dimensionResource(R.dimen.cover_width),
                    dimensionResource(R.dimen.cover_height),
                )
                .semantics { contentDescription = title },
        shape =
            RoundedCornerShape(
                topStart = spine,
                topEnd = edge,
                bottomEnd = edge,
                bottomStart = spine,
            ),
        color = AppTheme.colors.coverSlate,
        shadowElevation = dimensionResource(R.dimen.spacing_4),
    ) {
        PageThumbnail(
            thumbnail = thumbnail,
            modifier = Modifier.fillMaxSize(),
            // Fills the cover whatever the page format, from where the writing starts.
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopStart,
            placeholder = { PlainCover() },
        )
    }
}

@Composable
private fun PlainCover() {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.align(Alignment.CenterEnd)
                .padding(end = dimensionResource(R.dimen.spacing_16))
                .width(dimensionResource(R.dimen.cover_band_width))
                .fillMaxHeight()
                .background(AppTheme.colors.coverBand),
        )
    }
}

@Composable
private fun NotebookTitle(
    title: String,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier =
                Modifier.clip(MaterialTheme.shapes.small)
                    .clickable(
                        onClickLabel = stringResource(R.string.notebook_options),
                        role = Role.Button,
                    ) {
                        menuOpen = true
                    }
                    .padding(dimensionResource(R.dimen.spacing_8)),
            horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_4)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.notebookTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_down),
                contentDescription = null,
                modifier = Modifier.size(dimensionResource(R.dimen.spacing_20)),
            )
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.notebook_rename)) },
                onClick = {
                    menuOpen = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.notebook_export)) },
                onClick = {
                    menuOpen = false
                    onExport()
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.notebook_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = {
                    menuOpen = false
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun modifiedDate(epochMillis: Long): String {
    val pattern = stringResource(R.string.notebook_date_pattern)
    return remember(epochMillis, pattern) {
        // The app is only in French for now, whatever the language of the tablet.
        DateTimeFormatter.ofPattern(pattern, Locale.FRENCH)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMillis))
    }
}
