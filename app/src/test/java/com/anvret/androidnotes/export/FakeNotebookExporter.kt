package com.anvret.androidnotes.export

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Its exports do what the test sends to [steps]. Close it with an exception to make them fail. */
class FakeNotebookExporter : NotebookExporter {
    val steps = Channel<ExportStep>(Channel.UNLIMITED)

    /** The notebook and the page, in the order of the calls. */
    val requests = mutableListOf<Pair<UUID, UUID?>>()
    var isCancelled = false
        private set

    override fun export(notebookId: UUID, pageId: UUID?): Flow<ExportStep> = flow {
        requests += notebookId to pageId
        try {
            for (step in steps) emit(step)
        } catch (e: CancellationException) {
            isCancelled = true
            throw e
        }
    }
}
