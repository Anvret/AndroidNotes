package com.anvret.androidnotes.data.merge

import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageSource
import com.anvret.androidnotes.model.PageSourceKind
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import kotlin.random.Random

/** Few different values, so that the same dates and the same IDs meet all the time. */
private const val MAX_TIME = 6L

/** A clock years ahead. */
private const val FAR_FUTURE = 4_000_000_000_000L

internal val NOTEBOOK =
    Notebook(
        id = PAGE.notebookId,
        title = "Maths",
        defaultFormat = PageFormat.A4,
        defaultOrientation = PageOrientation.PORTRAIT,
        defaultBackground = PageBackground.BLANK,
        createdAt = 1,
        updatedAt = 1,
        deletedAt = null,
        deviceId = PAGE.deviceId,
    )

/**
 * The `deletedAt` that ADR 0007 gives, computed at once from all the copies: that of the newest
 * row, unless some ink is newer.
 *
 * @param rows `updatedAt` and `deletedAt` of each copy
 * @param inkDates `updatedAt` of every stroke and image
 */
internal fun expectedDeletedAt(rows: List<Pair<Long, Long?>>, inkDates: List<Long>): Long? {
    val newest = rows.maxOf { it.first }
    val deletions = rows.filter { it.first == newest }.map { it.second }
    // Changes made at the same time: not deleted first, then the first deletion.
    if (null in deletions) return null
    val deletedAt = deletions.minOf { checkNotNull(it) }
    return deletedAt.takeIf { inkDates.none { it > deletedAt } }
}

internal val PageContent.dates: List<Long>
    get() = strokes.map { it.updatedAt } + images.map { it.updatedAt }

/** Any state that a copy can have, clocks that are wrong included. */
internal class RandomCopies(private val random: Random) {
    private fun time(): Long =
        when (random.nextInt(20)) {
            0 -> FAR_FUTURE
            1 -> 0
            else -> random.nextLong(1, MAX_TIME + 1)
        }

    private fun deletedAt(): Long? = if (random.nextInt(3) == 0) time().coerceAtLeast(1) else null

    private fun device() = UUID(-1L, random.nextLong(3))

    /** @param isDamaged whether the same ID can have different ink */
    fun randomStroke(number: Int, isDamaged: Boolean = false): Stroke {
        val stroke = stroke(number).copy(updatedAt = time(), deletedAt = deletedAt())
        if (!isDamaged || random.nextInt(3) != 0) return stroke
        return when (random.nextInt(8)) {
            4 -> stroke.copy(width = random.nextInt(1, 4))
            5 -> stroke.copy(tool = StrokeTool.entries.random(random))
            6 -> stroke.copy(brushVersion = random.nextInt(3), createdAt = time())
            7 -> stroke.copy(opacity = listOf(null, 0, 255).random(random))
            0 -> stroke.copy(color = random.nextInt(3))
            1 -> stroke.copy(points = stroke(random.nextInt(3)).points)
            2 -> stroke.copy(deviceId = device(), opacity = 7)
            else -> stroke.copy(orderKey = FractionalIndex("a${random.nextInt(3)}"))
        }
    }

    fun randomImage(number: Int): PageImage =
        image(number)
            .copy(
                updatedAt = time(),
                deletedAt = deletedAt(),
                deviceId = device(),
                centerX = random.nextInt(3),
                assetHash = assetHash(random.nextInt(2)),
                isLocked = random.nextBoolean(),
                orderKey = FractionalIndex("a${random.nextInt(2)}"),
                createdAt = time(),
                centerY = random.nextInt(2),
                width = random.nextInt(1, 3),
                height = random.nextInt(1, 3),
                rotation = listOf(-0f, 0f, 1.5f).random(random),
                crop = listOf(ImageCrop.WHOLE, ImageCrop(0.5f, 0f, 1f, 1f)).random(random),
            )

    /** Without any ink one time out of three. */
    fun content(isDamaged: Boolean = false): PageContent {
        if (random.nextInt(3) == 0) return PageContent(emptyList())
        return PageContent(
            (0..3).filter { random.nextBoolean() }.map { randomStroke(it, isDamaged) },
            (0..1).filter { random.nextInt(3) == 0 }.map { randomImage(it) },
        )
    }

    fun page(number: Int = 1): Page {
        val page = pageOfTheApp(number)
        if (random.nextInt(3) != 0) return page
        val hash = assetHash(random.nextInt(2))
        // An imported page.
        return page.copy(
            format = PageFormat.CUSTOM,
            size = PageSize(random.nextInt(100, 102).toFloat(), random.nextInt(100, 102).toFloat()),
            source =
                if (random.nextBoolean()) PageSource(hash, PageSourceKind.IMAGE)
                else PageSource(hash, PageSourceKind.PDF, random.nextInt(2)),
        )
    }

    private fun pageOfTheApp(number: Int): Page =
        PAGE.copy(
                id = UUID(0x6000, number.toLong()),
                orderKey = FractionalIndex("a${random.nextInt(3)}"),
                background = PageBackground.entries.random(random),
                updatedAt = time(),
                deletedAt = deletedAt(),
                deviceId = device(),
                createdAt = time(),
            )
            .withFormat(PageFormat.PRESETS.random(random), PageOrientation.entries.random(random))

    fun pageState(number: Int = 1, isDamaged: Boolean = false) =
        PageState(page(number), content(isDamaged))

    fun notebook(): Notebook =
        NOTEBOOK.copy(
            title = "Title ${random.nextInt(3)}",
            defaultFormat = PageFormat.PRESETS.random(random),
            defaultOrientation = PageOrientation.entries.random(random),
            defaultBackground = PageBackground.entries.random(random),
            createdAt = time(),
            updatedAt = time(),
            deletedAt = deletedAt(),
            deviceId = device(),
        )
}
