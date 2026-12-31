package com.anvret.androidnotes.data.merge

import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.Stroke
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
        return when (random.nextInt(4)) {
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
            )

    /** Without any ink one time out of three. */
    fun content(isDamaged: Boolean = false): PageContent {
        if (random.nextInt(3) == 0) return PageContent(emptyList())
        return PageContent(
            (0..3).filter { random.nextBoolean() }.map { randomStroke(it, isDamaged) },
            (0..1).filter { random.nextInt(3) == 0 }.map { randomImage(it) },
        )
    }

    fun page(number: Int = 1): Page =
        PAGE.copy(
                id = UUID(0x6000, number.toLong()),
                orderKey = FractionalIndex("a${random.nextInt(3)}"),
                background = PageBackground.entries.random(random),
                updatedAt = time(),
                deletedAt = deletedAt(),
                deviceId = device(),
            )
            .withFormat(PageFormat.PRESETS.random(random), PageOrientation.entries.random(random))

    fun pageState(number: Int = 1, isDamaged: Boolean = false) =
        PageState(page(number), content(isDamaged))

    fun notebook(): Notebook =
        NOTEBOOK.copy(
            title = "Title ${random.nextInt(3)}",
            defaultFormat = PageFormat.PRESETS.random(random),
            updatedAt = time(),
            deletedAt = deletedAt(),
            deviceId = device(),
        )
}
