package com.anvret.androidnotes.ui.export

import com.anvret.androidnotes.export.ExportStep
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfExportTest {
    private var shown: PdfExportUiState? = null
    private val export = PdfExport(CoroutineScope(Dispatchers.Unconfined)) { shown = it }

    @Test
    fun `an export that fails after it was cancelled does not touch the next one`() {
        val diskIsFull = CompletableDeferred<Unit>()
        export.start(
            flow {
                // A write cannot be interrupted.
                withContext(NonCancellable) { diskIsFull.await() }
                throw IOException("full")
            },
        )
        export.close()
        val canGoOn = CompletableDeferred<Unit>()
        export.start(
            flow {
                canGoOn.await()
                emit(ExportStep.Drawing(1, 2))
            },
        )

        diskIsFull.complete(Unit)
        assertEquals(PdfExportUiState.Running(), shown)

        canGoOn.complete(Unit)
        assertEquals(PdfExportUiState.Running(1, 2), shown)
    }

    @Test
    fun `the images that miss are told`() {
        export.start(flow { emit(ExportStep.Done("uri", missingImages = 2)) })
        assertEquals(PdfExportUiState.Saved("uri", missingImages = 2), shown)
    }
}
