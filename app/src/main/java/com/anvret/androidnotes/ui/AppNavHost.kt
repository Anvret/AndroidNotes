package com.anvret.androidnotes.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.anvret.androidnotes.AppContainer
import com.anvret.androidnotes.ui.library.LibraryScreen
import com.anvret.androidnotes.ui.library.LibraryViewModel
import com.anvret.androidnotes.ui.notebook.NotebookScreen
import com.anvret.androidnotes.ui.notebook.NotebookViewModel
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable data object LibraryRoute

/** [notebookId] is the text of a UUID: routes only carry simple types. */
@Serializable data class NotebookRoute(val notebookId: String)

/** The screens of the app. The only place that knows both the routes and the [container]. */
@Composable
fun AppNavHost(container: AppContainer) {
    val navController = rememberNavController()
    // Always goes to the library, so a double tap on a back button cannot leave it too.
    val backToLibrary: () -> Unit = {
        navController.popBackStack<LibraryRoute>(inclusive = false)
    }

    NavHost(navController, startDestination = LibraryRoute) {
        composable<LibraryRoute> {
            LibraryScreen(
                viewModel =
                    viewModel {
                        LibraryViewModel(
                            container.notebookRepository,
                            container.thumbnailRepository,
                        )
                    },
                onOpenNotebook = { id ->
                    navController.navigate(NotebookRoute(id.toString())) { launchSingleTop = true }
                },
            )
        }
        composable<NotebookRoute> { entry ->
            val notebookId = UUID.fromString(entry.toRoute<NotebookRoute>().notebookId)
            NotebookScreen(
                viewModel =
                    viewModel { NotebookViewModel(notebookId, container.notebookRepository) },
                onBack = backToLibrary,
            )
        }
    }
}
