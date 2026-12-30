package com.anvret.androidnotes.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
internal fun LibraryHeader(onNew: () -> Unit) {
    Column {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(
                        top = dimensionResource(R.dimen.spacing_24),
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
