package com.anvret.androidnotes.data

import com.anvret.androidnotes.data.strokes.assetHash
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Gives images of 400 x 300 pixels, through [assets] like the real one. */
class FakeImageImporter(private val assets: AssetRepository = FakeAssetRepository()) :
    ImageImporter {
    /** While set, the file is not read before it is complete. */
    var gate: CompletableDeferred<Unit>? = null

    /** While set, a decoder that cannot be interrupted works until it is complete. */
    var codecGate: CompletableDeferred<Unit>? = null

    /** While set, the imports fail with it. */
    var failure: IOException? = null

    /** What was asked. */
    val uris = mutableListOf<String>()

    override suspend fun <T> import(uri: String, use: suspend (ImportedImage) -> T): T {
        uris += uri
        gate?.await()
        codecGate?.let { withContext(NonCancellable) { it.await() } }
        failure?.let { throw it }
        val open = { ByteArrayInputStream(ByteArray(1)) }
        return assets.import(open, expected = assetHash(uris.size)) {
            use(ImportedImage(it, widthPx = 400, heightPx = 300))
        }
    }
}
