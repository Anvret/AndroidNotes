package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.PageImage
import java.io.File
import java.util.UUID

/** An image of 40 x 20 mm around (70, 100) mm. */
fun testImage() =
    PageImage(
        id = UUID.randomUUID(),
        deviceId = UUID.randomUUID(),
        createdAt = 0,
        updatedAt = 0,
        deletedAt = null,
        orderKey = FractionalIndex.between(null, null),
        assetHash = AssetHash("0".repeat(64)),
        centerX = 70_000,
        centerY = 100_000,
        width = 40_000,
        height = 20_000,
    )

/** Red on its left half, [right] on the other one. */
fun halvesBitmap(width: Int, height: Int, right: Int = Color.BLUE): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawColor(Color.RED)
        val paint = Paint().apply { color = right }
        paint.blendMode = BlendMode.SRC
        canvas.drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), paint)
    }

/** A file in the cache of the app, deleted by nobody: the name must be the same each time. */
fun cacheFile(name: String) =
    File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, name)

fun Bitmap.saveTo(file: File, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG): File {
    file.outputStream().use { compress(format, 100, it) }
    return file
}
