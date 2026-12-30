package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID

/**
 * What [hitTest] was asked to prepare for the pages on screen, while a tool that touches strokes is
 * chosen. Main thread only.
 */
class HitPreparations(private val session: EditorSession, private val hitTest: StrokeHitTest) {
    /** By page ID. */
    private val prepared = HashMap<UUID, HitPreparation>()
    private var preparedTool: StrokeTool? = null

    /**
     * Gets the pages on screen ready to be measured, off the main thread, and gives up those that
     * are not on screen any more. Cheap to call again: a page is done again only if its ink
     * changed, and then only for its new strokes.
     *
     * @param onlyTool ignores the strokes of the other tools, unless it is null
     */
    fun prepare(onlyTool: StrokeTool? = null) {
        val viewport = session.viewport
        val visible = viewport.firstVisiblePage..viewport.lastVisiblePage
        if (onlyTool != preparedTool) cancel()
        preparedTool = onlyTool
        val entries = prepared.entries.iterator()
        while (entries.hasNext()) {
            val (pageId, preparation) = entries.next()
            if (visible.any { session.pages[it].id == pageId }) continue
            preparation.isCanceled = true
            entries.remove()
        }
        for (index in visible) {
            val pageId = session.pages[index].id
            val ink = session.ink.pageInk(pageId) ?: continue
            val last = prepared[pageId]
            if (ink.readOnly != null || last?.ink === ink) continue
            last?.isCanceled = true
            val preparation = HitPreparation(ink, viewport.visiblePart(index), onlyTool)
            prepared[pageId] = preparation
            hitTest.prepare(preparation)
        }
    }

    /** The tool is not chosen any more, or the view goes away. */
    fun cancel() {
        if (prepared.isEmpty()) return
        for (preparation in prepared.values) preparation.isCanceled = true
        prepared.clear()
    }
}
