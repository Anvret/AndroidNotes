package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The locked images of a page, shown so that a tap unlocks one. It ends when none is left, or when
 * the page is no longer loaded or writable. It outlives the view, so a rotation keeps it. Main
 * thread only.
 */
class ImageUnlocking(private val ink: NotebookInk) {
    /** Null when it is not in progress. */
    var page: Page? = null
        private set

    /** Those still locked, from the bottom to the top. */
    var images: List<PageImage> = emptyList()
        private set

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    /** Called when what is shown changes. Set by the view. */
    var onChanged: (() -> Unit)? = null

    /** Called when it starts. Set by the [EditorSession]. */
    internal var onStarted: (() -> Unit)? = null

    /** Shows the locked images of [page]. Nothing happens if it has none. */
    fun start(page: Page) {
        val locked = ink.lockedImages(page.id)
        if (locked.isEmpty()) return
        onStarted?.invoke()
        this.page = page
        images = locked
        _isActive.value = true
        onChanged?.invoke()
    }

    fun stop() {
        if (page == null) return
        page = null
        images = emptyList()
        _isActive.value = false
        onChanged?.invoke()
    }

    /** The ink or the pages changed. */
    internal fun follow() {
        val page = page ?: return
        images = ink.lockedImages(page.id)
        if (images.isEmpty()) stop()
    }

    /**
     * Unlocks the topmost locked image there, in one edit, even if one that is not locked covers
     * it: tapping again unlocks the next one below. Beside them, it ends.
     *
     * @param minSide the smallest side of what a finger can hit, in millimeters like the place
     */
    fun tap(xMm: Float, yMm: Float, minSide: Float) {
        val page = page ?: return
        val image = images.imageAt(xMm, yMm, minSide, withLocked = true)
        if (image == null) stop() else ink.unlockImage(page.id, image)
    }
}

/** From the bottom to the top. None if the page is not loaded, or cannot be written on. */
fun NotebookInk.lockedImages(pageId: UUID): List<PageImage> {
    val pageInk = pageInk(pageId)?.takeIf { it.readOnly == null } ?: return emptyList()
    return pageInk.images.filter { it.isLocked && it.deletedAt == null }
}

/** Returns null like [NotebookInk.changeImage]. */
fun NotebookInk.unlockImage(pageId: UUID, image: PageImage): PageImage? =
    changeImage(pageId, image.copy(isLocked = false))
