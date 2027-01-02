package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.keyAfter
import com.anvret.androidnotes.data.keyBefore
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The image chosen with a finger. Another state of it makes another object. */
class SelectedImage
internal constructor(
    val page: Page,
    /** As it is saved. */
    val image: PageImage,
) {
    /** As it is on screen: not saved while a finger changes it, whole while it is cropped. */
    var shown: PageImage = image
        internal set

    val isChanging: Boolean
        get() = shown !== image
}

/**
 * The image chosen with a finger, and what is done to it. Each action is one edit of [ink]. It
 * follows the image (undo, redo), and is dropped when the image is gone or locked, or when its page
 * is no longer loaded or writable. It outlives the view, so a rotation keeps it. Main thread only.
 */
class ImageSelection(private val ink: NotebookInk) {
    /** Null if there is none. */
    var selected: SelectedImage? = null
        private set

    /**
     * The crop being chosen for the selected image, not saved yet. Null if there is none. It is
     * given up when the image is dropped, or changed by something else.
     */
    var crop: ImageCrop? = null
        private set

    private val _isCropping = MutableStateFlow(false)
    val isCropping: StateFlow<Boolean> = _isCropping.asStateFlow()

    /** Called when it is no longer the same, or shown elsewhere. Set by the view. */
    var onChanged: (() -> Unit)? = null

    /** Called when an image is chosen. Set by the [EditorSession]. */
    internal var onSelected: (() -> Unit)? = null

    /** Selects an image of [page]. Nothing happens if it cannot be changed. */
    fun select(page: Page, imageId: UUID) {
        val image = find(page.id, imageId) ?: return
        onSelected?.invoke()
        set(SelectedImage(page, image))
    }

    /** A change in progress is given up. */
    fun clear() = set(null)

    /** The ink or the pages changed. */
    internal fun follow() {
        val selected = selected ?: return
        val image = find(selected.page.id, selected.image.id)
        when {
            image == null -> clear()
            // A merge gave the page another paper: the limits of the image are not the same.
            ink.loadedPage(selected.page.id)?.size != selected.page.size -> clear()
            // Undone from the toolbar while another finger changes it: what is saved wins.
            image != selected.image -> set(SelectedImage(selected.page, image))
        }
    }

    private fun find(pageId: UUID, imageId: UUID): PageImage? {
        val pageInk = ink.pageInk(pageId)?.takeIf { it.readOnly == null }
        return pageInk?.images?.find {
            it.id == imageId && it.deletedAt == null && !it.isLocked
        }
    }

    /** Shows the image as [change] makes it from what is saved. Nothing is saved. */
    fun preview(change: (PageImage) -> PageImage) {
        val selected = selected ?: return
        selected.shown = change(selected.image)
        onChanged?.invoke()
    }

    /** The image stays as it is shown: one edit, or none if it is where it was. */
    fun finishChange() {
        val selected = selected ?: return
        if (selected.shown == selected.image) cancelChange()
        // The edit makes this selection follow. Refused, the image is back in place.
        else if (ink.changeImage(selected.page.id, selected.shown) == null) cancelChange()
    }

    /** The image goes back to what is saved. */
    fun cancelChange() {
        val selected = selected ?: return
        if (!selected.isChanging) return
        selected.shown = selected.image
        onChanged?.invoke()
    }

    // Crop

    /** Shows the whole selected image, to choose which part of it to keep. */
    fun startCrop() {
        val selected = selected ?: return
        crop = selected.image.crop
        selected.shown = selected.image.copy(crop = ImageCrop.WHOLE)
        _isCropping.value = true
        onChanged?.invoke()
    }

    /** Nothing is saved, and nothing happens without [startCrop]. */
    fun previewCrop(crop: ImageCrop) {
        if (this.crop == null) return
        this.crop = crop
        onChanged?.invoke()
    }

    /** Keeps the part that was chosen: one edit, or none if it is the same as before. */
    fun finishCrop() {
        val selected = selected ?: return
        val crop = crop ?: return
        cancelCrop()
        if (crop == selected.image.crop) return
        ink.changeImage(selected.page.id, selected.image.croppedTo(crop, selected.page.size))
    }

    /** The image shows what it did before. It stays selected. */
    fun cancelCrop() {
        if (crop == null) return
        endCrop()
        selected?.let { it.shown = it.image }
        onChanged?.invoke()
    }

    private fun endCrop() {
        if (crop == null) return
        crop = null
        _isCropping.value = false
    }

    private fun set(selected: SelectedImage?) {
        if (selected === this.selected) return
        endCrop()
        this.selected = selected
        onChanged?.invoke()
    }
}

/**
 * The [image] right above the next one that is not deleted, or null if it is the last one. Several
 * images can have the same key (ADR 0005): it then passes all those that share the key of the next
 * one, so that one press always changes something. In drawing order, as in [PageInk.images].
 */
fun List<PageImage>.broughtForward(image: PageImage): PageImage? {
    val shown = filter { it.deletedAt == null }
    val next = shown.getOrNull(shown.indexOfFirst { it.id == image.id } + 1)
    if (next == null || next.id == shown.first().id) return null
    // The deleted ones count: an undo can bring them back.
    return image.copy(orderKey = map { it.orderKey }.keyAfter(next.orderKey))
}

/** The [image] right below the previous one, like [broughtForward]. */
fun List<PageImage>.sentBackward(image: PageImage): PageImage? {
    val shown = filter { it.deletedAt == null }
    val previous = shown.getOrNull(shown.indexOfFirst { it.id == image.id } - 1) ?: return null
    return image.copy(orderKey = map { it.orderKey }.keyBefore(previous.orderKey))
}
