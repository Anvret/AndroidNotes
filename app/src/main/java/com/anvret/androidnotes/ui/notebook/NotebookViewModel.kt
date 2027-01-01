package com.anvret.androidnotes.ui.notebook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.Edit
import com.anvret.androidnotes.data.ImageImporter
import com.anvret.androidnotes.data.ImportedImage
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.InkEdits
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageActionException
import com.anvret.androidnotes.data.PageEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.ThumbnailRepository
import com.anvret.androidnotes.data.ToolSettingsRepository
import com.anvret.androidnotes.data.ToolbarRepository
import com.anvret.androidnotes.export.NotebookExporter
import com.anvret.androidnotes.ink.EditHistory
import com.anvret.androidnotes.ink.EditorSession
import com.anvret.androidnotes.ink.NotebookInk
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.ink.broughtForward
import com.anvret.androidnotes.ink.lockedImages
import com.anvret.androidnotes.ink.newImagePlace
import com.anvret.androidnotes.ink.sentBackward
import com.anvret.androidnotes.ink.unlockImage
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import com.anvret.androidnotes.model.ToolbarPosition
import com.anvret.androidnotes.ui.export.PdfExport
import com.anvret.androidnotes.ui.export.PdfExportUiState
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class NotebookUiState(
    /** 0 until the pages are loaded. */
    val pageCount: Int = 0,
    /** The page being read, from 1. 0 if there is none. */
    val currentPage: Int = 0,
    /** The pages could not be read. The user can try again. */
    val loadFailed: Boolean = false,
    /** The user has swiped once past the last page: the next swipe creates one. */
    val invitesToCreatePage: Boolean = false,
    /** Null while it is closed. */
    val pageOverview: PageOverviewUiState? = null,
    val toolbar: ToolbarUiState = ToolbarUiState(),
    /** Null when it is closed. */
    val pageMenu: PageMenuUiState? = null,
    /** Null when it is closed. */
    val imageMenu: ImageMenuUiState? = null,
    /** An image is being imported. The notebook can be used meanwhile. */
    val isImportingImage: Boolean = false,
    /** Why the page being read cannot be written on, or null if it can. */
    val readOnly: ReadOnlyReason? = null,
    /** Some ink could not be written: it is only in memory for now, and is tried again. */
    val hasUnsavedInk: Boolean = false,
    /** Strokes or images are selected with the lasso. */
    val hasSelection: Boolean = false,
    /** There are strokes among them. */
    val canRecolorSelection: Boolean = false,
    /** What the fingers do to the images instead of the usual, or null. */
    val imageMode: ImageMode? = null,
    /** The last page action that failed, until [NotebookViewModel.onPageErrorShown]. */
    val pageError: PageError? = null,
    /** The PDF export of a page, or null if there is none. */
    val export: PdfExportUiState? = null,
)

/** Apart from the rest, so that the toolbar does not recompose when a scroll changes the page. */
data class ToolbarUiState(
    /** What the stylus does: the tool chosen here, or the one its buttons give. */
    val tool: Tool = Tool.PEN,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val showRulerButton: Boolean = false,
    val isRulerShown: Boolean = false,
    /** How many favorite colors, and how many favorite widths, are shown. */
    val favoriteCount: Int = AppSettings().favoriteCount,
    val toolSettings: ToolSettings = ToolSettings(),
    /** Null until it is loaded. */
    val position: ToolbarPosition? = null,
)

class NotebookViewModel(
    private val notebookId: UUID,
    private val repository: NotebookRepository,
    private val thumbnailRepository: ThumbnailRepository,
    private val settingsRepository: SettingsRepository,
    private val toolbarRepository: ToolbarRepository,
    private val toolSettingsRepository: ToolSettingsRepository,
    private val strokeRepository: StrokeRepository,
    private val assetRepository: AssetRepository,
    private val imageImporter: ImageImporter,
    private val openNotebooks: OpenNotebooks,
    private val exporter: NotebookExporter,
    deviceId: suspend () -> UUID,
    computing: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    /** What the ink canvas works with, without going through [uiState]. */
    val session =
        EditHistory().let { history ->
            val ink =
                NotebookInk(
                    strokeRepository,
                    viewModelScope,
                    history,
                    deviceId,
                    computing = computing,
                )
            EditorSession(ink, history)
        }

    private val _uiState = MutableStateFlow(NotebookUiState())
    val uiState: StateFlow<NotebookUiState> = _uiState.asStateFlow()

    /** In the order the user made them. */
    private val pendingMoves = mutableListOf<PendingMove>()

    private val export =
        PdfExport(viewModelScope) { state -> _uiState.update { it.copy(export = state) } }

    private var loading: Job? = null
    private var settingsFollowing: Job? = null
    private var inkCheck: Job? = null
    private var pageCreation: Job? = null
    private var imageImport: Job? = null

    /** The images of the page of the open image menu, as they were when it opened. */
    private var menuImages: List<PageImage>? = null

    /** Changes at each import and each cancel: an old import that ends late says nothing. */
    private var imageImportNumber = 0

    /** Held while an imported image is put on its page: leaving the notebook waits for it. */
    private val imagePlacement = Mutex()

    init {
        openNotebooks.open(notebookId, session.ink)
        viewModelScope.launch {
            session.currentPage.collect { index ->
                _uiState.update { it.copy(currentPage = index + 1) }
                refreshPageOverview()
                refreshReadOnly()
            }
        }
        session.onPagesUpdated = ::onPagesUpdated
        session.onInkFollowed = ::followImageMenu
        session.ink.onStrokeRefused = ::onReadOnlyPageTouched
        viewModelScope.launch { session.ink.readOnlyPages.collect { refreshReadOnly() } }
        viewModelScope.launch {
            strokeRepository.unsavedPages.collect { pages ->
                _uiState.update { it.copy(hasUnsavedInk = pages.isNotEmpty()) }
            }
        }
        viewModelScope.launch {
            session.history.state.collect { history ->
                updateToolbar { it.copy(canUndo = history.canUndo, canRedo = history.canRedo) }
            }
        }
        viewModelScope.launch {
            session.selection.isActive.collect { isActive ->
                _uiState.update { it.copy(hasSelection = isActive) }
            }
        }
        viewModelScope.launch {
            session.selection.hasStrokes.collect { hasStrokes ->
                _uiState.update { it.copy(canRecolorSelection = hasStrokes) }
            }
        }
        viewModelScope.launch {
            combine(session.images.isCropping, session.unlocking.isActive) { isCropping, isUnlocking
                    ->
                    when {
                        isCropping -> ImageMode.CROP
                        isUnlocking -> ImageMode.UNLOCK
                        else -> null
                    }
                }
                .collect { mode -> _uiState.update { it.copy(imageMode = mode) } }
        }
        viewModelScope.launch {
            session.tools.tool.collect { tool -> updateToolbar { it.copy(tool = tool) } }
        }
        followSettings()
        viewModelScope.launch { loadToolbar() }
        load()
    }

    /** Reads the pages and follows their changes. Called again to retry after a failure. */
    fun load() {
        loading?.cancel()
        _uiState.update { it.copy(loadFailed = false) }
        loading = viewModelScope.launch {
            openNotebooks.awaitCleanup(notebookId)
            try {
                repository.pages(notebookId).collect { session.updatePages(it) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loadFailed = true, pageOverview = null) }
            }
        }
    }

    private fun onPagesUpdated() {
        val pages = session.pages
        _uiState.update {
            it.copy(pageCount = pages.size, pageMenu = it.pageMenu?.follow(pages))
        }
        refreshPageOverview()
        refreshReadOnly()
    }

    private fun refreshReadOnly() {
        val pageId = session.pages.getOrNull(session.currentPage.value)?.id
        val reason = session.ink.readOnlyPages.value[pageId]
        _uiState.update { it.copy(readOnly = reason) }
    }

    /** The stylus landed on a read-only page, which may not be the one being read. */
    fun onReadOnlyPageTouched() = _uiState.update { it.copy(pageError = PageError.NOT_WRITABLE) }

    /**
     * The notebook is on screen, maybe again after the settings. If they could not be read, they
     * are now.
     */
    fun onStart() {
        if (settingsFollowing?.isActive != true) followSettings()
    }

    /** The notebook is not on screen any more: the app is in the background, or another screen. */
    fun onStop() = session.ink.compact()

    /** To call before another screen opens: the stylus may still be writing. */
    fun onLeaving() = session.finishGestures()

    // Thumbnail view of the pages

    fun openPageOverview() = _uiState.update { it.copy(pageOverview = pageOverview()) }

    fun closePageOverview() = _uiState.update { it.copy(pageOverview = null) }

    /** Goes to a page chosen in the thumbnail view. */
    fun openPage(id: UUID) {
        closePageOverview()
        session.showPage(id)
    }

    /** The picture of a page, as the bytes of a WebP image. */
    fun thumbnail(page: Page, theme: PageTheme): Flow<ByteArray> =
        thumbnailRepository.thumbnail(page, theme)

    /** Moves a page right after another, or to the start. Shown at once, taken back if it fails. */
    fun movePage(pageId: UUID, afterPageId: UUID?) {
        val move = PendingMove(pageId, afterPageId)
        pendingMoves += move
        refreshPageOverview()
        viewModelScope.launch {
            try {
                val edit = session.history.perform { repository.movePage(pageId, afterPageId) }
                if (edit == null) pendingMoves -= move else move.savedAt = edit.after.updatedAt
            } catch (e: IOException) {
                pendingMoves -= move
                _uiState.update { it.copy(pageError = e.toPageError()) }
            }
            refreshPageOverview()
        }
    }

    /** To call when the pages, the page being read or the pending moves change. */
    private fun refreshPageOverview() {
        pendingMoves.removeAll { it.isIn(session.pages) }
        if (_uiState.value.pageOverview != null) openPageOverview()
    }

    private fun pageOverview() =
        PageOverviewUiState(
            pages = pendingMoves.fold(session.pages) { pages, move -> move.applyTo(pages) },
            currentPageId = session.pages.getOrNull(session.currentPage.value)?.id,
        )

    fun selectTool(tool: Tool) {
        session.tool = tool
    }

    // Strokes and images selected with the lasso. Nothing happens if there are none any more.

    /** The color of the selected strokes, to start from when choosing another one. */
    val selectionColor: Int?
        get() = session.selection.color

    /** Those of the selected strokes: they do not show the same color alike on a dark page. */
    val selectionTools: Set<StrokeTool>
        get() = session.selection.tools

    fun deleteSelection() = session.selection.delete()

    fun recolorSelection(color: Int) = session.selection.recolor(color)

    fun copySelection() = session.selection.copy()

    /**
     * Pastes what was copied where the page menu was opened, and selects it: the lasso is then the
     * tool, to move it. All of it is pasted, or nothing.
     */
    fun paste() {
        val menu = _uiState.value.pageMenu ?: return
        closePageMenu()
        val pageId = menu.page.id
        val place = session.pointOnPage(pageId, menu.xPx, menu.yPx) ?: return
        // Another copy can be made while the assets are registered.
        val copied = session.selection.copied
        viewModelScope.launch {
            session.ink.awaitLoaded(pageId)
            if (session.ink.pageInk(pageId)?.readOnly != null) {
                onReadOnlyPageTouched()
                return@launch
            }
            try {
                for (hash in copied?.assets.orEmpty()) assetRepository.addToPage(pageId, hash)
            } catch (e: IOException) {
                // A page that has only the rows of some assets is not changed.
                _uiState.update { it.copy(pageError = e.toPageError()) }
                return@launch
            }
            // First, because another tool drops the selection.
            selectTool(Tool.LASSO)
            session.selection.paste(menu.page, place.x, place.y, copied)
        }
    }

    fun showRuler(isShown: Boolean) {
        session.showRuler(isShown)
        updateToolbar { it.copy(isRulerShown = isShown) }
    }

    /** Remembers where the user dropped the toolbar. */
    fun moveToolbar(position: ToolbarPosition) {
        updateToolbar { it.copy(position = position) }
        viewModelScope.launch {
            try {
                toolbarRepository.savePosition(position)
            } catch (_: IOException) {
                // Not worth a message: the bar stays there until the notebook is closed.
            }
        }
    }

    /** Changes the favorites or the options of the tools. */
    fun changeToolSettings(transform: (ToolSettings) -> ToolSettings) {
        showToolSettings(transform(session.toolSettings))
        viewModelScope.launch {
            try {
                // On what is saved: if it could not be read, the defaults must not replace it.
                toolSettingsRepository.update(transform)
            } catch (_: IOException) {
                // Not worth a message: the change stays until the notebook is closed.
            }
        }
    }

    private fun showToolSettings(toolSettings: ToolSettings) {
        session.toolSettings = toolSettings
        updateToolbar { it.copy(toolSettings = toolSettings) }
    }

    private fun updateToolbar(transform: (ToolbarUiState) -> ToolbarUiState) = _uiState.update {
        it.copy(toolbar = transform(it.toolbar))
    }

    private fun followSettings() {
        settingsFollowing = viewModelScope.launch { applySettings() }
    }

    private suspend fun applySettings() {
        try {
            settingsRepository.settings.collect { settings ->
                session.tools.mode = settings.stylusButtonMode
                session.scribbleToErase = settings.scribbleToErase
                updateToolbar {
                    it.copy(
                        showRulerButton = settings.showRulerButton,
                        favoriteCount = settings.favoriteCount,
                    )
                }
                // Without its button, nothing could hide it.
                if (!settings.showRulerButton) showRuler(false)
            }
        } catch (_: IOException) {
            // The toolbar keeps what it shows: a notebook can be used without the settings.
        }
    }

    /** The position comes last, because it shows the toolbar. */
    private suspend fun loadToolbar() {
        try {
            showToolSettings(toolSettingsRepository.toolSettings())
        } catch (_: IOException) {
            // The tools keep their defaults.
        }
        val position =
            try {
                toolbarRepository.position()
            } catch (_: IOException) {
                // The toolbar is the only way back: it is shown whatever happens.
                ToolbarPosition.DEFAULT
            }
        updateToolbar { it.copy(position = position) }
    }

    // Images

    /** The file of an image, or null if it is missing. */
    suspend fun findAsset(hash: AssetHash): File? = assetRepository.find(hash)

    /** The page that gets the image the user is about to choose, or null if it cannot be. */
    fun pageForImage(): UUID? {
        if (imageImport?.isActive == true) return null
        val pageId = session.pages.getOrNull(session.currentPage.value)?.id
        if (session.ink.readOnlyPages.value[pageId] == null) return pageId
        onReadOnlyPageTouched()
        return null
    }

    fun onImagePickerMissing() = _uiState.update {
        it.copy(pageError = PageError.NO_IMAGE_PICKER)
    }

    /**
     * Adds the image at [uri] in the middle of a page, over the others, and selects it, unless
     * another one is being cropped or unlocked. Does nothing while another one is being imported.
     *
     * Android can close this screen while the picker is over it. That removes the page if it was an
     * empty last one: the image then goes on a new page at the end.
     */
    fun importImage(uri: String, pageId: UUID) {
        if (imageImport?.isActive == true) return
        val number = ++imageImportNumber
        _uiState.update { it.copy(isImportingImage = true) }
        imageImport = viewModelScope.launch {
            try {
                val target = pageId.takeIf { hasPage(it) }
                imageImporter.import(uri) { image ->
                    // Once started, it goes to its end, even if the notebook is left.
                    withContext(Dispatchers.Main.immediate) {
                        withContext(NonCancellable) {
                            imagePlacement.withLock { placeImage(image, target) }
                        }
                    }
                }
            } catch (e: IOException) {
                if (number == imageImportNumber) {
                    _uiState.update { it.copy(pageError = e.toImageError()) }
                }
            } finally {
                if (number == imageImportNumber) {
                    _uiState.update { it.copy(isImportingImage = false) }
                }
            }
        }
    }

    private suspend fun hasPage(pageId: UUID): Boolean {
        openNotebooks.awaitCleanup(notebookId)
        return repository.pages(notebookId).first().any { it.id == pageId }
    }

    /** On a new page at the end if [target] is null. */
    private suspend fun placeImage(image: ImportedImage, target: UUID?) {
        val pageId = target ?: newPageForImage()
        val page =
            repository.pages(notebookId).first().find { it.id == pageId }
                ?: throw PageActionException(PageActionException.Reason.PAGE_MISSING)
        session.onAssetStored?.invoke()
        assetRepository.addToPage(pageId, image.hash)
        val place = newImagePlace(page.size, image.widthPx, image.heightPx)
        val added = session.ink.addImage(page, image.hash, place)
        if (added == null) {
            onReadOnlyPageTouched()
            return
        }
        // The crop, or the unlocking, that the user started meanwhile goes on.
        if (session.isEditingImages) return
        session.revealPage(pageId)
        session.images.select(page, added.id)
    }

    private suspend fun newPageForImage(): UUID {
        val edit = session.history.perform { repository.appendPage(notebookId) }
        return checkNotNull(edit).pageId
    }

    /** Another one can start at once, even if this one takes a while to stop. */
    fun cancelImageImport() {
        imageImport?.cancel()
        imageImport = null
        imageImportNumber++
        _uiState.update { it.copy(isImportingImage = false) }
    }

    /** Opens the menu of [image], pressed at this place of the canvas, and selects it. */
    fun openImageMenu(page: Page, image: PageImage, xPx: Float, yPx: Float) {
        val images = session.ink.pageInk(page.id)?.images ?: return
        session.images.select(page, image.id)
        val menu =
            ImageMenuUiState(
                pageId = page.id,
                imageId = image.id,
                xPx = xPx,
                yPx = yPx,
                canBringForward = images.broughtForward(image) != null,
                canSendBackward = images.sentBackward(image) != null,
            )
        menuImages = images
        _uiState.update { it.copy(imageMenu = menu) }
    }

    fun closeImageMenu() {
        menuImages = null
        _uiState.update { it.copy(imageMenu = null) }
    }

    /** What the menu says may not be true any more once an image of its page changed (a merge). */
    private fun followImageMenu() {
        val menu = _uiState.value.imageMenu ?: return
        if (session.ink.pageInk(menu.pageId)?.images != menuImages) closeImageMenu()
    }

    fun bringImageForward() = changeMenuImage { images, image -> images.broughtForward(image) }

    fun sendImageBackward() = changeMenuImage { images, image -> images.sentBackward(image) }

    /** Shows the whole image, with handles around the part to keep. */
    fun cropImage() {
        val menu = _uiState.value.imageMenu ?: return
        closeImageMenu()
        // Something else may have dropped it since.
        if (session.images.selected?.image?.id != menu.imageId) {
            val page = session.pages.find { it.id == menu.pageId } ?: return
            session.images.select(page, menu.imageId)
        }
        if (session.images.selected?.image?.id == menu.imageId) session.images.startCrop()
    }

    /** Still to confirm. The handles alone could not get there: they stay on screen. */
    fun cropToWholeImage() = session.images.previewCrop(ImageCrop.WHOLE)

    fun confirmImageCrop() = session.images.finishCrop()

    /** Leaves the [ImageMode]. A crop that is not confirmed is given up. */
    fun closeImageMode() {
        session.images.cancelCrop()
        session.unlocking.stop()
    }

    /** The image then ignores the fingers, until [unlockImages]. */
    fun lockImage() = changeMenuImage { _, image -> image.copy(isLocked = true) }

    /**
     * Unlocks the locked image of the page of the open menu, and selects it to show which one it
     * is. If there are several, shows them: a tap unlocks one.
     */
    fun unlockImages() {
        val page = (_uiState.value.pageMenu ?: return).page
        closePageMenu()
        val image = session.ink.lockedImages(page.id).singleOrNull()
        if (image == null) {
            session.unlocking.start(page)
        } else if (session.ink.unlockImage(page.id, image) != null) {
            session.images.select(page, image.id)
        }
    }

    fun deleteImage() {
        val menu = _uiState.value.imageMenu ?: return
        closeImageMenu()
        val image = session.ink.pageInk(menu.pageId)?.images?.find { it.id == menu.imageId }
        if (image != null) session.ink.deleteImage(menu.pageId, image)
    }

    /** Changes the image of the open menu as it is now. Nothing if it is gone meanwhile. */
    private fun changeMenuImage(change: (List<PageImage>, PageImage) -> PageImage?) {
        val menu = _uiState.value.imageMenu ?: return
        closeImageMenu()
        val images = session.ink.pageInk(menu.pageId)?.images ?: return
        val image = images.find { it.id == menu.imageId } ?: return
        change(images, image)?.let { session.ink.changeImage(menu.pageId, it) }
    }

    // Page menu

    /** Opens the menu of [page], pressed at this place of the canvas. */
    fun openPageMenu(page: Page, xPx: Float, yPx: Float) {
        val pages = session.pages
        val menu =
            PageMenuUiState(
                page = page,
                pageNumber = pages.indexOfFirst { it.id == page.id } + 1,
                xPx = xPx,
                yPx = yPx,
                canDelete = pages.size > 1,
                canPaste = session.selection.hasCopy,
                hasLockedImages = session.ink.lockedImages(page.id).isNotEmpty(),
            )
        _uiState.update { it.copy(pageMenu = menu) }
        inkCheck?.cancel()
        inkCheck = viewModelScope.launch {
            val isEmpty =
                try {
                    !strokeRepository.hasInk(page)
                } catch (_: IOException) {
                    // Unknown: the format stays as it is.
                    false
                }
            _uiState.update { it.copy(pageMenu = it.pageMenu?.copy(canChangeFormat = isEmpty)) }
            // Its images were not known yet if the page was still being read.
            session.ink.awaitLoaded(page.id)
            val hasLocked = session.ink.lockedImages(page.id).isNotEmpty()
            _uiState.update { it.copy(pageMenu = it.pageMenu?.copy(hasLockedImages = hasLocked)) }
        }
    }

    fun closePageMenu() {
        inkCheck?.cancel()
        _uiState.update { it.copy(pageMenu = null) }
    }

    fun setPageFormat(pageId: UUID, format: PageFormat, orientation: PageOrientation) = editPages {
        repository.setPageFormat(pageId, format, orientation)
    }

    fun setPageBackground(pageId: UUID, background: PageBackground) = editPages {
        repository.setPageBackground(pageId, background)
    }

    fun insertPageBefore(pageId: UUID) =
        editPages(showPage = true) { repository.insertPageBefore(pageId) }

    fun insertPageAfter(pageId: UUID) =
        editPages(showPage = true) { repository.insertPageAfter(pageId) }

    fun duplicatePage(pageId: UUID) =
        editPages(showPage = true) { repository.duplicatePage(pageId) }

    /** Never deletes the only page, even if the menu was opened before another one was deleted. */
    fun deletePage(pageId: UUID) = editPages {
        val isOnlyPage = repository.pages(notebookId).first().singleOrNull()?.id == pageId
        if (isOnlyPage) null else repository.deletePage(pageId)
    }

    /** Makes a PDF of one page, then shares it. */
    fun exportPage(pageId: UUID) {
        closePageMenu()
        export.start(
            flow {
                // Strokes written while the page was being read are saved at the end of the read.
                session.ink.awaitLoaded(pageId)
                emitAll(exporter.export(notebookId, pageId))
            },
        )
    }

    /** Cancels the export, or ends it once its result is read. */
    fun closeExport() = export.close()

    fun onPageErrorShown() = _uiState.update { it.copy(pageError = null) }

    /**
     * Every page action goes through here, except [movePage]. The undo history keeps its edit. With
     * [showPage], scrolls to the page of the edit.
     */
    private fun editPages(showPage: Boolean = false, action: suspend () -> PageEdit?): Job {
        closePageMenu()
        return viewModelScope.launch {
            try {
                val edit = session.history.perform(action) ?: return@launch
                if (showPage) session.showPage(edit.pageId)
            } catch (e: IOException) {
                _uiState.update { it.copy(pageError = e.toPageError()) }
            }
        }
    }

    // Undo and redo

    /** Undoes the last edit, or the one still being saved. Does nothing if there is none. */
    fun undo() {
        changeHistory { undo { applyEdit(it) } }
    }

    fun redo() {
        changeHistory { redo { applyEdit(it) } }
    }

    private fun changeHistory(change: suspend EditHistory.() -> Unit) {
        // What it shows may not be true any more.
        closePageMenu()
        closeImageMenu()
        viewModelScope.launch {
            try {
                session.history.change()
            } catch (e: IOException) {
                _uiState.update { it.copy(pageError = e.toPageError()) }
            }
        }
    }

    /** Does an edit of the history again, and shows its page. */
    private suspend fun applyEdit(edit: Edit) {
        when (edit) {
            is PageEdit -> {
                // Before a page goes away: the next one then takes its place on screen.
                if (edit.after.deletedAt != null) session.revealPage(edit.pageId)
                val page = repository.applyPageEdit(edit)
                if (page.deletedAt == null) session.revealPage(page.id, page.updatedAt)
            }
            is InkEdit -> {
                session.ink.apply(edit)
                session.revealPage(edit.pageId)
            }
            is InkEdits -> {
                session.ink.apply(edit.edits)
                session.revealPage(edit.pageId)
            }
        }
    }

    // New page at the end

    fun showNewPageInvitation(isShown: Boolean) = _uiState.update {
        it.copy(invitesToCreatePage = isShown)
    }

    /** Adds a page at the end and shows it. Does nothing while another one is being created. */
    fun createPage() {
        if (pageCreation?.isActive == true) return
        pageCreation = editPages(showPage = true) { repository.appendPage(notebookId) }
    }

    /**
     * The user has left the notebook, and its canvas is gone. Not called by a rotation, nor when
     * the app goes to the background.
     */
    override fun onCleared() {
        session.ink.close()
        openNotebooks.close(notebookId, session.ink) {
            // An image that is still being read is given up, not one that has its row.
            imagePlacement.withLock {}
            session.ink.saveLastDrafts()
        }
    }
}
