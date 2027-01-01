package com.anvret.androidnotes.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PdfStrokeStyle
import com.anvret.androidnotes.model.StylusButtonMode
import com.anvret.androidnotes.model.ThemeMode
import com.anvret.androidnotes.ui.ChoiceMenu
import com.anvret.androidnotes.ui.label
import com.anvret.androidnotes.ui.theme.AppTheme

/**
 * Every setting of the app. Each change is saved at once. [onBack] goes to the screen it was opened
 * from.
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    backupViewModel: BackupViewModel,
    onBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val saveError = stringResource(R.string.settings_save_error)
    LaunchedEffect(uiState.saveFailed) {
        if (uiState.saveFailed) {
            snackbar.showSnackbar(saveError)
            viewModel.onErrorShown()
        }
    }

    SettingsFrame(snackbar, onBack) {
        val settings = uiState.settings
        when {
            uiState.loadFailed -> LoadError(onRetry = viewModel::load)
            // Loading takes an instant: showing nothing avoids a flash.
            settings == null -> Unit
            else -> {
                AppearanceSettings(settings, viewModel::setTheme)
                ToolbarSettings(
                    settings = settings,
                    onFavoriteCount = viewModel::setFavoriteCount,
                    onShowRulerButton = viewModel::setShowRulerButton,
                )
                StylusSettings(
                    settings = settings,
                    onButtonMode = viewModel::setStylusButtonMode,
                    onScribbleToErase = viewModel::setScribbleToErase,
                )
                NewNotebookSettings(
                    settings = settings,
                    onFormat = viewModel::setDefaultFormat,
                    onOrientation = viewModel::setDefaultOrientation,
                    onBackground = viewModel::setDefaultBackground,
                )
                ExportSettings(settings, viewModel::setPdfStrokeStyle)
            }
        }
        // Even if the settings cannot be read: that may be when it is needed.
        BackupSettings(backupViewModel, snackbar)
    }
}

/** The title, the back button, and [content] in a scrolling column. */
@Composable
private fun SettingsFrame(
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(dimensionResource(R.dimen.spacing_24)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = dimensionResource(R.dimen.settings_width))) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement =
                        Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(R.drawable.ic_chevron_left),
                            contentDescription = stringResource(R.string.settings_back),
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                }
                content()
            }
        }
    }
}

@Composable
private fun AppearanceSettings(settings: AppSettings, onTheme: (ThemeMode) -> Unit) {
    Section(R.string.settings_appearance) {
        SettingRow(R.string.settings_theme) {
            ChoiceMenu(ThemeMode.entries, settings.theme, { stringResource(it.label) }, onTheme)
        }
    }
}

@Composable
private fun ToolbarSettings(
    settings: AppSettings,
    onFavoriteCount: (Int) -> Unit,
    onShowRulerButton: (Boolean) -> Unit,
) {
    Section(R.string.settings_toolbar) {
        SettingRow(R.string.settings_favorite_count) {
            ChoiceMenu(
                options = AppSettings.FAVORITE_COUNTS,
                selected = settings.favoriteCount,
                label = { it.toString() },
                onSelect = onFavoriteCount,
            )
        }
        SwitchRow(R.string.settings_ruler_button, settings.showRulerButton, onShowRulerButton)
    }
}

@Composable
private fun StylusSettings(
    settings: AppSettings,
    onButtonMode: (StylusButtonMode) -> Unit,
    onScribbleToErase: (Boolean) -> Unit,
) {
    Section(R.string.settings_stylus) {
        SettingRow(R.string.settings_stylus_buttons) {
            ChoiceMenu(
                options = StylusButtonMode.entries,
                selected = settings.stylusButtonMode,
                label = { stringResource(it.label) },
                onSelect = onButtonMode,
            )
        }
        SwitchRow(R.string.settings_scribble, settings.scribbleToErase, onScribbleToErase)
    }
}

@Composable
private fun NewNotebookSettings(
    settings: AppSettings,
    onFormat: (PageFormat) -> Unit,
    onOrientation: (PageOrientation) -> Unit,
    onBackground: (PageBackground) -> Unit,
) {
    Section(R.string.settings_new_notebooks) {
        SettingRow(R.string.settings_default_format) {
            ChoiceMenu(
                options = PageFormat.PRESETS,
                selected = settings.defaultFormat,
                label = { stringResource(it.label) },
                onSelect = onFormat,
            )
            ChoiceMenu(
                options = PageOrientation.entries,
                selected = settings.defaultOrientation,
                label = { stringResource(it.label) },
                onSelect = onOrientation,
            )
        }
        SettingRow(R.string.settings_default_background) {
            ChoiceMenu(
                options = PageBackground.entries,
                selected = settings.defaultBackground,
                label = { stringResource(it.label) },
                onSelect = onBackground,
            )
        }
    }
}

@Composable
private fun ExportSettings(settings: AppSettings, onStrokeStyle: (PdfStrokeStyle) -> Unit) {
    Section(R.string.settings_export) {
        SettingRow(R.string.settings_pdf_strokes) {
            ChoiceMenu(
                options = PdfStrokeStyle.entries,
                selected = settings.pdfStrokeStyle,
                label = { stringResource(it.label) },
                onSelect = onStrokeStyle,
            )
        }
    }
}

@Composable
internal fun Section(@StringRes title: Int, content: @Composable () -> Unit) {
    Text(
        text = stringResource(title),
        modifier =
            Modifier.padding(
                top = dimensionResource(R.dimen.spacing_32),
                bottom = dimensionResource(R.dimen.spacing_8),
            ),
        style = MaterialTheme.typography.titleMedium,
    )
    HorizontalDivider()
    content()
}

/** A setting: its name, then its [control] at the end of the row. */
@Composable
internal fun SettingRow(
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    control: @Composable () -> Unit,
) {
    Row(
        modifier =
            modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.settings_row_height)),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(label),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        control()
    }
}

/** A setting that is on or off. The whole row can be touched. */
@Composable
internal fun SwitchRow(@StringRes label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(
        label = label,
        modifier =
            Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    ) {
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun LoadError(onRetry: () -> Unit) {
    Column(
        modifier = Modifier.padding(top = dimensionResource(R.dimen.spacing_32)),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
    ) {
        Text(
            text = stringResource(R.string.settings_load_error),
            style = MaterialTheme.typography.bodyLarge,
        )
        OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

@get:StringRes
private val ThemeMode.label: Int
    get() =
        when (this) {
            ThemeMode.LIGHT -> R.string.theme_light
            ThemeMode.DARK -> R.string.theme_dark
            ThemeMode.SYSTEM -> R.string.theme_system
        }

@get:StringRes
private val StylusButtonMode.label: Int
    get() =
        when (this) {
            StylusButtonMode.HOLD -> R.string.stylus_button_hold
            StylusButtonMode.PRESS -> R.string.stylus_button_press
        }

@get:StringRes
private val PdfStrokeStyle.label: Int
    get() =
        when (this) {
            PdfStrokeStyle.OUTLINE -> R.string.pdf_strokes_outline
            PdfStrokeStyle.LINE -> R.string.pdf_strokes_line
        }

@PreviewLightDark
@Composable
private fun SettingsPreview() {
    val settings = AppSettings()
    AppTheme {
        SettingsFrame(remember { SnackbarHostState() }, onBack = {}) {
            AppearanceSettings(settings, onTheme = {})
            ToolbarSettings(settings, onFavoriteCount = {}, onShowRulerButton = {})
            StylusSettings(settings, onButtonMode = {}, onScribbleToErase = {})
            NewNotebookSettings(settings, onFormat = {}, onOrientation = {}, onBackground = {})
            ExportSettings(settings, onStrokeStyle = {})
            BackupSettingsSample()
        }
    }
}
