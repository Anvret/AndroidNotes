package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.ImageCrop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MB = 1024L * 1024

class ImagePicturesTest {
    private val hash = assetHash(0)
    private var frames = 0

    /** An image of 4000 x 3000. A picture is its name. */
    private val loader =
        object : ImageLoader<String> {
            var isOpaque = true
            var isMissing = false
            var tilesFail = false
            var failedTiles = 0
            var gate: CompletableDeferred<Unit>? = null
            val loaded = mutableListOf<String>()

            override suspend fun loadBase(hash: AssetHash): BasePicture<String>? {
                loaded += "base"
                return if (isMissing) null else BasePicture(4_000, 3_000, "base", isOpaque)
            }

            override suspend fun loadTile(
                hash: AssetHash,
                region: PixelRegion,
                sample: Int,
            ): String? {
                gate?.await()
                if (tilesFail) {
                    failedTiles++
                    return null
                }
                return "$sample:${region.left},${region.top}".also { loaded += it }
            }
        }
    private var pictures = newPictures()

    @Test
    fun `the small picture shows first, then the tiles on screen`() {
        val part = ImageCrop(0f, 0f, 0.25f, 0.2f)
        loader.gate = CompletableDeferred()
        assertEquals(listOf("base"), frameOf(shown(part, 4_000f)))
        loader.gate!!.complete(Unit)
        assertEquals(listOf("1:0,0"), frameOf(shown(part, 4_000f)))
        assertEquals("then those around", "1:0,0", loader.loaded[1])
        assertEquals(setOf("1:0,0", "1:1024,0", "1:0,1024", "1:1024,1024"), tiles())
        assertTrue(frames >= 2)
    }

    @Test
    fun `a page that is loaded has its small pictures ready, and no tile`() {
        pictures.beginFrame()
        pictures.prepare(hash)
        pictures.endFrame()
        assertEquals(listOf("base"), loader.loaded)
        assertEquals("small on screen", listOf("base"), frameOf(shown(ImageCrop.WHOLE, 400f)))
        assertEquals(listOf("base"), loader.loaded)
    }

    @Test
    fun `an old zoom stays until the new one is complete`() {
        val part = ImageCrop(0f, 0f, 0.4f, 0.2f)
        settle(shown(part, 2_000f))
        assertEquals(listOf("2:0,0"), frameOf(shown(part, 2_000f)))
        val gate = CompletableDeferred<Unit>()
        loader.gate = gate
        assertEquals(listOf("2:0,0"), frameOf(shown(part, 4_000f)))
        gate.complete(Unit)
        assertEquals(listOf("1:0,0", "1:1024,0"), frameOf(shown(part, 4_000f)))
    }

    @Test
    fun `under a transparent image, the small picture only shows where a tile is missing`() {
        loader.isOpaque = false
        settle(shown(ImageCrop(0f, 0f, 0.2f, 0.2f), 4_000f))
        loader.gate = CompletableDeferred()
        // One tile further than those loaded around.
        val part = ImageCrop(0.3f, 0f, 0.6f, 0.2f)
        assertEquals(
            listOf("around [1024,0]", "base", "1:1024,0"),
            frameOf(shown(part, 4_000f)),
        )
        loader.gate!!.complete(Unit)
        assertEquals(listOf("1:1024,0", "1:2048,0"), frameOf(shown(part, 4_000f)))
    }

    @Test
    fun `a scroll to the next tile finds it ready`() {
        settle(shown(ImageCrop(0f, 0f, 0.2f, 0.2f), 4_000f))
        loader.gate = CompletableDeferred()
        val next = frameOf(shown(ImageCrop(0.1f, 0f, 0.3f, 0.2f), 4_000f))
        assertEquals(listOf("1:0,0", "1:1024,0"), next)
    }

    @Test
    fun `nothing is loaded ahead out of the crop or of the memory`() {
        val part = ImageCrop(0f, 0f, 0.2f, 0.2f)
        settle(shown(part, 4_000f, crop = ImageCrop(0f, 0f, 0.25f, 0.25f)))
        assertEquals(setOf("1:0,0"), tiles())
        pictures = newPictures(maxTiles = 9 * MB)
        loader.loaded.clear()
        settle(shown(part, 4_000f))
        assertEquals("two tiles of 4 MB", 2, tiles().size)
    }

    @Test
    fun `a tile that leaves the screen before it is read is given up, then asked again`() {
        loader.gate = CompletableDeferred()
        val part = ImageCrop(0f, 0f, 0.2f, 0.2f)
        settle(shown(part, 4_000f))
        frameOf()
        loader.gate!!.complete(Unit)
        assertEquals(emptySet<String>(), tiles())
        settle(shown(part, 4_000f))
        assertTrue("1:0,0" in tiles())
    }

    @Test
    fun `a missing file is not read at each frame, only when its page comes back`() {
        loader.isMissing = true
        settle(shown(ImageCrop.WHOLE, 4_000f))
        assertTrue(pictures.isMissing(hash))
        assertEquals(1, loader.loaded.size)
        frameOf()
        loader.isMissing = false
        settle(shown(ImageCrop.WHOLE, 400f))
        assertFalse(pictures.isMissing(hash))
    }

    @Test
    fun `a failure is tried again when asked, never at each frame`() {
        val part = ImageCrop(0f, 0f, 0.2f, 0.2f)
        val image = shown(part, 4_000f, crop = part)
        loader.isMissing = true
        repeat(5) { settle(image) }
        assertEquals(1, loader.loaded.size)
        loader.isMissing = false
        loader.tilesFail = true
        pictures.retryFailed()
        repeat(5) { settle(image) }
        assertFalse(pictures.isMissing(hash))
        assertEquals(1, loader.failedTiles)
        assertEquals("not a gray cross", listOf("base"), frameOf(image))

        pictures.retryFailed()
        settle(image)
        assertEquals(2, loader.failedTiles)
        loader.tilesFail = false
        // Off the screen and back.
        frameOf()
        settle(image)
        assertEquals(listOf("1:0,0"), frameOf(image))
    }

    @Test
    fun `old tiles are kept up to a limit`() {
        // A tile takes 4 MB.
        pictures = newPictures(maxTiles = 9 * MB)
        val parts = List(3) { ImageCrop(it * 0.256f + 0.01f, 0f, it * 0.256f + 0.02f, 0.1f) }
        // Nothing around them.
        for (part in parts) settle(shown(part, 4_000f, crop = part))
        loader.loaded.clear()
        settle(shown(parts[1], 4_000f, crop = parts[1]))
        assertEquals("still there", emptyList<String>(), loader.loaded)
        settle(shown(parts[0], 4_000f, crop = parts[0]))
        assertEquals(listOf("1:0,0"), loader.loaded)
    }

    @Test
    fun `the small pictures off screen are dropped past a limit, and not loaded for nothing`() {
        pictures = newPictures(maxBases = 2 * MB)
        repeat(3) {
            pictures.beginFrame()
            for (number in 0 until 5) pictures.prepare(assetHash(number))
            pictures.endFrame()
        }
        assertEquals(2, loader.loaded.size)
        // On screen, it takes the place of another one.
        settle(shown(ImageCrop.WHOLE, 400f, assetHash(4)))
        assertEquals(3, loader.loaded.size)
        assertEquals(listOf("base"), frameOf(shown(ImageCrop.WHOLE, 400f, assetHash(4))))
        assertEquals(3, loader.loaded.size)
    }

    // The levels

    @Test
    fun `the sample follows the size on screen`() {
        assertEquals(1, sampleToShow(4_000, 40_000f))
        assertEquals(1, sampleToShow(4_000, 4_000f))
        assertEquals(1, sampleToShow(4_000, 3_100f))
        assertEquals(2, sampleToShow(4_000, 2_900f))
        assertEquals(8, sampleToShow(4_000, 500f))
        assertEquals(8, sampleToFit(4_000, 3_000, 512))
        assertEquals(1, sampleToFit(512, 20, 512))
    }

    @Test
    fun `the tiles cover the image exactly`() {
        val level = ImageLevel(4_000, 3_000, 1)
        assertEquals(4, level.columns)
        assertEquals(3, level.rows)
        assertEquals(PixelRegion(3_072, 2_048, 4_000, 3_000), level.region(3, 2))
        assertEquals(0..3, level.columnsIn(ImageCrop.WHOLE))
        assertEquals(1..1, level.columnsIn(ImageCrop(0.256f, 0f, 0.5f, 1f)))
        val whole = ImageLevel(2_560, 1_600, 2)
        assertEquals("small enough for one", 1, whole.columns * whole.rows)
        assertEquals(PixelRegion(0, 0, 2_560, 1_600), whole.region(0, 0))
        assertEquals(1_280 * 800 * 4L, whole.mostBytes(ImageCrop.WHOLE))
        assertEquals("very long", 9, ImageLevel(9_000, 1, 1).columns)
    }

    @Test
    fun `several large images share the memory`() {
        val need = ImageNeed(4_000, 4_000, ImageCrop.WHOLE, 4_000f)
        assertEquals(listOf(1), planSamples(listOf(need), 64 * MB).toList())
        val samples = planSamples(List(5) { need }, 64 * MB)
        val bytes = samples.sumOf { ImageLevel(4_000, 4_000, it).mostBytes(ImageCrop.WHOLE) }
        assertTrue(bytes <= 64 * MB)
        assertEquals("down to the small pictures", listOf(8), planSamples(listOf(need), 0).toList())
    }

    @Test
    fun `a scroll does not change the memory that is counted`() {
        val level = ImageLevel(4_000, 4_000, 1)
        val inOneTile = ImageCrop(0.01f, 0f, 0.21f, 0.2f)
        val overTwo = ImageCrop(0.2f, 0f, 0.4f, 0.2f)
        assertEquals(level.mostBytes(overTwo), level.mostBytes(inOneTile))
        assertEquals(16 * MB, level.mostBytes(overTwo))
    }

    private fun newPictures(maxTiles: Long = 96 * MB, maxBases: Long = 48 * MB) =
        ImagePictures(
            loader,
            CoroutineScope(Dispatchers.Unconfined),
            maxTileBytes = maxTiles,
            maxBaseBytes = maxBases,
        ) {
            frames++
        }

    private fun shown(
        part: ImageCrop,
        widthPx: Float,
        hash: AssetHash = this.hash,
        crop: ImageCrop = ImageCrop.WHOLE,
    ) = ShownImage(hash, part, widthPx, crop)

    private fun tiles() = loader.loaded.filter { it != "base" }.toSet()

    /** The base comes in the first frame, the tiles in the second. */
    private fun settle(image: ShownImage) = repeat(2) { frameOf(image) }

    private fun frameOf(vararg images: ShownImage): List<String> {
        val drawn = mutableListOf<String>()
        pictures.beginFrame()
        pictures.request(images.toList())
        val target =
            object : ImageTarget<String> {
                override fun drawBase(image: String) {
                    drawn += image
                }

                override fun drawTile(image: String, region: PixelRegion, width: Int, height: Int) {
                    drawn += image
                }

                override fun drawAround(
                    holes: List<PixelRegion>,
                    width: Int,
                    height: Int,
                    draw: () -> Unit,
                ) {
                    drawn += "around ${holes.map { "${it.left},${it.top}" }}"
                    draw()
                }
            }
        for (image in images) pictures.draw(image, target)
        pictures.endFrame()
        return drawn
    }
}
