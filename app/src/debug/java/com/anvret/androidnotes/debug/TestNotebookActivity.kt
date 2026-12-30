package com.anvret.androidnotes.debug

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anvret.androidnotes.AndroidNotesApp
import com.anvret.androidnotes.MainActivity
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ui.CenteredMessage
import com.anvret.androidnotes.ui.theme.AppTheme

/** Makes the test notebook. Opened by a shortcut of the app icon, only in the debug build. */
class TestNotebookActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Android may stop the app once the screen is off.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val viewModel = viewModel { TestNotebookViewModel(generator()) }
                    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                    Box(Modifier.safeDrawingPadding()) {
                        TestNotebookScreen(
                            uiState = uiState,
                            pageCount = viewModel.pageCount,
                            onGenerate = viewModel::generate,
                            onOpenLibrary = ::openLibrary,
                        )
                    }
                }
            }
        }
    }

    private fun generator(): TestNotebookGenerator {
        val container = (application as AndroidNotesApp).container
        return TestNotebookGenerator(
            container.notebookRepository,
            container.strokeRepository,
            title = getString(R.string.test_notebook_name),
            incompleteTitle = getString(R.string.test_notebook_name_incomplete),
        )
    }

    /**
     * Leaving this screen cancels the work. The app starts again as from its icon, in an empty
     * task: otherwise the icon could later open a second library over the first.
     */
    private fun openLibrary() {
        startActivity(
            Intent.makeMainActivity(ComponentName(this, MainActivity::class.java))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        finish()
    }
}

@Composable
private fun TestNotebookScreen(
    uiState: TestNotebookUiState,
    pageCount: Int,
    onGenerate: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    CenteredMessage(stringResource(R.string.test_notebook_title)) {
        when (uiState) {
            TestNotebookUiState.Ready -> {
                Text(stringResource(R.string.test_notebook_explanation, pageCount))
                Button(onClick = onGenerate) { Text(stringResource(R.string.test_notebook_start)) }
            }
            is TestNotebookUiState.Running -> {
                Text(stringResource(R.string.test_notebook_progress, uiState.donePages, pageCount))
                LinearProgressIndicator(progress = { uiState.donePages / pageCount.toFloat() })
                TextButton(onClick = onOpenLibrary) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
            TestNotebookUiState.Done -> {
                Text(stringResource(R.string.test_notebook_done))
                Button(onClick = onOpenLibrary) {
                    Text(stringResource(R.string.test_notebook_open_library))
                }
            }
            TestNotebookUiState.Failed -> {
                Text(stringResource(R.string.test_notebook_failed))
                Button(onClick = onOpenLibrary) {
                    Text(stringResource(R.string.test_notebook_open_library))
                }
            }
        }
    }
}
