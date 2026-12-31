package com.anvret.androidnotes.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PdfStrokeStyle
import com.anvret.androidnotes.model.StylusButtonMode
import com.anvret.androidnotes.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    /** Null until they are loaded. */
    val settings: AppSettings? = null,
    /** The settings could not be read. The user can try again. */
    val loadFailed: Boolean = false,
    /** The last change was not saved, until [SettingsViewModel.onErrorShown]. */
    val saveFailed: Boolean = false,
)

class SettingsViewModel(private val repository: SettingsRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    init {
        load()
    }

    /** Reads the settings and follows their changes. Called again to retry after a failure. */
    fun load() {
        loading?.cancel()
        _uiState.update { it.copy(loadFailed = false) }
        loading = viewModelScope.launch {
            try {
                repository.settings.collect { settings ->
                    _uiState.update { it.copy(settings = settings) }
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(loadFailed = true) }
            }
        }
    }

    /** Keeps [count] inside [AppSettings.FAVORITE_COUNTS]. */
    fun setFavoriteCount(count: Int) = change {
        it.copy(favoriteCount = count.coerceIn(AppSettings.FAVORITE_COUNTS))
    }

    fun setShowRulerButton(show: Boolean) = change { it.copy(showRulerButton = show) }

    fun setStylusButtonMode(mode: StylusButtonMode) = change { it.copy(stylusButtonMode = mode) }

    fun setScribbleToErase(enabled: Boolean) = change { it.copy(scribbleToErase = enabled) }

    fun setTheme(theme: ThemeMode) = change { it.copy(theme = theme) }

    fun setDefaultFormat(format: PageFormat) = change { it.copy(defaultFormat = format) }

    fun setDefaultOrientation(orientation: PageOrientation) = change {
        it.copy(defaultOrientation = orientation)
    }

    fun setDefaultBackground(background: PageBackground) = change {
        it.copy(defaultBackground = background)
    }

    fun setPdfStrokeStyle(style: PdfStrokeStyle) = change { it.copy(pdfStrokeStyle = style) }

    fun onErrorShown() = _uiState.update { it.copy(saveFailed = false) }

    private fun change(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            try {
                repository.update(transform)
            } catch (_: IOException) {
                _uiState.update { it.copy(saveFailed = true) }
            }
        }
    }
}
