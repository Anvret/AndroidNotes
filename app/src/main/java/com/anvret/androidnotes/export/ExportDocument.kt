package com.anvret.androidnotes.export

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import java.io.Closeable
import java.io.OutputStream

/** The file being made, apart from [PdfNotebookExporter] so that this one is tested without PDF. */
interface ExportDocument : Closeable {
    /** @param strokes in drawing order; the deleted ones are not drawn */
    fun addPage(page: Page, strokes: List<Stroke>)

    /** Once all the pages are added. */
    fun writeTo(output: OutputStream)
}
