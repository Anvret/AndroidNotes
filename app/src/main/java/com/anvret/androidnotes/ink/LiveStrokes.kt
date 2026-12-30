package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Similarity

/** What a worker needs to draw the strokes of a selection as a change makes them. */
class LiveRequest(
    /** Before the change. */
    val strokes: PageInk,
    /** In millimeters. */
    val change: Similarity,
    val keepsWidths: Boolean,
    /** The part of the page to draw. */
    val area: MmBox,
) {
    /** Set by the main thread to spare the worker a useless drawing. */
    @Volatile var isCanceled = false
}

/**
 * Pictures of selected strokes drawn again during a resize or a rotation, for those that would not
 * look right if only their tiles were (see [SelectedStrokes.looksDifferent]). One is drawn at a
 * time, always for the last change: until the next one, the last one is stretched to follow the
 * stylus. So it can be late by its details, never by its place.
 *
 * The type of the bitmaps is a parameter to test this without Android. Main thread only.
 */
class LiveStrokes<B : Any> {
    /** The last picture. [image] is null if there is no ink in its area. */
    class Picture<B : Any>(val image: B?, val area: MmBox, val change: Similarity)

    var picture: Picture<B>? = null
        private set

    private var request: LiveRequest? = null

    /** Returns what to draw now, or null if a worker is busy or if the picture is right. */
    fun request(
        strokes: PageInk,
        change: Similarity,
        keepsWidths: Boolean,
        area: MmBox,
    ): LiveRequest? {
        if (request != null || picture?.change?.isSameAs(change) == true) return null
        return LiveRequest(strokes, change, keepsWidths, area).also { request = it }
    }

    /** Takes the result of [request], unless it was canceled. Returns whether it did. */
    fun deliver(request: LiveRequest, image: B?): Boolean {
        if (request !== this.request) return false
        this.request = null
        picture = Picture(image, request.area, request.change)
        return true
    }

    /** The change is over. The last picture can still be on screen. */
    fun cancel() {
        request?.isCanceled = true
        request = null
    }

    /** Before another change. */
    fun forget() {
        cancel()
        picture = null
    }
}
