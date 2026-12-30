package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.RenderNode
import com.anvret.androidnotes.model.Page
import kotlin.math.ceil

/**
 * The recorded drawing of a loaded page, one [RenderNode] per layer. It is in page units (mm), so
 * scroll and zoom draw it again with another transform, without recording it.
 */
class PageNodes(val page: Page) {
    /** Kept because [Page.size] allocates, and this is read for every frame. */
    val size = page.size

    private val nodes =
        Array(PageLayer.entries.size) { index ->
            RenderNode(PageLayer.entries[index].name).apply {
                setPosition(
                    0,
                    0,
                    ceil(size.widthMm).toInt(),
                    ceil(size.heightMm).toInt(),
                )
            }
        }

    /** Records the layers that have no drawing: new ones, and those the system freed. */
    fun record(renderer: PageRenderer) {
        for (index in nodes.indices) {
            val node = nodes[index]
            if (node.hasDisplayList()) continue
            val canvas = node.beginRecording()
            try {
                renderer.drawLayer(canvas, page, PageLayer.entries[index])
            } finally {
                node.endRecording()
            }
        }
    }

    /** [canvas] must be hardware accelerated and scaled to page units. */
    fun draw(canvas: Canvas) {
        for (index in nodes.indices) canvas.drawRenderNode(nodes[index])
    }

    fun release() {
        for (node in nodes) node.discardDisplayList()
    }
}
