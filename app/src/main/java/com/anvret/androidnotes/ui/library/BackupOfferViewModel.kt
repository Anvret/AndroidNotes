package com.anvret.androidnotes.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.AutoBackupRepository
import com.anvret.androidnotes.data.BackupRepository
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BackupOfferUiState(
    /** The offer to choose a folder for the automatic backup is shown. */
    val isShown: Boolean = false,
    /** The folder chosen could not be kept: the offer is shown again with this message. */
    val folderFailed: Boolean = false,
)

/**
 * Offers once to choose the folder of the automatic backup (docs/v2.md): while there is no folder
 * and it was never offered. Any answer counts, a picker closed without a folder too; the settings
 * can choose one later.
 */
class BackupOfferViewModel(
    private val backups: BackupRepository,
    private val autoBackups: AutoBackupRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(BackupOfferUiState())
    val uiState: StateFlow<BackupOfferUiState> = _uiState.asStateFlow()

    /** While the picker is open, and once answered in this session. */
    private val isHidden = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            try {
                combine(autoBackups.state, backups.hasFolder, isHidden) { state, hasFolder, hidden
                        ->
                        !state.wasFolderOffered && !hasFolder && !hidden
                    }
                    .collect { isShown -> _uiState.update { it.copy(isShown = isShown) } }
            } catch (_: IOException) {
                // Not offered: the settings still let the user choose a folder.
                _uiState.update { it.copy(isShown = false) }
            }
        }
    }

    /** The user wants to choose a folder: the picker opens. */
    fun onChoose() {
        isHidden.value = true
        _uiState.update { it.copy(folderFailed = false) }
    }

    /**
     * What the picker returned.
     *
     * @param uri null if it was closed without a folder
     */
    fun onPicked(uri: String?) {
        viewModelScope.launch {
            if (uri != null) {
                try {
                    backups.chooseFolder(uri)
                } catch (_: IOException) {
                    _uiState.update { it.copy(folderFailed = true) }
                    isHidden.value = false
                    return@launch
                }
            }
            setOffered()
        }
    }

    /** The user does not want it now. Not shown again, even if that cannot be saved. */
    fun onLater() {
        isHidden.value = true
        viewModelScope.launch { setOffered() }
    }

    private suspend fun setOffered() {
        try {
            autoBackups.setFolderOffered()
        } catch (_: IOException) {
            // Offered again at the next launch, at worst.
        }
    }
}
