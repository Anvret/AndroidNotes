package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.PageImage
import java.io.File

/** An image of a page to draw away from the screen. [file] is null if its asset is missing. */
class ImageFile(val image: PageImage, val file: File?)

/** The [images] that are not deleted, in the same order, with their files. */
suspend fun AssetRepository.filesOf(images: List<PageImage>): List<ImageFile> =
    images.filter { it.deletedAt == null }.map { ImageFile(it, find(it.assetHash)) }
