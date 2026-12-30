package com.anvret.androidnotes.ui.notebook

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ui.theme.AppTheme
import java.util.UUID

/** An open notebook. Empty until its pages are displayed. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun NotebookScreen(notebookId: UUID, onBack: () -> Unit) {
    Scaffold(
        containerColor = AppTheme.colors.canvas,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.padding(dimensionResource(R.dimen.spacing_8)),
            ) {
                Icon(
                    painterResource(R.drawable.ic_home),
                    contentDescription = stringResource(R.string.notebook_back),
                )
            }
        }
    }
}
