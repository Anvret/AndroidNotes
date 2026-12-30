package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.RenderNode
import com.anvret.androidnotes.model.Page
import kotlin.math.ceil

/**
 * The recorded background of a loaded page. It is in page units (mm), so scroll and zoom draw it
 * again with another transform, without recording it. The ink is not in it, see [DryLayer].
 */
class BackgroundNode(val page: Page) {
    /** Kept because [Page.size] allocates, and this is read for every frame. */
    val size = page.size

    private val node =
        RenderNode("Background").apply {
            setPosition(0, 0, ceil(size.widthMm).toInt(), ceil(size.heightMm).toInt())
        }

    /** Records the background if it is new, or if the system freed it. */
    fun record(renderer: PageRenderer) {
        if (node.hasDisplayList()) return
        val canvas = node.beginRecording()
        try {
            renderer.drawBackground(canvas, page)
        } finally {
            node.endRecording()
        }
    }

    /** [canvas] must be hardware accelerated and scaled to page units. */
    fun draw(canvas: Canvas) = canvas.drawRenderNode(node)

    fun release() = node.discardDisplayList()
}
