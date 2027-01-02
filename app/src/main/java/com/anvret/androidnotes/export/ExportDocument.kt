package com.anvret.androidnotes.export

import com.anvret.androidnotes.data.ImageFile
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import java.io.Closeable
import java.io.OutputStream

/** The file being made, apart from [PdfNotebookExporter] so that this one is tested without PDF. */
interface ExportDocument : Closeable {
    /**
     * @param images under the strokes, from the bottom to the top
     * @param strokes in drawing order; the deleted ones are not drawn
     * @return how many images could not be drawn: missing, damaged, or no memory for them
     */
    fun addPage(page: Page, images: List<ImageFile>, strokes: List<Stroke>): Int

    /** Once all the pages are added. */
    fun writeTo(output: OutputStream)
}
