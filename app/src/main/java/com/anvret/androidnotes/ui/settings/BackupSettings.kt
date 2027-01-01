package com.anvret.androidnotes.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anvret.androidnotes.R
import com.anvret.androidnotes.data.AutoBackupResult
import com.anvret.androidnotes.data.AutoBackupRun
import com.anvret.androidnotes.data.AutoBackupState
import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.BackupProgress
import com.anvret.androidnotes.data.BackupStatus
import com.anvret.androidnotes.data.BackupStep
import com.anvret.androidnotes.data.BackupTask
import com.anvret.androidnotes.data.InterruptedRestore
import com.anvret.androidnotes.data.LastBackup
import com.anvret.androidnotes.data.RestoreReport
import com.anvret.androidnotes.ui.theme.AppTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/** Any file: some apps do not know the type of a ZIP. What it is, is checked. */
private val ANY_FILE = arrayOf("*/*")

/** Where the backups go, the two actions, and what runs or has just ended. */
@Composable
internal fun BackupSettings(viewModel: BackupViewModel, snackbar: SnackbarHostState) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val folderError = stringResource(R.string.backup_folder_error)
    val settingError = stringResource(R.string.settings_save_error)
    LaunchedEffect(uiState.folderFailed, uiState.settingFailed) {
        val error =
            when {
                uiState.folderFailed -> folderError
                uiState.settingFailed -> settingError
                else -> null
            }
        if (error != null) {
            snackbar.showSnackbar(error)
            viewModel.onErrorShown()
        }
    }
    val folderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let { viewModel.chooseFolder(it.toString()) }
        }
    val filePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { viewModel.startRestore(it.toString()) }
        }
    val scope = rememberCoroutineScope()
    val pickerError = stringResource(R.string.backup_picker_error)
    val onNoPicker: () -> Unit = { scope.launch { snackbar.showSnackbar(pickerError) } }

    BackupContent(
        uiState = uiState,
        actions =
            BackupActions(
                onRetry = viewModel::load,
                onAutoBackup = viewModel::setAutoBackupEnabled,
                onChooseFolder = { folderPicker.launchOrElse(null, onNoPicker) },
                onBackUp = viewModel::startBackup,
                onRestore = { filePicker.launchOrElse(ANY_FILE, onNoPicker) },
                onResume = viewModel::resumeRestore,
                onForget = viewModel::forgetInterruptedRestore,
                onCancel = viewModel::cancel,
                onDismiss = viewModel::dismissResult,
            ),
    )
}

private fun <I> ManagedActivityResultLauncher<I, *>.launchOrElse(input: I, onMissing: () -> Unit) =
    try {
        launch(input)
    } catch (_: ActivityNotFoundException) {
        onMissing()
    }

private class BackupActions(
    val onRetry: () -> Unit = {},
    val onAutoBackup: (Boolean) -> Unit = {},
    val onChooseFolder: () -> Unit = {},
    val onBackUp: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onResume: (InterruptedRestore) -> Unit = {},
    val onForget: (InterruptedRestore) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

@Composable
private fun BackupContent(uiState: BackupUiState, actions: BackupActions) {
    Section(R.string.settings_backup) {
        val status = uiState.status
        if (uiState.loadFailed) {
            LoadError(actions.onRetry)
        } else if (status != null) {
            Folder(status, isEnabled = !uiState.isRunning, actions.onChooseFolder)
            uiState.autoBackup?.let { AutoBackupSetting(status, it, actions.onAutoBackup) }
        }
        Actions(uiState, actions)
        when (val task = uiState.task) {
            null -> {}
            is BackupTask.Running -> Progress(task, actions.onCancel)
            else -> Result(task, actions.onDismiss)
        }
        if (status != null && !uiState.isRunning) {
            for (interrupted in status.interruptedRestores) Interrupted(interrupted, actions)
        }
    }
}

@Composable
private fun Folder(status: BackupStatus, isEnabled: Boolean, onChoose: () -> Unit) {
    SettingRow(R.string.backup_folder) {
        OutlinedButton(onClick = onChoose, enabled = isEnabled) {
            Text(status.folderName ?: stringResource(R.string.backup_choose_folder))
        }
    }
    val lastBackup = status.lastBackup
    val text =
        when {
            status.folderName == null -> stringResource(R.string.backup_no_folder)
            status.isFolderMissing -> stringResource(R.string.backup_folder_missing)
            lastBackup == null -> stringResource(R.string.backup_none)
            else -> stringResource(R.string.backup_last, date(lastBackup.at))
        }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color =
            if (status.isFolderMissing) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The switch, then what the last run did. */
@Composable
private fun AutoBackupSetting(
    status: BackupStatus,
    state: AutoBackupState,
    onEnabled: (Boolean) -> Unit,
) {
    SwitchRow(R.string.auto_backup, state.isEnabled, onEnabled)
    val lastRun = state.lastRun
    if (lastRun == null) {
        Detail(stringResource(R.string.auto_backup_never))
    } else {
        LastAutoBackup(lastRun)
    }
    if (state.isEnabled && status.folderName == null) {
        Detail(stringResource(R.string.auto_backup_needs_folder))
    }
    Detail(stringResource(R.string.auto_backup_explanation))
}

@Composable
private fun LastAutoBackup(run: AutoBackupRun) {
    val at = date(run.at)
    when (run.result) {
        AutoBackupResult.DONE -> Detail(stringResource(R.string.auto_backup_last_done, at))
        AutoBackupResult.INCOMPLETE ->
            ErrorText(stringResource(R.string.auto_backup_last_incomplete, at))
        AutoBackupResult.FAILED -> {
            ErrorText(stringResource(R.string.auto_backup_last_failed, at))
            run.error?.let { ErrorText(stringResource(it.message(BackupTask.Kind.BACKUP))) }
        }
        AutoBackupResult.STARTED -> ErrorText(stringResource(R.string.auto_backup_last_started, at))
    }
}

@Composable
private fun Actions(uiState: BackupUiState, actions: BackupActions) {
    Buttons {
        Button(onClick = actions.onBackUp, enabled = uiState.canBackUp) {
            Text(stringResource(R.string.backup_now))
        }
        OutlinedButton(onClick = actions.onRestore, enabled = !uiState.isRunning) {
            Text(stringResource(R.string.backup_restore))
        }
    }
    Detail(stringResource(R.string.backup_explanation))
}

@Composable
private fun Progress(task: BackupTask.Running, onCancel: () -> Unit) {
    KeepScreenOn()
    val progress = task.progress
    Block {
        Text(
            if (task.isCancelling) stringResource(R.string.backup_cancelling)
            else progressText(progress),
        )
        if (progress.total > 0) {
            LinearProgressIndicator(
                progress = { (progress.done.toFloat() / progress.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Detail(
            stringResource(
                when (task.kind) {
                    BackupTask.Kind.BACKUP -> R.string.backup_keep_open
                    BackupTask.Kind.RESTORE -> R.string.restore_keep_open
                },
            ),
        )
        TextButton(onClick = onCancel, enabled = !task.isCancelling) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}

/** Android can stop the app once the screen is off. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun progressText(progress: BackupProgress): String {
    fun percent() = (progress.done * 100 / progress.total).coerceIn(0, 100).toInt()
    // The number of the one being done, not of those done.
    val number = (progress.done + 1).coerceAtMost(progress.total).toInt()
    val total = progress.total.toInt()
    return when (progress.step) {
        BackupStep.PREPARING -> stringResource(R.string.export_preparing)
        BackupStep.WRITING_PAGES -> stringResource(R.string.backup_writing_pages, number, total)
        BackupStep.WRITING_ASSETS -> stringResource(R.string.backup_writing_assets, number, total)
        BackupStep.CHECKING ->
            if (progress.total > 0) stringResource(R.string.backup_checking, percent())
            else stringResource(R.string.backup_checking_unknown)
        BackupStep.RESTORING_ASSETS ->
            stringResource(R.string.restore_writing_assets, number, total)
        BackupStep.RESTORING_PAGES -> stringResource(R.string.restore_writing_pages, number, total)
    }
}

@Composable
private fun Result(task: BackupTask, onDismiss: () -> Unit) {
    Block {
        when (task) {
            is BackupTask.Running -> {}
            is BackupTask.BackedUp -> {
                val report = task.report
                if (!report.isComplete) ErrorText(stringResource(R.string.backup_incomplete))
                Text(
                    pluralStringResource(
                        if (report.isComplete) R.plurals.backup_done
                        else R.plurals.backup_done_incomplete,
                        report.notebookCount,
                        report.notebookCount,
                        report.fileName,
                    ),
                )
                Notes(report.notes)
            }
            is BackupTask.Restored -> {
                val report = task.report
                val done =
                    pluralStringResource(
                        if (report.incomplete == null) R.plurals.restore_done
                        else R.plurals.restore_done_incomplete,
                        report.notebookCount,
                        report.notebookCount,
                    )
                report.incomplete?.let { error ->
                    ErrorText(done)
                    ErrorText(stringResource(error.message(BackupTask.Kind.RESTORE)))
                    ErrorText(stringResource(R.string.restore_incomplete))
                } ?: Text(done)
                Notes(report.notes)
            }
            is BackupTask.Failed -> {
                ErrorText(stringResource(task.error.message(task.kind)))
                val rest =
                    when {
                        task.kind == BackupTask.Kind.BACKUP -> R.string.backup_failed
                        task.isPartial -> R.string.restore_partial
                        task.wasResumed -> R.string.restore_resume_failed
                        else -> R.string.restore_unchanged
                    }
                Text(stringResource(rest))
            }
            BackupTask.RestoreCancelled -> {
                Text(stringResource(R.string.restore_cancelled))
                Text(stringResource(R.string.restore_partial))
            }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
    }
}

@Composable
private fun Notes(notes: List<BackupNote>) {
    val untitled = stringResource(R.string.notebook_untitled)
    val groups = remember(notes) { notes.grouped() }
    for (group in groups) {
        Column {
            Text(pluralStringResource(group.kind.message, group.count, group.count))
            Detail(group.notebookTitles.joinToString { it.ifBlank { untitled } })
        }
    }
}

@Composable
private fun Interrupted(restore: InterruptedRestore, actions: BackupActions) {
    Block {
        Text(stringResource(R.string.restore_interrupted, restore.fileName))
        Buttons {
            Button(onClick = { actions.onResume(restore) }) {
                Text(stringResource(R.string.restore_resume))
            }
            TextButton(onClick = { actions.onForget(restore) }) {
                Text(stringResource(R.string.restore_ignore))
            }
        }
    }
}

@Composable
private fun Block(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = dimensionResource(R.dimen.spacing_16)),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
    ) {
        content()
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.padding(vertical = dimensionResource(R.dimen.spacing_8)),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
    ) {
        content()
    }
}

@Composable
private fun Detail(text: String) =
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
private fun ErrorText(text: String) = Text(text, color = MaterialTheme.colorScheme.error)

@Composable
private fun date(epochMillis: Long): String {
    val pattern = stringResource(R.string.notebook_date_pattern)
    return remember(epochMillis, pattern) {
        // The app is only in French for now, whatever the language of the tablet.
        DateTimeFormatter.ofPattern(pattern, Locale.FRENCH)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMillis))
    }
}

@StringRes
private fun BackupError.message(kind: BackupTask.Kind): Int =
    when (this) {
        BackupError.NOT_A_BACKUP -> R.string.backup_error_not_a_backup
        BackupError.DAMAGED -> R.string.backup_error_damaged
        BackupError.NEWER -> R.string.backup_error_newer
        BackupError.FILE_UNREADABLE -> R.string.backup_error_unreadable
        BackupError.FOLDER_MISSING -> R.string.backup_folder_missing
        BackupError.FULL ->
            when (kind) {
                BackupTask.Kind.BACKUP -> R.string.backup_error_full
                BackupTask.Kind.RESTORE -> R.string.restore_error_full
            }
        BackupError.NOTHING_TO_SAVE -> R.string.backup_error_nothing
        BackupError.CHECK_FAILED -> R.string.backup_error_check
        BackupError.STORAGE ->
            when (kind) {
                BackupTask.Kind.BACKUP -> R.string.backup_error_storage
                BackupTask.Kind.RESTORE -> R.string.restore_error_storage
            }
    }

@get:PluralsRes
private val BackupNoteKind.message: Int
    get() =
        when (this) {
            BackupNoteKind.NOT_SAVED -> R.plurals.backup_note_not_saved
            BackupNoteKind.SAVED_AS_DAMAGED -> R.plurals.backup_note_saved_as_damaged
            BackupNoteKind.MISSING_ASSETS -> R.plurals.backup_note_missing_assets
            BackupNoteKind.DAMAGED_IN_BACKUP -> R.plurals.backup_note_damaged_in_backup
            BackupNoteKind.NOT_READABLE_HERE -> R.plurals.backup_note_not_readable_here
            BackupNoteKind.NOT_WRITTEN -> R.plurals.backup_note_not_written
            BackupNoteKind.BEING_DELETED -> R.plurals.backup_note_being_deleted
            BackupNoteKind.STILL_DELETED_PAGES -> R.plurals.backup_note_still_deleted
            BackupNoteKind.CUT_PAGES -> R.plurals.backup_note_cut
            BackupNoteKind.WAITS_FOR_CLOSE -> R.plurals.backup_note_waits_for_close
            BackupNoteKind.REPAIRED_PAGES -> R.plurals.backup_note_repaired
            BackupNoteKind.BACK_AS_COPY -> R.plurals.backup_note_back_as_copy
            BackupNoteKind.MOVED_TO_TRASH -> R.plurals.backup_note_moved_to_trash
            BackupNoteKind.DELETION_REFUSED -> R.plurals.backup_note_deletion_refused
        }

@Composable
internal fun BackupSettingsSample() {
    val status = BackupStatus("Sauvegardes", lastBackup = LastBackup(0, "AndroidNotes.zip", false))
    val auto = AutoBackupState(lastRun = AutoBackupRun(0, AutoBackupResult.DONE))
    BackupContent(BackupUiState(status, auto), BackupActions())
}

@PreviewLightDark
@Composable
private fun BackupSettingsPreview() {
    val notes =
        listOf(
            BackupNote(BackupNoteKind.BACK_AS_COPY, "Maths"),
            BackupNote(BackupNoteKind.STILL_DELETED_PAGES, "Physique", 2),
        )
    val status = BackupStatus("Sauvegardes", isFolderMissing = true)
    AppTheme {
        Column {
            BackupContent(
                BackupUiState(
                    status,
                    AutoBackupState(
                        lastRun =
                            AutoBackupRun(0, AutoBackupResult.FAILED, BackupError.FOLDER_MISSING),
                    ),
                    task = BackupTask.Restored(RestoreReport(4, notes)),
                ),
                BackupActions(),
            )
            BackupContent(
                BackupUiState(
                    BackupStatus(),
                    task =
                        BackupTask.Running(
                            BackupTask.Kind.BACKUP,
                            BackupProgress(BackupStep.WRITING_PAGES, 4, 9),
                        ),
                ),
                BackupActions(),
            )
        }
    }
}
