package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.AssetHash
import java.io.IOException

/** An image that is now an asset, upright. */
data class ImportedImage(val hash: AssetHash, val widthPx: Int, val heightPx: Int)

/** Brings an image of the device in: JPEG or PNG, reduced if it is very large. */
interface ImageImporter {
    /**
     * Reads the image at [uri], as the picker of Android gave it, and stores it. [use] must save
     * that a page uses it before it returns, as in [AssetRepository.import]. Until then nothing is
     * visible: a failure or a cancellation leaves nothing. A cancellation never waits for the
     * source, which can be an app that downloads the file.
     *
     * Fails with an [ImageImportException] if the image cannot be used, and with another
     * [IOException] if the storage or [use] fails.
     */
    suspend fun <T> import(uri: String, use: suspend (ImportedImage) -> T): T
}

/** An image cannot be imported, whatever the state of the storage. */
class ImageImportException(val reason: Reason, cause: Throwable? = null) :
    IOException("Image not imported: $reason", cause) {
    enum class Reason {
        /** Neither JPEG nor PNG. */
        UNSUPPORTED,
        /** Cut short, or not decodable. */
        DAMAGED,
        TOO_LARGE,
        /** The app that has the file does not give it: gone, or not downloaded. */
        UNREADABLE,
    }
}
