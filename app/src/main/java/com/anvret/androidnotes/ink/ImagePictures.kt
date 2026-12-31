package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.ImageCrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** For the tiles on screen. Above this, the largest images are shown less sharp. */
private const val MAX_SHOWN_TILE_BYTES = 64L * 1024 * 1024

/** With the tiles around the screen, and those kept in case they come back. */
private const val MAX_TILE_BYTES = 80L * 1024 * 1024

/** For the small pictures. Those on screen are always kept. */
private const val MAX_BASE_BYTES = 48L * 1024 * 1024
private const val BASE_BYTES = BASE_SIDE_PX * BASE_SIDE_PX * 4L

/** The small picture of a whole image of [width] x [height] pixels. */
class BasePicture<B : Any>(
    val width: Int,
    val height: Int,
    val image: B,
    /** Whether something can be drawn under a tile without showing through it. */
    val isOpaque: Boolean,
)

/** Reads the files of the images, away from the main thread. */
interface ImageLoader<B : Any> {
    /** Null if the asset is missing or cannot be read. */
    suspend fun loadBase(hash: AssetHash): BasePicture<B>?

    /** One pixel out of [sample] of a part of the image. Null if it cannot be read. */
    suspend fun loadTile(hash: AssetHash, region: PixelRegion, sample: Int): B?
}

/**
 * An image on screen: the [part] on screen, and the width of the whole image in screen pixels.
 *
 * @param crop what can show of it, once scrolled
 */
class ShownImage(
    val hash: AssetHash,
    val part: ImageCrop,
    val widthPx: Float,
    val crop: ImageCrop = ImageCrop.WHOLE,
) {
    /** Set by [ImagePictures.request]. */
    internal var sample = 1
}

/** Where [ImagePictures.draw] draws an image. */
interface ImageTarget<B : Any> {
    /** The small picture, for the whole image. */
    fun drawBase(image: B)

    /** A [region] of an image of [width] x [height] pixels. */
    fun drawTile(image: B, region: PixelRegion, width: Int, height: Int)

    /** Runs [draw], which draws nothing in the [holes], regions of the same image. */
    fun drawAround(holes: List<PixelRegion>, width: Int, height: Int, draw: () -> Unit)
}

/**
 * The decoded images of the loaded pages: a small picture of each, and tiles of those on screen at
 * the resolution they need. Moving, turning or zooming an image only draws them elsewhere. Their
 * memory is bounded, whatever the number of images and the zoom.
 *
 * For each frame: [beginFrame], [prepare] the images of every loaded page, [request] those on
 * screen, [draw] them, then [endFrame]. Main thread only, like [scope]. The type of the bitmaps is
 * a parameter to test this without Android.
 *
 * @param requestFrame called when there is something new to draw
 */
class ImagePictures<B : Any>(
    private val loader: ImageLoader<B>,
    private val scope: CoroutineScope,
    private val maxShownTileBytes: Long = MAX_SHOWN_TILE_BYTES,
    private val maxTileBytes: Long = MAX_TILE_BYTES,
    private val maxBaseBytes: Long = MAX_BASE_BYTES,
    private val requestFrame: () -> Unit,
) {
    private class Tile<B>(val region: PixelRegion, val bytes: Long) {
        var image: B? = null
        var job: Job? = null

        /** It cannot be read: tried again once it left the screen, or by [retryFailed]. */
        var isFailed = false
        var lastFrame = 0
    }

    private class Level<B>(val size: ImageLevel) {
        private val tiles = arrayOfNulls<Tile<B>>(size.columns * size.rows)

        fun tile(column: Int, row: Int): Tile<B> {
            val index = row * size.columns + column
            return tiles[index]
                ?: size.region(column, row).let { region ->
                    Tile<B>(region, size.bytes(region)).also { tiles[index] = it }
                }
        }

        inline fun forEach(part: ImageCrop, action: (Tile<B>) -> Unit) {
            for (row in size.rowsIn(part)) {
                for (column in size.columnsIn(part)) action(tile(column, row))
            }
        }

        /** The tiles that show the part of [image] on screen and one more on each side. */
        inline fun forEachAround(image: ShownImage, action: (Tile<B>) -> Unit) {
            val rows = around(size.rowsIn(image.part), size.rowsIn(image.crop))
            val columns = around(size.columnsIn(image.part), size.columnsIn(image.crop))
            for (row in rows) for (column in columns) action(tile(column, row))
        }

        fun around(shown: IntRange, all: IntRange) =
            maxOf(shown.first - 1, all.first)..minOf(shown.last + 1, all.last)

        fun isReady(part: ImageCrop): Boolean {
            forEach(part) { if (it.image == null) return false }
            return true
        }

        fun known(): List<Tile<B>> = tiles.filterNotNull()
    }

    private class Asset<B : Any> {
        var isLoading = false
        var base: BasePicture<B>? = null
        var isMissing = false
        val levels = ArrayList<Level<B>>()

        /** The last frame that drew it, and the last one where its page was loaded. */
        var lastFrame = 0
        var lastPrepared = 0

        fun level(sample: Int): Level<B>? {
            val base = base ?: return null
            if (sample >= sampleToFit(base.width, base.height, BASE_SIDE_PX)) return null
            return levels.find { it.size.sample == sample }
                ?: Level<B>(ImageLevel(base.width, base.height, sample)).also { levels += it }
        }
    }

    private val assets = HashMap<AssetHash, Asset<B>>()
    private var frame = 0

    fun beginFrame() {
        frame++
    }

    /** An image of a loaded page, on screen or not: its small picture must be ready before. */
    fun prepare(hash: AssetHash) {
        val asset = asset(hash)
        if (asset.base != null) return
        // One that would be dropped at once is not loaded.
        val count = assets.values.count { it.base != null || it.isLoading }
        if ((count + 1) * BASE_BYTES <= maxBaseBytes) loadBase(hash, asset)
    }

    private fun asset(hash: AssetHash) =
        assets.getOrPut(hash) { Asset() }.also { it.lastPrepared = frame }

    private fun loadBase(hash: AssetHash, asset: Asset<B>) {
        if (asset.isLoading || asset.isMissing || asset.base != null) return
        asset.isLoading = true
        scope.launch {
            val base = loader.loadBase(hash)
            asset.isLoading = false
            asset.base = base
            asset.isMissing = base == null
            requestFrame()
        }
    }

    /** Asks for what [images], all those on screen, still miss. */
    fun request(images: List<ShownImage>) {
        val known = ArrayList<ShownImage>()
        val needs = ArrayList<ImageNeed>()
        for (image in images) {
            val asset = asset(image.hash)
            asset.lastFrame = frame
            loadBase(image.hash, asset)
            val base = asset.base ?: continue
            known += image
            needs += ImageNeed(base.width, base.height, image.part, image.widthPx)
        }
        val samples = planSamples(needs, maxShownTileBytes)
        known.forEachIndexed { index, image ->
            image.sample = samples[index]
            assets.getValue(image.hash).level(image.sample)?.forEach(image.part) {
                it.lastFrame = frame
                if (it.image == null && it.job == null && !it.isFailed) {
                    loadTile(image.hash, image.sample, it)
                }
            }
        }
        requestAhead(known)
    }

    /** The tiles around the screen, as far as the memory allows: a scroll finds them ready. */
    private fun requestAhead(images: List<ShownImage>) {
        var room = maxTileBytes
        for (asset in assets.values) for (level in asset.levels) for (tile in level.known()) {
            if (tile.lastFrame == frame) room -= tile.bytes
        }
        for (image in images) {
            assets.getValue(image.hash).level(image.sample)?.forEachAround(image) {
                if (it.lastFrame == frame || it.bytes > room) return@forEachAround
                room -= it.bytes
                it.lastFrame = frame
                if (it.image == null && it.job == null && !it.isFailed) {
                    loadTile(image.hash, image.sample, it)
                }
            }
        }
    }

    private fun loadTile(hash: AssetHash, sample: Int, tile: Tile<B>) {
        val job = scope.launch {
            val image = loader.loadTile(hash, tile.region, sample)
            tile.job = null
            tile.image = image
            tile.isFailed = image == null
            requestFrame()
        }
        // It may already be over.
        if (job.isActive) tile.job = job
    }

    /**
     * Reads again, once, what could not be read: a file may be back, or there may be memory again.
     * Never to call because of a failure, or for each frame.
     */
    fun retryFailed() {
        for (asset in assets.values) {
            asset.isMissing = false
            for (level in asset.levels) for (tile in level.known()) tile.isFailed = false
        }
        requestFrame()
    }

    fun isMissing(hash: AssetHash): Boolean = assets[hash]?.isMissing == true

    /**
     * Draws an image. Where a tile is not ready yet, the tiles of another zoom show if they cover
     * the screen, else the small picture. Nothing at all until this one is loaded.
     */
    fun draw(image: ShownImage, target: ImageTarget<B>) {
        val asset = assets[image.hash] ?: return
        val base = asset.base ?: return
        val wanted = asset.level(image.sample)
        if (wanted == null) {
            target.drawBase(base.image)
            return
        }
        if (!wanted.isReady(image.part)) {
            val other =
                asset.levels.filter { it.isReady(image.part) }.minByOrNull { it.size.sample }
            val drawUnder = {
                if (other == null) target.drawBase(base.image)
                else drawTiles(other, image.part, base, target)
            }
            if (base.isOpaque) {
                drawUnder()
            } else {
                // Seen through the tiles, it would make them darker.
                val holes = ArrayList<PixelRegion>()
                wanted.forEach(image.part) { if (it.image != null) holes += it.region }
                target.drawAround(holes, base.width, base.height, drawUnder)
            }
        }
        drawTiles(wanted, image.part, base, target)
    }

    private fun drawTiles(
        level: Level<B>,
        part: ImageCrop,
        base: BasePicture<B>,
        target: ImageTarget<B>,
    ) =
        level.forEach(part) { tile ->
            val image = tile.image ?: return@forEach
            tile.lastFrame = frame
            target.drawTile(image, tile.region, base.width, base.height)
        }

    /** Gives up what is no longer needed, and gives its memory back. */
    fun endFrame() {
        if (assets.isEmpty()) return
        val tiles = assets.values.flatMap { asset -> asset.levels.flatMap { it.known() } }
        for (tile in tiles) {
            if (tile.lastFrame == frame) continue
            tile.job?.cancel()
            tile.job = null
            tile.isFailed = false
        }
        val old = tiles.filter { it.image != null && it.lastFrame != frame }
        var excess = tiles.sumOf { if (it.image == null) 0 else it.bytes } - maxTileBytes
        for (tile in old.sortedBy { it.lastFrame }) {
            if (excess <= 0) break
            tile.image = null
            excess -= tile.bytes
        }
        trimAssets()
    }

    private fun trimAssets() {
        // Read again when their page comes back: a missing file may be there by then.
        assets.values.removeIf { it.lastPrepared != frame && it.isMissing }
        val excess = (assets.values.count { it.base != null } * BASE_BYTES - maxBaseBytes)
        if (excess <= 0) return
        val dropped = (excess + BASE_BYTES - 1) / BASE_BYTES
        assets.entries
            .filter { it.value.base != null && it.value.lastFrame != frame }
            .sortedWith(compareBy({ it.value.lastPrepared }, { it.value.lastFrame }))
            .take(dropped.toInt())
            .forEach { assets.remove(it.key) }
    }

    /** Forgets everything. The [scope] must cancel what is running. */
    fun release() = assets.clear()
}
