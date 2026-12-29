package com.anvret.androidnotes.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ui.theme.AppTheme
import com.anvret.androidnotes.ui.theme.sidebarItem

/** The entries of the sidebar. */
enum class LibrarySection(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    DOCUMENTS(R.string.library_title, R.drawable.ic_folder),
    TRASH(R.string.trash_title, R.drawable.ic_trash),
}

/** The sidebar, with the screen of the [selected] section next to it. */
@Composable
fun SidebarLayout(
    selected: LibrarySection,
    onSelect: (LibrarySection) -> Unit,
    content: @Composable () -> Unit,
) {
    val startInsets = WindowInsets.systemBars.only(WindowInsetsSides.Start)
    Row(Modifier.fillMaxSize().background(AppTheme.colors.sidebar)) {
        Sidebar(selected, onSelect, Modifier.windowInsetsPadding(startInsets))
        VerticalDivider()
        // The sidebar already keeps the content away from this edge.
        Box(Modifier.weight(1f).fillMaxHeight().consumeWindowInsets(startInsets)) { content() }
    }
}

@Composable
private fun Sidebar(
    selected: LibrarySection,
    onSelect: (LibrarySection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top))
                .width(dimensionResource(R.dimen.sidebar_width))
                .padding(
                    start = dimensionResource(R.dimen.spacing_16),
                    top = dimensionResource(R.dimen.sidebar_top),
                    end = dimensionResource(R.dimen.spacing_16),
                )
                .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_6)),
    ) {
        Text(
            text = stringResource(R.string.app_name),
            modifier = Modifier.padding(bottom = dimensionResource(R.dimen.spacing_32)),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        LibrarySection.entries.forEachIndexed { index, section ->
            if (index > 0) HorizontalDivider()
            SidebarItem(
                section = section,
                selected = section == selected,
                onClick = { if (section != selected) onSelect(section) },
            )
        }
    }
}

@Composable
private fun SidebarItem(section: LibrarySection, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .background(if (selected) scheme.primaryContainer else Color.Transparent)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .padding(
                    horizontal = dimensionResource(R.dimen.spacing_16),
                    vertical = dimensionResource(R.dimen.spacing_12),
                ),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(section.icon),
            contentDescription = null,
            tint = if (selected) scheme.primary else scheme.onSurface,
        )
        Text(
            text = stringResource(section.label),
            style = if (selected) typography.titleMedium else typography.sidebarItem,
            color = scheme.onSurface,
        )
    }
}
