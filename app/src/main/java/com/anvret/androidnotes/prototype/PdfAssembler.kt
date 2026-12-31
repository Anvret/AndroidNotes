package com.anvret.androidnotes.prototype

import com.anvret.androidnotes.model.PageSize
import java.io.File
import java.io.IOException

const val MM_PER_POINT = 25.4f / 72

/** A page of the exported file. */
sealed interface ExportedPage {
    /** From the bottom to the top. The list is asked for once, when the page is written. */
    val ink: () -> List<InkShape>
}

/** A handwritten page. */
class PaperPage(val size: PageSize, override val ink: () -> List<InkShape>) : ExportedPage

/** The page [index] (from 0) of an imported PDF. */
class PdfPage(val source: File, val index: Int, override val ink: () -> List<InkShape>) :
    ExportedPage

/** The PDF is encrypted: v2 refuses it. */
open class EncryptedPdfException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

/** The PDF needs a password to be opened. */
class PasswordNeededException(cause: Throwable? = null) :
    EncryptedPdfException("The PDF needs a password", cause)

/** The PDF opens, but its author forbids changing it (owner password). */
class ChangesForbiddenException : EncryptedPdfException("The PDF forbids changes")

/** Puts pages of several PDFs, handwritten pages and ink in one file. Slow: never on main. */
interface PdfAssembler {
    val name: String

    /** The pages of a PDF. Fails like [assemble] when it cannot be used. */
    @Throws(IOException::class) fun read(source: File): List<PdfPageBox>

    /**
     * @param onPage called after each page, with the number of pages done
     * @throws EncryptedPdfException when a source needs a password, or can only be read
     * @throws IOException when a source is damaged, or when [output] cannot be written
     */
    @Throws(IOException::class)
    fun assemble(pages: List<ExportedPage>, output: File, onPage: (Int) -> Unit = {})
}
