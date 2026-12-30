package com.anvret.androidnotes.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.ui.label

/** Asks for the name and the page defaults of a new notebook. A blank name gets a default one. */
@Composable
internal fun CreateNotebookDialog(
    onDismiss: () -> Unit,
    onCreate: (String, PageFormat, PageOrientation, PageBackground) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var format by rememberSaveable { mutableStateOf(PageFormat.A4) }
    var orientation by rememberSaveable { mutableStateOf(PageOrientation.PORTRAIT) }
    var background by rememberSaveable { mutableStateOf(PageBackground.BLANK) }
    val untitled = stringResource(R.string.notebook_untitled)

    // The platform width is too narrow for the four backgrounds.
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier =
                Modifier.padding(dimensionResource(R.dimen.spacing_24))
                    .widthIn(max = dimensionResource(R.dimen.create_dialog_width)),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column {
                DialogHeader(title = title, placeholder = untitled, onTitleChange = { title = it })
                HorizontalDivider()
                Column(
                    modifier =
                        Modifier.weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(
                                horizontal = dimensionResource(R.dimen.spacing_28),
                                vertical = dimensionResource(R.dimen.spacing_20),
                            ),
                    verticalArrangement =
                        Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
                ) {
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
                    ) {
                        ChoiceMenu(PageFormat.entries, format, { it.label }) { format = it }
                        ChoiceMenu(PageOrientation.entries, orientation, { it.label }) {
                            orientation = it
                        }
                    }
                    Text(
                        text = stringResource(R.string.create_notebook_background),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    BackgroundPicker(
                        selected = background,
                        pageSize = format.size(orientation),
                        onSelect = { background = it },
                    )
                }
                HorizontalDivider()
                DialogFooter(
                    onDismiss = onDismiss,
                    onConfirm = {
                        onCreate(title.ifBlank { untitled }, format, orientation, background)
                    },
                )
            }
        }
    }
}

@Composable
private fun DialogHeader(title: String, placeholder: String, onTitleChange: (String) -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    horizontal = dimensionResource(R.dimen.spacing_28),
                    vertical = dimensionResource(R.dimen.spacing_20),
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.create_notebook_title),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.headlineSmall,
        )
        OutlinedTextField(
            value = title,
            onValueChange = onTitleChange,
            modifier = Modifier.width(dimensionResource(R.dimen.title_field_width)),
            label = { Text(stringResource(R.string.notebook_name)) },
            placeholder = { Text(placeholder) },
            singleLine = true,
        )
    }
}

@Composable
private fun DialogFooter(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    horizontal = dimensionResource(R.dimen.spacing_28),
                    vertical = dimensionResource(R.dimen.spacing_16),
                ),
        horizontalArrangement =
            Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12), Alignment.End),
    ) {
        OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        Button(onClick = onConfirm) { Text(stringResource(R.string.create_notebook_confirm)) }
    }
}

/** A chip showing the [selected] option, with a menu to choose another one. */
@Composable
private fun <T> ChoiceMenu(
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(
                text = stringResource(label(selected)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_down),
                contentDescription = null,
                modifier =
                    Modifier.padding(start = dimensionResource(R.dimen.spacing_6))
                        .size(dimensionResource(R.dimen.spacing_16)),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(label(option))) },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}
