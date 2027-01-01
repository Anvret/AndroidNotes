package com.anvret.androidnotes.model

import java.util.UUID

/**
 * An image placed in a page, under all its ink (ADR 0005). Unlike a stroke it can change:
 * [changedTo] makes its next state, which replaces this one. Timestamps are epoch milliseconds.
 *
 * [centerX], [centerY], [width], [height] and [rotation] place the **whole** image. [crop] only
 * hides a part of it: what stays visible does not move.
 *
 * The constructor throws [IllegalArgumentException] on values that cannot be drawn, so that no page
 * file is written that could not be read again.
 */
data class PageImage(
    val id: UUID,
    /** The device that wrote this state. */
    val deviceId: UUID,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    /** The place of the image among those of its page. */
    val orderKey: FractionalIndex,
    val assetHash: AssetHash,
    /** In micrometers from the left of the page. */
    val centerX: Int,
    /** In micrometers from the top of the page. */
    val centerY: Int,
    /** In micrometers, before the rotation. */
    val width: Int,
    /** In micrometers, before the rotation. */
    val height: Int,
    /** In radians around the center, clockwise. */
    val rotation: Float = 0f,
    val crop: ImageCrop = ImageCrop.WHOLE,
    /** A locked image ignores touches. */
    val isLocked: Boolean = false,
) {
    init {
        require(width > 0 && height > 0) { "Empty image: $width x $height" }
        require(rotation.isFinite()) { "Invalid rotation: $rotation" }
    }

    /**
     * This image once it looks like [state], for a change as well as for its undo (then [state] is
     * an old one). [updatedAt] always increases, even if the clock went back, because the newest
     * state wins.
     *
     * @param deviceId this device
     */
    fun changedTo(state: PageImage, deviceId: UUID, now: Long): PageImage =
        state.copy(
            id = id,
            createdAt = createdAt,
            deviceId = deviceId,
            updatedAt = maxOf(now, updatedAt + 1),
        )

    /** Tells which of two states of the same image wins: the newest, then the greater device ID. */
    fun isNewerThan(other: PageImage): Boolean =
        if (updatedAt != other.updatedAt) updatedAt > other.updatedAt
        else UUID_BYTE_ORDER.compare(deviceId, other.deviceId) > 0

    companion object {
        /** From the bottom to the top. */
        val DRAWING_ORDER: Comparator<PageImage> =
            compareBy<PageImage> { it.orderKey }.thenBy(UUID_BYTE_ORDER) { it.id }
    }
}

/**
 * The visible part of an image, in fractions of the whole image: from 0 to 1, from the top left.
 */
data class ImageCrop(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(
            0f <= left && left < right && right <= 1f && 0f <= top && top < bottom && bottom <= 1f,
        ) {
            "Invalid crop: $this"
        }
    }

    companion object {
        val WHOLE = ImageCrop(0f, 0f, 1f, 1f)
    }
}
