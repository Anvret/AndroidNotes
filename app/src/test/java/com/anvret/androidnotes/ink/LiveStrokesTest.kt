package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.model.Similarity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStrokesTest {
    private val live = LiveStrokes<String>()
    private val ink = PageInk(PageStrokes(emptyList()))
    private val area = MmBox(0f, 0f, 10f, 10f)

    @Test
    fun `one picture at a time, always of the last change`() {
        val first = checkNotNull(request(2.0))
        assertNull("busy", request(3.0))
        assertNull(live.picture)
        assertTrue(live.deliver(first, "2"))
        val second = checkNotNull(request(4.0))
        assertEquals("until the next one", "2", live.picture?.image)
        assertTrue(live.deliver(second, "4"))
        assertNull("nothing changed", request(4.0))
        assertNotNull(request(5.0))
    }

    @Test
    fun `a picture of a change that is over is refused`() {
        val first = checkNotNull(request(2.0))
        live.deliver(first, "2")
        val second = checkNotNull(request(3.0))
        live.cancel()
        assertTrue(second.isCanceled)
        assertFalse(live.deliver(second, "3"))
        assertEquals("still on screen until the page is drawn", "2", live.picture?.image)
        live.forget()
        assertNull(live.picture)
        assertNotNull(request(2.0))
    }

    private fun request(scale: Double) =
        live.request(ink, Similarity().apply { setScale(scale, 0.0, 0.0) }, true, area)
}
