package com.anvret.androidnotes.prototype

import android.content.Context
import com.lowagie.text.Document
import com.lowagie.text.DocumentException
import com.lowagie.text.exceptions.BadPasswordException
import com.lowagie.text.pdf.PdfArray
import com.lowagie.text.pdf.PdfCopy
import com.lowagie.text.pdf.PdfDictionary
import com.lowagie.text.pdf.PdfIndirectReference
import com.lowagie.text.pdf.PdfName
import com.lowagie.text.pdf.PdfNumber
import com.lowagie.text.pdf.PdfObject
import com.lowagie.text.pdf.PdfReader
import com.lowagie.text.pdf.PdfRectangle
import com.lowagie.text.pdf.PdfStream
import java.io.File
import java.io.IOException

fun openPdfAssembler(@Suppress("UNUSED_PARAMETER") context: Context?): PdfAssembler? =
    OpenPdfAssembler()


/** With OpenPDF 2.0 (LGPL 2.1 or MPL 2.0). */
class OpenPdfAssembler : PdfAssembler {
    override val name = "OpenPDF"

    override fun read(source: File): List<PdfPageBox> = translatingErrors {
        val reader = open(source)
        try {
            checkChangesAllowed(reader)
            List(reader.numberOfPages) { boxOf(reader.getPageN(it + 1)) }
        } finally {
            reader.safeFile.close()
        }
    }

    override fun assemble(pages: List<ExportedPage>, output: File, onPage: (Int) -> Unit) {
        val readers = HashMap<File, PdfReader>()
        translatingErrors {
            try {
                for (page in pages) {
                    if (page !is PdfPage || page.source in readers) continue
                    val reader = open(page.source)
                    readers[page.source] = reader
                    checkChangesAllowed(reader)
                    // The names are kept in the catalog, which is not copied.
                    reader.consolidateNamedDestinations()
                }
                output.outputStream().buffered().use { out ->
                    val document = Document()
                    val copy = PdfCopy(document, out)
                    copy.setFullCompression()
                    document.open()
                    val alphas = Alphas(copy)
                    val exported =
                        pages.filterIsInstance<PdfPage>().groupBy({ it.source }) {
                            readers.getValue(it.source).getPageOrigRef(it.index + 1).number
                        }.mapValues { it.value.toSet() }
                    val blank = PdfReader(RawPdf().apply { addPage("/MediaBox [0 0 1 1]", "") }.bytes())
                    for ((index, page) in pages.withIndex()) {
                        when (page) {
                            is PaperPage -> addPaper(copy, blank, page, alphas)
                            is PdfPage ->
                                addPdfPage(copy, readers, page, exported.getValue(page.source), alphas)
                        }
                        onPage(index + 1)
                    }
                    document.close()
                }
            } finally {
                // PdfReader.close does nothing for a reader that read all the objects.
                readers.values.forEach { it.safeFile.close() }
            }
        }
    }

    /**
     * The blank pages of PdfCopy cannot be given a content, so each handwritten page is a copy of
     * the page of [blank], changed.
     */
    private fun addPaper(copy: PdfCopy, blank: PdfReader, page: PaperPage, alphas: Alphas) {
        val width = page.size.widthMm / MM_PER_POINT
        val height = page.size.heightMm / MM_PER_POINT
        val box = PdfPageBox(0.0, 0.0, width.toDouble(), height.toDouble(), 0, 1.0)
        val content = InkContent(page.ink(), page.size, box.mmToPage())
        val dictionary = blank.getPageN(1)
        dictionary.put(PdfName.MEDIABOX, PdfRectangle(width, height))
        dictionary.put(PdfName.CONTENTS, copy.addStream(content.bytes))
        dictionary.put(PdfName.RESOURCES, resourcesWith(null, content, alphas))
        copy.addPage(copy.getImportedPage(blank, 1))
    }

    private fun addPdfPage(
        copy: PdfCopy,
        readers: Map<File, PdfReader>,
        page: PdfPage,
        exported: Set<Int>,
        alphas: Alphas,
    ) {
        val reader = readers.getValue(page.source)
        val number = page.index + 1
        val dictionary = reader.getPageN(number)
        val box = boxOf(dictionary)
        val content = InkContent(page.ink(), box.sizeMm, box.mmToPage())
        val changed = listOf(PdfName.CONTENTS, PdfName.RESOURCES, PdfName.ANNOTS)
        val before = changed.map(dictionary::get)
        dictionary.put(PdfName.CONTENTS, wrapped(copy, dictionary, content.bytes))
        dictionary.put(
            PdfName.RESOURCES,
            resourcesWith(dictionary.getAsDict(PdfName.RESOURCES), content, alphas),
        )
        keptAnnotations(dictionary, exported)?.let {
            dictionary.put(PdfName.ANNOTS, it)
        }
        copy.addPage(copy.getImportedPage(reader, number))
        // The same page can be in the notebook twice, with other ink.
        changed.zip(before) { key, value ->
            if (value == null) dictionary.remove(key) else dictionary.put(key, value)
        }
    }

    /** The original content first, unable to change how the ink is drawn. */
    private fun wrapped(copy: PdfCopy, page: PdfDictionary, ink: ByteArray): PdfArray {
        val contents = PdfArray()
        contents.add(copy.addStream("q\n".toByteArray()))
        when (val old = PdfReader.getPdfObject(page.get(PdfName.CONTENTS))) {
            is PdfArray -> old.elements.forEach(contents::add)
            null -> Unit
            else -> contents.add(page.get(PdfName.CONTENTS))
        }
        contents.add(copy.addStream("\nQ\n".toByteArray() + ink))
        return contents
    }

    private fun resourcesWith(
        old: PdfDictionary?,
        content: InkContent,
        alphas: Alphas,
    ): PdfDictionary {
        val resources = PdfDictionary()
        old?.let(resources::merge)
        val states = PdfDictionary()
        old?.getAsDict(PdfName.EXTGSTATE)?.let(states::merge)
        for (alpha in content.alphas) {
            states.put(PdfName(InkContent.alphaName(alpha)), alphas.reference(alpha))
        }
        resources.put(PdfName.EXTGSTATE, states)
        return resources
    }

    /**
     * Without the links to pages that are not exported. Null when there is nothing to remove.
     *
     * @param exported the object numbers of the exported pages of this file
     */
    private fun keptAnnotations(
        page: PdfDictionary,
        exported: Set<Int>,
    ): PdfArray? {
        val annotations = page.getAsArray(PdfName.ANNOTS) ?: return null
        val kept = PdfArray()
        for (annotation in annotations.elements) {
            val target = targetPage(PdfReader.getPdfObject(annotation) as? PdfDictionary)
            if (target == null || target in exported) kept.add(annotation)
        }
        return kept.takeIf { it.size() < annotations.size() }
    }

    /** The object number of the page a link of the same document goes to. */
    private fun targetPage(annotation: PdfDictionary?): Int? {
        val destination =
            annotation?.getAsArray(PdfName.DEST)
                ?: annotation?.getAsDict(PdfName.A)?.getAsArray(PdfName.D)
                ?: return null
        val page = destination.elements.firstOrNull() as? PdfIndirectReference ?: return null
        return page.number
    }

    private fun boxOf(page: PdfDictionary): PdfPageBox =
        PdfPageBox.of(
            media = numbers(page.getAsArray(PdfName.MEDIABOX)) ?: LETTER,
            crop = numbers(page.getAsArray(PdfName.CROPBOX)),
            rotate = page.getAsNumber(PdfName.ROTATE)?.intValue() ?: 0,
            userUnit = page.getAsNumber(PdfName("UserUnit"))?.doubleValue() ?: 1.0,
        )

    private fun numbers(box: PdfArray?): DoubleArray? {
        if (box == null || box.size() != 4) return null
        return DoubleArray(4) {
            (PdfReader.getPdfObject(box.getPdfObject(it)) as? PdfNumber)?.doubleValue()
                ?: return null
        }
    }

    /** Objects are read at once, but the streams (images, texts, fonts) stay in the file. */
    private fun open(source: File): PdfReader {
        // Read like any file: a mapped one stays open until the garbage collector passes.
        Document.plainRandomAccess = true
        return PdfReader(source.path)
    }

    private fun checkChangesAllowed(reader: PdfReader) {
        // isOpenedWithFullPermissions says yes by default, whatever the file says.
        if (reader.isEncrypted && !reader.isOwnerPasswordUsed) throw ChangesForbiddenException()
    }

    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
            block()
        } catch (e: BadPasswordException) {
            throw PasswordNeededException(e)
        } catch (e: NoClassDefFoundError) {
            // Without Bouncy Castle, OpenPDF cannot read any encrypted file, not even to say why.
            throw EncryptedPdfException("The PDF is encrypted", e)
        } catch (e: IOException) {
            throw e
        } catch (e: DocumentException) {
            throw IOException(e)
        } catch (e: RuntimeException) {
            // A damaged file ends in about any of them.
            throw IOException("Damaged PDF", e)
        }

    private companion object {
        val LETTER = doubleArrayOf(0.0, 0.0, 612.0, 792.0)
    }
}

/** One `ExtGState` per transparency for the whole file. */
private class Alphas(private val copy: PdfCopy) {
    private val references = HashMap<Int, PdfObject>()

    fun reference(alpha: Int): PdfObject =
        references.getOrPut(alpha) {
            val state = PdfDictionary(PdfName.EXTGSTATE)
            state.put(PdfName("ca"), PdfNumber(alpha / 255f))
            state.put(PdfName("CA"), PdfNumber(alpha / 255f))
            state.put(PdfName.BM, PdfName("Normal"))
            copy.addToBody(state).indirectReference
        }
}

private fun PdfCopy.addStream(bytes: ByteArray): PdfObject {
    val stream = PdfStream(bytes)
    stream.flateCompress(PdfStream.DEFAULT_COMPRESSION)
    return addToBody(stream).indirectReference
}
