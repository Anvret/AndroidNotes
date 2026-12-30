package com.anvret.androidnotes.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ui.theme.prominentButton

@Composable
internal fun LibraryHeader(onNew: () -> Unit, onOpenSettings: () -> Unit) {
    Column {
        SettingsButton(onClick = onOpenSettings, modifier = Modifier.align(Alignment.End))
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(
                        top = dimensionResource(R.dimen.spacing_14),
                        bottom = dimensionResource(R.dimen.spacing_20),
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.library_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineLarge,
            )
            NewButton(onClick = onNew)
        }
        HorizontalDivider()
    }
}

/** The offset lines the icon up with the edge of the content, as the touch area is wider. */
@Composable
private fun SettingsButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier =
            modifier
                .padding(top = dimensionResource(R.dimen.spacing_8))
                .offset(x = dimensionResource(R.dimen.spacing_12)),
    ) {
        Icon(
            painterResource(R.drawable.ic_settings),
            contentDescription = stringResource(R.string.settings_title),
        )
    }
}

@Composable
private fun NewButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        contentPadding =
            PaddingValues(
                horizontal = dimensionResource(R.dimen.spacing_20),
                vertical = dimensionResource(R.dimen.spacing_12),
            ),
    ) {
        Icon(painterResource(R.drawable.ic_plus), contentDescription = null)
        Spacer(Modifier.width(dimensionResource(R.dimen.spacing_10)))
        Text(
            text = stringResource(R.string.library_new),
            style = MaterialTheme.typography.prominentButton,
        )
    }
}
