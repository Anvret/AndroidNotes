package com.anvret.androidnotes.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.anvret.androidnotes.AppContainer
import com.anvret.androidnotes.ui.library.BackupOfferViewModel
import com.anvret.androidnotes.ui.library.LibraryScreen
import com.anvret.androidnotes.ui.library.LibraryViewModel
import com.anvret.androidnotes.ui.notebook.NotebookScreen
import com.anvret.androidnotes.ui.notebook.NotebookViewModel
import com.anvret.androidnotes.ui.settings.BackupViewModel
import com.anvret.androidnotes.ui.settings.SettingsScreen
import com.anvret.androidnotes.ui.settings.SettingsViewModel
import com.anvret.androidnotes.ui.trash.TrashScreen
import com.anvret.androidnotes.ui.trash.TrashViewModel
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable data object LibraryRoute

/** [notebookId] is the text of a UUID: routes only carry simple types. */
@Serializable data class NotebookRoute(val notebookId: String)

@Serializable data object SettingsRoute

@Serializable data object TrashRoute

/** The screens of the app. The only place that knows both the routes and the [container]. */
@Composable
fun AppNavHost(container: AppContainer) {
    val navController = rememberNavController()
    // Always goes to the library, so a double tap on a back button cannot leave it too.
    val backToLibrary: () -> Unit = {
        navController.popBackStack<LibraryRoute>(inclusive = false)
    }
    val openSection: (LibrarySection) -> Unit = { section ->
        when (section) {
            LibrarySection.DOCUMENTS -> backToLibrary()
            LibrarySection.TRASH -> navController.navigate(TrashRoute) { launchSingleTop = true }
        }
    }

    NavHost(navController, startDestination = LibraryRoute) {
        composable<LibraryRoute> {
            SidebarLayout(selected = LibrarySection.DOCUMENTS, onSelect = openSection) {
                LibraryScreen(
                    viewModel =
                        viewModel {
                            LibraryViewModel(
                                container.notebookRepository,
                                container.settingsRepository,
                                container.thumbnailRepository,
                                container.notebookExporter,
                                container.openNotebooks,
                            )
                        },
                    backupOfferViewModel =
                        viewModel {
                            BackupOfferViewModel(
                                container.backupRepository,
                                container.autoBackupRepository,
                            )
                        },
                    onOpenNotebook = { id ->
                        navController.navigate(NotebookRoute(id.toString())) {
                            launchSingleTop = true
                        }
                    },
                    onOpenSettings = {
                        navController.navigate(SettingsRoute) { launchSingleTop = true }
                    },
                )
            }
        }
        composable<TrashRoute> {
            SidebarLayout(selected = LibrarySection.TRASH, onSelect = openSection) {
                TrashScreen(
                    viewModel {
                        TrashViewModel(container.notebookRepository, container.trashPurge)
                    },
                )
            }
        }
        composable<NotebookRoute> { entry ->
            val notebookId = UUID.fromString(entry.toRoute<NotebookRoute>().notebookId)
            NotebookScreen(
                viewModel =
                    viewModel {
                        NotebookViewModel(
                            notebookId,
                            container.notebookRepository,
                            container.thumbnailRepository,
                            container.settingsRepository,
                            container.toolbarRepository,
                            container.toolSettingsRepository,
                            container.strokeRepository,
                            container.openNotebooks,
                            container.notebookExporter,
                            container.deviceIdStore::get,
                        )
                    },
                onBack = backToLibrary,
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                viewModel = viewModel { SettingsViewModel(container.settingsRepository) },
                backupViewModel =
                    viewModel {
                        BackupViewModel(container.backupRepository, container.autoBackupRepository)
                    },
                onBack = backToLibrary,
            )
        }
    }
}
