package com.anvret.androidnotes.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * The picture of a page, or [placeholder] while there is none. The picture is only in memory while
 * this is in the composition, so a lazy list of any length can show them.
 *
 * @param thumbnail the WebP images of `ThumbnailRepository`, or null for no picture. Remember it:
 *   another instance is read again from the start.
 */
@Composable
fun PageThumbnail(
    thumbnail: Flow<ByteArray?>,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    alignment: Alignment = Alignment.Center,
    placeholder: @Composable () -> Unit = {},
) {
    val image by
        produceState<ImageBitmap?>(initialValue = null, thumbnail) {
            thumbnail.collect { webp -> value = webp?.let { decode(it) } }
        }
    val shown = image
    if (shown == null) {
        placeholder()
    } else {
        Image(
            bitmap = shown,
            contentDescription = null,
            modifier = modifier,
            alignment = alignment,
            contentScale = contentScale,
        )
    }
}

private suspend fun decode(webp: ByteArray): ImageBitmap? =
    withContext(Dispatchers.Default) {
        BitmapFactory.decodeByteArray(webp, 0, webp.size)?.asImageBitmap()
    }
