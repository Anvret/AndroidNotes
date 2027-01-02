package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageTheme
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.withContext

/**
 * The images of the pages, between their background and the [DryLayer], whose tiles are
 * transparent. So a stroke draws no image again, and an image that moves draws no ink again. Worker
 * threads decode them, see [ImagePictures].
 *
 * For each frame: [beginFrame], [prepare] every loaded page, [show] those on screen, [request],
 * [drawPage] for each of them, then [endFrame]. Main thread only.
 *
 * @param findFile the file of an asset, or null if it is missing
 * @param requestFrame called when there is something new to draw
 */
class ImageLayer(findFile: suspend (AssetHash) -> File?, requestFrame: () -> Unit) {
    private class Shown(val image: PageImage, val picture: ShownImage)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pictures = ImagePictures(BitmapLoader(findFile), scope, requestFrame = requestFrame)
    private var renderer = ImageRenderer()

    /** The image being cropped, if its page is on screen. */
    private var cropped: Shown? = null

    /** What is on screen, by page ID, from the bottom to the top. */
    private val shownByPage = HashMap<UUID, List<Shown>>()

    fun setTheme(theme: PageTheme) {
        renderer = ImageRenderer(theme)
    }

    fun beginFrame() {
        shownByPage.clear()
        cropped = null
        pictures.beginFrame()
    }

    /** Gets the [images] of a loaded page ready, on screen or not. */
    fun prepare(images: List<PageImage>) {
        for (image in images) if (image.deletedAt == null) pictures.prepare(image.assetHash)
    }

    /**
     * Says that a page is on screen.
     *
     * @param visible the part of the page on screen
     * @param selected the selected image, drawn where a finger holds it
     * @param lasso the selection of the lasso if it is on this page: its images are drawn where the
     *   stylus holds them
     * @param isCropping whether it is being cropped: it then also shows beyond the page, with
     *   [drawBeyondPage]
     */
    fun show(
        pageId: UUID,
        size: PageSize,
        images: List<PageImage>,
        visible: MmBox,
        pixelsPerMm: Float,
        selected: SelectedImage?,
        lasso: SelectedStrokes?,
        isCropping: Boolean,
    ) {
        if (images.isEmpty()) return
        val area = visible.intersection(size.toBox()) ?: return
        shownByPage[pageId] = images.mapNotNull { saved ->
            if (saved.deletedAt != null) return@mapNotNull null
            val isSelected = saved.id == selected?.image?.id
            val image =
                when {
                    selected != null && isSelected -> selected.shown
                    lasso != null && saved.id in lasso.imageIds -> lasso.shown(saved)
                    else -> saved
                }
            val isCropped = isSelected && isCropping
            val part = image.partIn(if (isCropped) visible else area) ?: return@mapNotNull null
            val widthPx = image.width / MICROMETERS_PER_MM * pixelsPerMm
            Shown(image, ShownImage(image.assetHash, part, widthPx, image.crop)).also {
                if (isCropped) cropped = it
            }
        }
    }

    /** Asks for what is missing, once all the pages on screen are known. */
    fun request() {
        if (shownByPage.isEmpty()) return
        pictures.request(shownByPage.values.flatMap { page -> page.map { it.picture } })
    }

    /** Draws the images of a page. The [canvas] is scaled to its units (mm). */
    fun drawPage(canvas: Canvas, pageId: UUID, size: PageSize) {
        val images = shownByPage[pageId] ?: return
        canvas.save()
        canvas.clipRect(0f, 0f, size.widthMm, size.heightMm)
        for (shown in images) drawImage(canvas, shown)
        canvas.restore()
    }

    /**
     * Draws what the image being cropped has beyond its page, of this [size]. To call after all the
     * pages, which it can cover. The [canvas] is scaled to the units of its page (mm).
     */
    fun drawBeyondPage(canvas: Canvas, size: PageSize) {
        val shown = cropped ?: return
        canvas.save()
        canvas.clipOutRect(0f, 0f, size.widthMm, size.heightMm)
        drawImage(canvas, shown)
        canvas.restore()
    }

    private fun drawImage(canvas: Canvas, shown: Shown) =
        renderer.inPlace(canvas, shown.image) { width, height ->
            if (pictures.isMissing(shown.image.assetHash)) {
                renderer.drawMissing(canvas, width, height)
                return@inPlace
            }
            pictures.draw(shown.picture, CanvasTarget(canvas, renderer, width, height))
        }

    fun endFrame() = pictures.endFrame()

    /** See [ImagePictures.retryFailed]. */
    fun retryFailed() = pictures.retryFailed()

    /** Forgets everything decoded so far. */
    fun release() {
        scope.coroutineContext.cancelChildren()
        shownByPage.clear()
        cropped = null
        pictures.release()
    }
}

/** Draws an image of [widthMm] x [heightMm] with its corner at the origin of [canvas]. */
private class CanvasTarget(
    private val canvas: Canvas,
    private val renderer: ImageRenderer,
    private val widthMm: Float,
    private val heightMm: Float,
) : ImageTarget<Bitmap> {
    override fun drawBase(image: Bitmap) =
        renderer.drawPart(canvas, image, 0f, 0f, widthMm, heightMm)

    override fun drawTile(image: Bitmap, region: PixelRegion, width: Int, height: Int) {
        val scaleX = widthMm / width
        val scaleY = heightMm / height
        renderer.drawPart(
            canvas,
            image,
            region.left * scaleX,
            region.top * scaleY,
            region.right * scaleX,
            region.bottom * scaleY,
        )
    }

    override fun drawAround(
        holes: List<PixelRegion>,
        width: Int,
        height: Int,
        draw: () -> Unit,
    ) {
        val scaleX = widthMm / width
        val scaleY = heightMm / height
        canvas.save()
        for (hole in holes) {
            canvas.clipOutRect(
                hole.left * scaleX,
                hole.top * scaleY,
                hole.right * scaleX,
                hole.bottom * scaleY,
            )
        }
        draw()
        canvas.restore()
    }
}

private class BitmapLoader(private val findFile: suspend (AssetHash) -> File?) :
    ImageLoader<Bitmap> {
    override suspend fun loadBase(hash: AssetHash): BasePicture<Bitmap>? {
        val file = find(hash) ?: return null
        return withContext(workers) {
            val (width, height) = imageSize(file) ?: return@withContext null
            val sample = sampleToFit(width, height, BASE_SIDE_PX)
            val bitmap = decodeSampled(file, sample) ?: return@withContext null
            // Sent to the GPU now, rather than in the frame that shows it.
            bitmap.prepareToDraw()
            BasePicture(width, height, bitmap, isOpaque = !bitmap.hasAlpha())
        }
    }

    override suspend fun loadTile(hash: AssetHash, region: PixelRegion, sample: Int): Bitmap? {
        val file = find(hash) ?: return null
        return withContext(workers) {
            decodeRegion(file, region, sample)?.also { it.prepareToDraw() }
        }
    }

    private suspend fun find(hash: AssetHash): File? =
        try {
            findFile(hash)
        } catch (_: IOException) {
            null
        }

    private companion object {
        /** Apart from those of the ink, which never waits for an image. Never stopped. */
        val workers = newWorkers().asCoroutineDispatcher()
    }
}
