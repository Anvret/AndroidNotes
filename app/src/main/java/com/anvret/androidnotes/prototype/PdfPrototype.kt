package com.anvret.androidnotes.prototype

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.anvret.androidnotes.export.DownloadsFolder
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val SCROLL_SECONDS = 8

/** Fast flings of a finger, in pixels per second. */
private val SCROLL_SPEEDS = listOf(3_000, 8_000, 20_000)
private const val MANY_STROKES = 1_000

/** What the screen of the prototype does. Main thread only; the slow work is done elsewhere. */
class PdfPrototype(
    private val context: Context,
    private val scope: CoroutineScope,
    val view: PdfPagesView,
) {
    val report = mutableStateListOf<String>()
    var isBusy by mutableStateOf(false)
        private set

    var shown by mutableStateOf<File?>(null)
        private set

    /** 0: the real PDF; otherwise the images mode at this resolution. */
    var dpi by mutableIntStateOf(0)
        private set

    var hasExactInk by mutableStateOf(true)
    var hasMuchInk by mutableStateOf(false)

    /** The content URI of the last export. */
    var lastExport by mutableStateOf<String?>(null)
        private set

    val frames = FrameStats()
    val assemblers = pdfAssemblers(context)

    private val folder = File(context.filesDir, "pdf").apply { mkdirs() }
    private val jpeg = JpegEncoder { pixels ->
        val bitmap =
            Bitmap.createBitmap(
                pixels,
                SCAN_WIDTH_PX,
                SCAN_HEIGHT_PX,
                Bitmap.Config.ARGB_8888,
            )
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bitmap.recycle()
        out.toByteArray()
    }
    private var source: PageSource? = null
    private var worker: TileWorker? = null

    fun say(line: String) {
        Log.i(LOG_TAG, line)
        report += line
    }

    /** One thing at a time: a measure must not be disturbed. */
    private fun run(title: String, action: suspend () -> Unit) {
        if (isBusy) return
        isBusy = true
        scope.launch {
            say("— $title")
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } catch (e: OutOfMemoryError) {
                fail(e)
            } catch (e: LinkageError) {
                // A class that Android does not have: what OpenPDF is suspected of.
                fail(e)
            } finally {
                isBusy = false
            }
        }
    }

    private fun fail(error: Throwable) {
        Log.w(LOG_TAG, "Failed", error)
        say("ÉCHEC : ${message(error)}")
    }

    private fun message(error: Throwable): String {
        val cause = error.cause?.let { ", cause : $it" }.orEmpty()
        return "$error$cause"
    }

    private suspend fun sample(sample: SamplePdf): File =
        File(folder, sample.fileName).takeIf { it.exists() }
            ?: withContext(Dispatchers.IO) { sample.writeTo(folder, jpeg) }

    fun createSamples() =
        run("Création des PDF de test") {
            val start = System.nanoTime()
            for (sample in SamplePdf.entries) {
                File(folder, sample.fileName).delete()
                val file = sample(sample)
                say("${sample.fileName} : ${megabytes(file.length())}")
            }
            say("Fait en ${ms((System.nanoTime() - start) / 1e6)}")
            open(sample(SamplePdf.NORMAL))
        }

    fun showSample(sample: SamplePdf) = run("Ouvrir ${sample.fileName}") { open(sample(sample)) }

    fun show(input: () -> java.io.InputStream?) =
        run("Ouvrir un PDF de la tablette") {
            val file = File(folder, "picked.pdf")
            withContext(Dispatchers.IO) {
                val stream = input() ?: throw IOException("Pas de fichier")
                stream.use { from -> file.outputStream().use(from::copyTo) }
            }
            say("${megabytes(file.length())} copiés")
            open(file)
        }

    fun changeMode(dpi: Int) =
        run(if (dpi == 0) "Vrai PDF" else "Images de $dpi dpi") {
            this.dpi = dpi
            shown?.let { open(it, keepsPlace = true) }
        }

    fun changeZoom(percent: Int) = zoomTo(percent / 100.0)

    private fun zoomTo(zoom: Double) {
        view.zoomBy((zoom / view.viewport.zoom).toFloat(), view.width / 2f, view.height / 2f)
    }

    /** Opens the file and waits until the first page is sharp. */
    private suspend fun open(file: File, keepsPlace: Boolean = false) {
        val page = view.viewport.currentPage
        val zoom = view.viewport.zoom
        view.clear()
        worker = null
        source = null
        shown = null
        val start = System.nanoTime()
        val opened = openSource(file)
        source = opened
        shown = file
        val openedMs = (System.nanoTime() - start) / 1e6
        if (keepsPlace && page in opened.sizes.indices) {
            view.viewport.scrollToPage(page)
            zoomTo(zoom)
        }
        view.awaitSharp()
        say(
            "${file.name} : ${opened.sizes.size} pages, ouvert en ${ms(openedMs)}, " +
                "net après ${ms((System.nanoTime() - start) / 1e6)}",
        )
        if (opened is ImageSource) {
            say(
                "Page en WebP : ${megabytes(opened.fileBytes.toLong())}, faite en ${ms(opened.importMs)}",
            )
        }
    }

    private suspend fun openSource(file: File): PageSource {
        val dpi = dpi
        return suspendCancellableCoroutine { continuation ->
            var isOpen = false
            var started: TileWorker? = null
            started =
                TileWorker(
                    open = { if (dpi == 0) RendererSource(file) else ImageSource(file, dpi) },
                    onOpened = { opened ->
                        isOpen = true
                        val worker = checkNotNull(started)
                        this.worker = worker
                        view.show(opened.sizes, worker)
                        continuation.resume(opened)
                    },
                    onTile = view::add,
                    onError = { error ->
                        if (isOpen) {
                            fail(error)
                            view.giveUp()
                        } else {
                            continuation.resumeWithException(error)
                        }
                    },
                )
            continuation.invokeOnCancellation { started.close() }
        }
    }

    fun measureAll() =
        run("Tout mesurer") {
            dpi = 0
            say("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            val metrics = context.resources.displayMetrics
            say(
                "Écran ${metrics.widthPixels} × ${metrics.heightPixels}, ${metrics.xdpi.toInt()} ppp",
            )
            for (sample in listOf(SamplePdf.NORMAL, SamplePdf.SCAN, SamplePdf.DENSE)) {
                say("• ${sample.fileName}")
                open(sample(sample))
                measureShown()
            }
            tryBadFiles()
            checkSizes()
            for (assembler in assemblers) {
                say("• Exports avec ${assembler.name}")
                exportMixed(assembler)
                exportFile(assembler, sample(SamplePdf.SCAN), isPublished = false)
            }
            say("Terminé. Copie le rapport.")
        }

    fun measure() = run("Mesurer ${shown?.name}") { if (shown != null) measureShown() }

    private suspend fun measureShown() {
        val before = withContext(Dispatchers.IO) { totalMemoryMb() }
        val memory = MemoryPeak().start(scope)
        for (zoom in listOf(1.0, 2.0, 4.0)) measureTiles(zoom)
        zoomTo(1.0)
        for (speed in SCROLL_SPEEDS) measureScroll(speed)
        view.awaitSharp()
        memory.stop()
        say("Mémoire : $before Mio avant, $memory")
    }

    /** Jumps to 6 pages of the document, and waits each time until everything is sharp. */
    private suspend fun measureTiles(zoom: Double) {
        val worker = worker ?: return
        val pageCount = source?.sizes?.size ?: return
        zoomTo(zoom)
        view.awaitSharp()
        worker.takeTimes()
        val untilSharp = ArrayList<Long>()
        for (step in 1..6) {
            val start = System.nanoTime()
            view.viewport.scrollToPage((pageCount - 1) * step / 6)
            view.viewport.scrollBy(0f, view.height / 2f)
            view.moved()
            view.awaitSharp()
            untilSharp += System.nanoTime() - start
        }
        val tiles = worker.takeTimes().filterNot { it.key.isPreview }.map { it.nanos }
        val percent = (zoom * 100).toInt()
        say("Zoom $percent % : tuile ${Durations(tiles)}")
        say("Zoom $percent % : écran net ${Durations(untilSharp)}")
    }

    private suspend fun measureScroll(pxPerSecond: Int) {
        view.viewport.scrollToPage(0)
        view.moved()
        view.awaitSharp()
        view.resetFrameCounts()
        frames.reset()
        val end = System.nanoTime() + SCROLL_SECONDS * 1_000_000_000L
        var direction = 1
        while (System.nanoTime() < end) {
            view.fling(direction * pxPerSecond)
            while (view.isFlinging && System.nanoTime() < end) delay(20)
            if (view.viewport.roomBelowPx < view.height) direction = -1
            if (view.viewport.roomAbovePx < view.height) direction = 1
        }
        view.stopFling()
        say(
            "Défilement $pxPerSecond px/s : ${frames.framesPerSecond.roundToInt()} images/s, " +
                "${frames.lateFrames} en retard sur ${frames.frames}, " +
                "pire ${ms(frames.worstNanos / 1e6)}, " +
                "${view.blankFrames} avec une page blanche",
        )
    }

    fun badFiles() = run("Fichiers abîmés et protégés") { tryBadFiles() }

    private suspend fun tryBadFiles() {
        val samples =
            listOf(
                SamplePdf.DAMAGED,
                SamplePdf.TRUNCATED,
                SamplePdf.GARBAGE,
                SamplePdf.USER_PASSWORD,
                SamplePdf.OWNER_PASSWORD,
            )
        for (sample in samples) {
            val file = sample(sample)
            say("${file.name} :")
            say("   Android : " + outcome { RendererSource(file).use { it.sizes.size } })
            for (assembler in assemblers) {
                say("   ${assembler.name} : " + outcome { assembler.read(file).size })
            }
        }
    }

    private suspend fun outcome(pages: () -> Int): String =
        withContext(Dispatchers.IO) {
            try {
                "s'ouvre, ${pages()} pages"
            } catch (e: Exception) {
                "refusé, ${message(e)}"
            } catch (e: LinkageError) {
                "ÉCHEC, ${message(e)}"
            }
        }

    /** Is the size that Android gives the one the ink of the export is placed with? */
    private suspend fun checkSizes() {
        val assembler = assemblers.firstOrNull() ?: return
        for (sample in listOf(SamplePdf.ROTATED, SamplePdf.CROPPED, SamplePdf.USER_UNIT)) {
            val file = sample(sample)
            withContext(Dispatchers.IO) {
                    val expected = assembler.read(file).map { it.sizeMm }
                    val android = RendererSource(file).use { it.sizes }
                    expected.zip(android)
                }
                .forEachIndexed { index, (expected, android) ->
                    say(
                        "${file.name} p. ${index + 1} : Android ${android.text()}, " +
                            "attendu ${expected.text()}",
                    )
                }
        }
    }

    fun exportMixed(assemblerIndex: Int) {
        val assembler = assemblers[assemblerIndex]
        run("Export du carnet mixte, ${assembler.name}") { open(exportMixed(assembler)) }
    }

    fun exportShown(assemblerIndex: Int) {
        val assembler = assemblers[assemblerIndex]
        run("Export de ${shown?.name}, ${assembler.name}") {
            shown?.let { open(exportFile(assembler, it)) }
        }
    }

    private suspend fun exportMixed(assembler: PdfAssembler): File {
        val files =
            listOf(SamplePdf.NORMAL, SamplePdf.ROTATED, SamplePdf.CROPPED, SamplePdf.USER_UNIT)
                .map { sample(it) }
        return export(assembler, "mixte", files)
    }

    private suspend fun exportFile(
        assembler: PdfAssembler,
        file: File,
        isPublished: Boolean = true,
    ): File = export(assembler, file.nameWithoutExtension, listOf(file), isPublished)

    /** @param isPublished also copied to the Downloads folder */
    private suspend fun export(
        assembler: PdfAssembler,
        name: String,
        files: List<File>,
        isPublished: Boolean = true,
    ): File {
        val output = File(folder, "export_${name}_${assembler.name}.pdf")
        val shape: (Stroke) -> InkShape =
            if (hasExactInk) Stroke::toOutlineShape else Stroke::toLineShape
        val hasMuchInk = hasMuchInk
        val before = withContext(Dispatchers.IO) { totalMemoryMb() }
        val memory = MemoryPeak().start(scope)
        val start = System.nanoTime()
        var pageCount = 0
        try {
            withContext(Dispatchers.IO) {
                val sources = files.associateWith(assembler::read)
                val pages =
                    mixedNotebook(sources, shape).let { pages ->
                        if (hasMuchInk) pages.map { it.withMuchInk(sources, shape) } else pages
                    }
                pageCount = pages.size
                assembler.assemble(pages, output)
            }
        } finally {
            memory.stop()
        }
        val millis = (System.nanoTime() - start) / 1e6
        say(
            "${assembler.name}, $name : $pageCount pages en ${ms(millis)}, " +
                "${megabytes(output.length())}",
        )
        say("   Mémoire : $before Mio avant, $memory")
        if (!isPublished) return output
        lastExport = withContext(Dispatchers.IO) { publish(output) }
        say("   Copié dans Téléchargements : ${output.name}")
        return output
    }

    private fun publish(file: File): String {
        val pending = DownloadsFolder(context.contentResolver).create(file.name)
        try {
            pending.openOutput().use { out -> file.inputStream().use { it.copyTo(out) } }
            return pending.publish()
        } catch (e: IOException) {
            pending.delete()
            throw e
        }
    }
}

private fun ExportedPage.withMuchInk(
    sources: Map<File, List<PdfPageBox>>,
    shape: (Stroke) -> InkShape,
): ExportedPage =
    when (this) {
        is PaperPage -> PaperPage(size) { ink() + manyStrokes(size).map(shape) }
        is PdfPage -> {
            val size = sources.getValue(source)[index].sizeMm
            PdfPage(source, index) { ink() + manyStrokes(size).map(shape) }
        }
    }

/** Small waves of 40 points, about the length of a letter. */
private fun manyStrokes(size: PageSize): List<Stroke> {
    val random = Random(90)
    val key = FractionalIndex.between(null, null)
    val model = sampleInk(size).last()
    return List(MANY_STROKES) {
        val left = random.nextDouble(10.0, size.widthMm - 20.0)
        val top = random.nextDouble(55.0, size.heightMm - 25.0)
        model.copy(
            id = UUID.randomUUID(),
            orderKey = key,
            color = 0xFF202020.toInt(),
            width = 400,
            points =
                StrokePoints(
                    IntArray(40) { ((left + it * 0.15) * 1000).roundToInt() },
                    IntArray(40) { ((top + 1.5 * sin(it * 0.5)) * 1000).roundToInt() },
                    IntArray(40) { it * 4 },
                ),
        )
    }
}
