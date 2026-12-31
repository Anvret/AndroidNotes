package com.anvret.androidnotes.prototype

import android.content.Context
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.File
import java.io.IOException

fun pdfBoxAssembler(context: Context?): PdfAssembler? {
    if (context != null) PDFBoxResourceLoader.init(context)
    return PdfBoxAssembler(context?.cacheDir)
}


/**
 * With PdfBox-Android 2.0.27.0 (Apache 2.0).
 *
 * @param tempFolder for what does not have to stay in memory
 */
class PdfBoxAssembler(private val tempFolder: File?) : PdfAssembler {
    override val name = "PdfBox-Android"

    override fun read(source: File): List<PdfPageBox> = translatingErrors {
        open(source).use { document ->
            checkChangesAllowed(document)
            document.pages.map(::boxOf)
        }
    }

    override fun assemble(pages: List<ExportedPage>, output: File, onPage: (Int) -> Unit) {
        val sources = HashMap<File, PDDocument>()
        translatingErrors {
            try {
                for (page in pages) {
                    if (page !is PdfPage || page.source in sources) continue
                    val document = open(page.source)
                    sources[page.source] = document
                    checkChangesAllowed(document)
                }
                PDDocument(memory()).use { target ->
                    // The first copy of each original page: links go there.
                    val copies = HashMap<COSDictionary, PDPage>()
                    val added = pages.mapIndexed { index, page ->
                        when (page) {
                            is PaperPage -> addPaper(target, page)
                            is PdfPage -> addPdfPage(target, sources, page, copies)
                        }.also { onPage(index + 1) }
                    }
                    for ((page, copy) in pages.zip(added)) {
                        if (page is PdfPage) {
                            moveLinks(sources.getValue(page.source), copy, copies)
                        }
                    }
                    target.save(output)
                }
            } finally {
                sources.values.forEach(PDDocument::close)
            }
        }
    }

    private fun addPaper(target: PDDocument, page: PaperPage): PDPage {
        val size =
            PDRectangle(page.size.widthMm / MM_PER_POINT, page.size.heightMm / MM_PER_POINT)
        val copy = PDPage(size)
        target.addPage(copy)
        val content = InkContent(page.ink(), page.size, boxOf(copy).mmToPage())
        copy.cosObject.setItem(COSName.CONTENTS, stream(target, content.bytes))
        addAlphas(copy, null, content)
        return copy
    }

    private fun addPdfPage(
        target: PDDocument,
        sources: Map<File, PDDocument>,
        page: PdfPage,
        copies: MutableMap<COSDictionary, PDPage>,
    ): PDPage {
        val original = sources.getValue(page.source).getPage(page.index)
        // PDDocument.importPage copies the content in memory: here it stays in its file.
        val copy = PDPage(COSDictionary(original.cosObject))
        copy.cosObject.removeItem(COSName.PARENT)
        // They may come from the parents of the page.
        copy.mediaBox = original.mediaBox
        copy.cropBox = original.cropBox
        copy.rotation = original.rotation
        target.addPage(copy)
        copies.putIfAbsent(original.cosObject, copy)

        val box = boxOf(original)
        val content = InkContent(page.ink(), box.sizeMm, box.mmToPage())
        val contents = COSArray()
        contents.add(stream(target, "q\n".toByteArray()))
        when (val old = original.cosObject.getDictionaryObject(COSName.CONTENTS)) {
            is COSArray -> old.forEach(contents::add)
            null -> Unit
            else -> contents.add(original.cosObject.getItem(COSName.CONTENTS))
        }
        contents.add(stream(target, "\nQ\n".toByteArray() + content.bytes))
        copy.cosObject.setItem(COSName.CONTENTS, contents)
        addAlphas(copy, original.resources?.cosObject, content)
        return copy
    }

    private fun stream(target: PDDocument, bytes: ByteArray): COSBase =
        PDStream(target, bytes.inputStream(), COSName.FLATE_DECODE).cosObject

    private fun addAlphas(page: PDPage, old: COSDictionary?, content: InkContent) {
        val resources = if (old == null) COSDictionary() else COSDictionary(old)
        val oldStates = resources.getDictionaryObject(COSName.EXT_G_STATE) as? COSDictionary
        val states = if (oldStates == null) COSDictionary() else COSDictionary(oldStates)
        for (alpha in content.alphas) {
            val state = COSDictionary()
            state.setItem(COSName.TYPE, COSName.EXT_G_STATE)
            state.setItem(COSName.CA_NS, COSFloat(alpha / 255f))
            state.setItem(COSName.CA, COSFloat(alpha / 255f))
            states.setItem(COSName.getPDFName(InkContent.alphaName(alpha)), state)
        }
        resources.setItem(COSName.EXT_G_STATE, states)
        page.cosObject.setItem(COSName.RESOURCES, resources)
    }

    /**
     * The annotations of a copy still belong to the original page, and their links go to original
     * pages: left like this, the whole original document would be written too.
     */
    private fun moveLinks(
        source: PDDocument,
        copy: PDPage,
        copies: Map<COSDictionary, PDPage>,
    ) {
        val old = copy.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return
        val annotations = COSArray()
        for (index in 0 until old.size()) {
            val annotation = COSDictionary(old.getObject(index) as? COSDictionary ?: continue)
            if (annotation.containsKey(COSName.P)) annotation.setItem(COSName.P, copy.cosObject)
            if (annotation.getCOSName(COSName.SUBTYPE) == COSName.getPDFName("Link")) {
                val link = PDAnnotationLink(annotation)
                val action = link.action
                val destination = link.destination ?: (action as? PDActionGoTo)?.destination
                if (destination != null) {
                    val page = pageOf(source, destination) ?: continue
                    val target = copies[page.first] ?: continue
                    val moved = COSArray()
                    moved.addAll(page.second)
                    moved.set(0, target.cosObject)
                    annotation.removeItem(COSName.A)
                    annotation.setItem(COSName.DEST, moved)
                }
            }
            annotations.add(annotation)
        }
        copy.cosObject.setItem(COSName.ANNOTS, annotations)
    }

    /** The original page and the whole destination. */
    private fun pageOf(
        source: PDDocument,
        destination: PDDestination,
    ): Pair<COSDictionary, COSArray>? {
        val explicit =
            when (destination) {
                is PDNamedDestination ->
                    source.documentCatalog.findNamedDestinationPage(destination)
                is PDPageDestination -> destination
                else -> null
            } ?: return null
        var page = explicit.cosObject.get(0)
        if (page is COSObject) page = page.`object`
        return (page as? COSDictionary)?.let { it to explicit.cosObject }
    }

    private fun boxOf(page: PDPage): PdfPageBox =
        PdfPageBox.of(
            media = numbers(page.mediaBox),
            crop = numbers(page.cropBox),
            rotate = page.rotation,
            userUnit = page.userUnit.toDouble(),
        )

    private fun numbers(box: PDRectangle) =
        doubleArrayOf(
            box.lowerLeftX.toDouble(),
            box.lowerLeftY.toDouble(),
            box.upperRightX.toDouble(),
            box.upperRightY.toDouble(),
        )

    private fun memory() = MemoryUsageSetting.setupTempFileOnly().setTempDir(tempFolder)

    private fun open(source: File) = PDDocument.load(source, memory())

    private fun checkChangesAllowed(document: PDDocument) {
        if (document.isEncrypted && !document.currentAccessPermission.isOwnerPermission) {
            throw ChangesForbiddenException()
        }
    }

    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
            block()
        } catch (e: InvalidPasswordException) {
            throw PasswordNeededException(e)
        } catch (e: IOException) {
            throw e
        } catch (e: RuntimeException) {
            // A damaged file ends in about any of them.
            throw IOException("Damaged PDF", e)
        }
}
