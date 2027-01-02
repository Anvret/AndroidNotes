package com.anvret.androidnotes.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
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

/**
 * No fade when the settings close: above the screen that comes back, they would take the first
 * stroke meant for it. Null is the usual fade.
 */
private val enterFromSettings: PopTransition<EnterTransition?> = {
    if (closesSettings()) EnterTransition.None else null
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.closesSettings() =
    initialState.destination.hasRoute<SettingsRoute>()

private const val BACK_GESTURE_STIFFNESS = 1600f
private const val BACK_GESTURE_SCALE = 0.7f

private typealias PopTransition<T> = AnimatedContentTransitionScope<NavBackStackEntry>.() -> T

/** The screens of the app. The only place that knows both the routes and the [container]. */
@Composable
fun AppNavHost(container: AppContainer) {
    val navController = rememberNavController()
    // Always goes to the library, so a double tap on a back button cannot leave it too.
    val backToLibrary: () -> Unit = {
        navController.popBackStack<LibraryRoute>(inclusive = false)
    }
    // Over the screen that asks, once: not if it is already going away.
    val openSettings: (NavBackStackEntry) -> Unit = { from ->
        if (navController.currentBackStackEntry?.id == from.id) {
            navController.navigate(SettingsRoute)
        }
    }
    val openSection: (LibrarySection) -> Unit = { section ->
        when (section) {
            LibrarySection.DOCUMENTS -> backToLibrary()
            LibrarySection.TRASH -> navController.navigate(TrashRoute) { launchSingleTop = true }
        }
    }

    NavHost(
        navController,
        startDestination = LibraryRoute,
        // The back gesture of Android has its own transitions, which only the NavHost can set. As
        // above for the settings; the others are the defaults of the library, which are not public.
        predictivePopEnterTransition = {
            if (closesSettings()) EnterTransition.None
            else fadeIn(spring(stiffness = BACK_GESTURE_STIFFNESS))
        },
        predictivePopExitTransition = {
            if (closesSettings()) ExitTransition.None
            else scaleOut(targetScale = BACK_GESTURE_SCALE)
        },
    ) {
        composable<LibraryRoute>(popEnterTransition = enterFromSettings) { entry ->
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
                    onOpenSettings = { openSettings(entry) },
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
        composable<NotebookRoute>(popEnterTransition = enterFromSettings) { entry ->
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
                            container.assetRepository,
                            container.imageImporter,
                            container.openNotebooks,
                            container.notebookExporter,
                            container.deviceIdStore::get,
                        )
                    },
                onBack = backToLibrary,
                onOpenSettings = { openSettings(entry) },
            )
        }
        composable<SettingsRoute>(popExitTransition = { ExitTransition.None }) {
            SettingsScreen(
                viewModel = viewModel { SettingsViewModel(container.settingsRepository) },
                backupViewModel =
                    viewModel {
                        BackupViewModel(container.backupRepository, container.autoBackupRepository)
                    },
                // To the library or the notebook. A second tap finds no settings to close.
                onBack = { navController.popBackStack<SettingsRoute>(inclusive = true) },
            )
        }
    }
}
