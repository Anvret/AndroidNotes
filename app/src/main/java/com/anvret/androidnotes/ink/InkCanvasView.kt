package com.anvret.androidnotes.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.AttachedSurfaceControl
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.OverScroller
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageTheme
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val MM_PER_INCH = 25.4
private const val SHADOW_COLOR = 0x1F000000
private const val OVERSCROLL_ANIMATION_MS = 200

/** The parts of the canvas under something that floats over it. */
fun interface CoveredArea {
    /** In view pixels. */
    fun covers(x: Float, y: Float): Boolean
}

/**
 * Shows the pages of a [session] and moves them with the fingers. Only fingers scroll and zoom: the
 * stylus is for ink. It is a [FrameLayout] so that the wet strokes get their own view on top: see
 * [StylusWriter] for them, and [DryLayer] for the finished ones. The images are under both, in
 * their own [ImageLayer].
 *
 * A pointer that lands in the [coveredArea] is ignored until it is lifted. Compose does not send it
 * alone, but does send it along with a pointer that is already on the canvas. The [toolbarArea], a
 * part of it, does not follow the selection: its handles avoid it.
 *
 * @param findAsset the file of an image, or null if it is missing
 */
@SuppressLint("ViewConstructor") // Only created from Compose, never from XML.
class InkCanvasView(
    context: Context,
    private val session: EditorSession,
    private val coveredArea: CoveredArea,
    toolbarArea: CoveredArea,
    findAsset: suspend (AssetHash) -> File?,
) : FrameLayout(context) {
    private val viewport = session.viewport

    // Pages.
    private var renderer: PageRenderer? = null
    private var colors: PageColors? = null
    private var theme = PageTheme.LIGHT
    private var shownPages: List<Page> = emptyList()
    private var shownRange = IntRange.EMPTY

    /** The loaded pages, in the order of [shownRange]. */
    private var backgrounds: List<BackgroundNode> = emptyList()
    private val shadowPaint = Paint()
    private val imageLayer = ImageLayer(findAsset, requestFrame = ::postInvalidateOnAnimation)
    private val dryLayer = DryLayer(requestFrame = ::postInvalidateOnAnimation)

    // Stylus.
    private val stylus = StylusWriter(this, session, dryLayer, toolbarArea)

    /** Turning the tablet by 180 degrees changes the surface, but neither the size nor the view. */
    private val onSurfaceTurned = AttachedSurfaceControl.OnBufferTransformHintChangedListener {
        onSurfaceChanged()
    }
    private var surfaceControl: AttachedSurfaceControl? = null

    /** Called when the stylus lands on a page that cannot be written on. */
    var onReadOnlyPage: (() -> Unit)? by stylus::onReadOnlyPage

    /**
     * Called for each frame with the frame of the selection, or null if there is none on screen or
     * if it is moving. The same object each time: its values must be read at once.
     */
    var onSelectionFrame: ((SelectionFrame?) -> Unit)? = null

    // Fingers.
    private val configuration = ViewConfiguration.get(context)
    private val gesture = PanZoomGesture(configuration.scaledTouchSlop.toFloat())
    private val velocityTracker = VelocityTracker.obtain()
    private val scroller = OverScroller(context)
    private var flingX = 0
    private var flingY = 0

    // Swipes past the last page.
    private val newPageSwipe =
        NewPageSwipe(resources.getDimensionPixelSize(R.dimen.new_page_overscroll).toFloat())
    private val overscroller = OverScroller(context)
    private var showsInvitation = false

    /** Called when the invitation to swipe again for a new page has to appear or disappear. */
    var onNewPageInvitation: ((isShown: Boolean) -> Unit)? = null

    /** Called when a swipe asks for a new page at the end. */
    var onNewPage: (() -> Unit)? = null

    private val ignoredPointers = PointerSet()
    private val touchGate = TouchGate()

    private val longPress = LongPressGesture(configuration.scaledTouchSlop.toFloat())
    private val longPressTimeout = Runnable { onLongPressTimeout() }

    /** Called when a finger is held on a page, with its place in view pixels. */
    var onPageLongPress: ((page: Page, xPx: Float, yPx: Float) -> Unit)? = null

    private val imageHandles = ImageHandles(resources, session, toolbarArea)
    private val cropHandles = CropHandles(resources, session)
    private val lockedImages = LockedImages(context, session)
    private val imageTouch =
        ImageTouch(
            session,
            imageHandles.frame,
            configuration.scaledTouchSlop.toFloat(),
            minTouchPx = resources.getDimension(R.dimen.selection_min_grab),
            cropHandles.frame,
        )

    /** Like [onPageLongPress], when the finger is held on an image. */
    var onImageLongPress: ((page: Page, image: PageImage, xPx: Float, yPx: Float) -> Unit)? = null

    private val ruler = RulerLayer(resources, session, configuration.scaledTouchSlop.toFloat())

    private val doubleTaps =
        FingerDoubleTaps(
            configuration.scaledTouchSlop.toFloat(),
            ViewConfiguration.getDoubleTapTimeout().toLong(),
        )

    /** Called by a double tap of two fingers. */
    var onUndo: (() -> Unit)? = null

    /** Called by a double tap of three fingers. */
    var onRedo: (() -> Unit)? = null

    /** Set by [readFingers]. */
    private var fingerCount = 0
    private var centerX = 0f
    private var centerY = 0f
    private var span = 0f

    init {
        setWillNotDraw(false)
        stylus.onLand = ::stopPages
    }

    /** Shows the pages with these real [colors] in this [theme], from the next frame on. */
    fun setColors(colors: PageColors, theme: PageTheme) {
        if (colors == this.colors && theme == this.theme) return
        this.colors = colors
        this.theme = theme
        renderer = PageRenderer(colors, theme)
        dryLayer.setTheme(theme)
        imageLayer.setTheme(theme)
        imageHandles.setTheme(theme)
        cropHandles.setTheme(theme)
        lockedImages.setTheme(theme)
        stylus.theme = theme
        shadowPaint.color = theme.shown(colors.paper)
        shadowPaint.setShadowLayer(
            resources.getDimension(R.dimen.page_shadow_radius),
            0f,
            resources.getDimension(R.dimen.page_shadow_offset),
            SHADOW_COLOR,
        )
        for (background in backgrounds) background.release()
        invalidate()
    }

    fun setRulerColors(colors: RulerColors) {
        ruler.setColors(colors)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        session.onPagesChanged = ::resetNewPageSwipe
        session.onAssetStored = imageLayer::retryFailed
        session.onToolChanged = ::invalidate
        session.onPageShown = { scroller.forceFinished(true) }
        session.ink.onInkChanged = ::invalidate
        session.onRulerChanged = ::invalidate
        session.onFinishGestures = ::finishGestures
        session.selection.onChanged = ::invalidate
        session.images.onChanged = ::invalidate
        session.unlocking.onChanged = ::invalidate
        stylus.open()
        surfaceControl = rootSurfaceControl?.also {
            it.addOnBufferTransformHintChangedListener(onSurfaceTurned)
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        session.onPagesChanged = null
        session.onAssetStored = null
        session.onToolChanged = null
        session.onPageShown = null
        surfaceControl?.removeOnBufferTransformHintChangedListener(onSurfaceTurned)
        surfaceControl = null
        stylus.stopGestures()
        stylus.close()
        session.ink.onInkChanged = null
        session.onRulerChanged = null
        session.onFinishGestures = null
        session.selection.onChanged = null
        imageTouch.cancel()
        session.images.onChanged = null
        session.unlocking.onChanged = null
        scroller.forceFinished(true)
        longPress.cancel()
        removeCallbacks(longPressTimeout)
        resetNewPageSwipe()
        // Its end would never come.
        session.ink.touches.end()
        for (background in backgrounds) background.release()
        dryLayer.release()
        imageLayer.release()
        super.onDetachedFromWindow()
    }

    /** The surface of the wet strokes goes away with the window, and comes back with it. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            stylus.open()
            imageLayer.retryFailed()
        } else {
            stylus.stopGestures()
            imageTouch.cancel()
            stylus.onSurfaceLost()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewport.resize(w, h, resources.displayMetrics.xdpi / MM_PER_INCH)
        resetNewPageSwipe()
        onViewportChanged()
        if (oldw != 0 && oldh != 0) onSurfaceChanged()
    }

    /** The surface of the wet strokes changes too. Later: views cannot be added in a layout. */
    private fun onSurfaceChanged() {
        post {
            stylus.onSurfaceLost()
            if (isAttachedToWindow && windowVisibility == VISIBLE) stylus.open()
        }
    }

    // Drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val renderer = renderer ?: return
        // Same instances as long as nothing changed.
        if (session.pages !== shownPages || session.loadedPages !== shownRange) loadPages()
        val scale = viewport.pixelsPerMm.toFloat()
        dryLayer.beginFrame(scale, stylus.isErasing)
        imageLayer.beginFrame()
        // Those off screen too: a scroll must not pay for the first drawing of a page.
        for (index in backgrounds.indices) {
            val background = backgrounds[index]
            background.record(renderer)
            val pageId = background.page.id
            session.ink.pageInk(pageId)?.let {
                dryLayer.prepare(pageId, background.size, it)
                imageLayer.prepare(it.images)
            }
        }
        showImages(scale)

        for (index in viewport.firstVisiblePage..viewport.lastVisiblePage) {
            val background = backgrounds[index - shownRange.first]
            val size = background.size
            val left = viewport.pageLeftPx(index)
            val top = viewport.pageTopPx(index)
            canvas.save()
            canvas.translate(left, top)
            canvas.drawRect(0f, 0f, size.widthMm * scale, size.heightMm * scale, shadowPaint)
            canvas.scale(scale, scale)
            background.draw(canvas)
            val pageId = background.page.id
            imageLayer.drawPage(canvas, pageId, size)
            canvas.restore()
            val drafts = session.ink.dryDrafts(pageId)
            // The images of the selection are in their own layer.
            val selected =
                session.selection.selected?.takeIf {
                    it.pageId == pageId && it.strokes.isNotEmpty()
                }
            dryLayer.drawPage(canvas, pageId, size, left, top, width, height, drafts, selected)
        }
        drawCropBeyondPage(canvas, scale)
        dryLayer.endFrame()
        imageLayer.endFrame()
        stylus.prepareTool()
        ruler.draw(canvas)
        imageHandles.draw(canvas)
        cropHandles.draw(canvas)
        lockedImages.draw(canvas)
        // Over the ruler: the stylus grabs them there too.
        val frame = stylus.drawSelection(canvas)
        val isMoving = session.selection.selected?.isMoving == true
        onSelectionFrame?.invoke(frame.takeIf { !isMoving })
        stylus.drawCursor(canvas)
    }

    /** The whole image shows while it is cropped, even where the page cuts it. */
    private fun drawCropBeyondPage(canvas: Canvas, scale: Float) {
        if (session.images.crop == null) return
        val page = session.images.selected?.page ?: return
        val index = session.visiblePageIndex(page.id)
        if (index == PageLayout.NO_PAGE) return
        canvas.save()
        canvas.translate(viewport.pageLeftPx(index), viewport.pageTopPx(index))
        canvas.scale(scale, scale)
        imageLayer.drawBeyondPage(canvas, page.size)
        canvas.restore()
    }

    /** All of them before any is drawn: together, they share the memory. */
    private fun showImages(scale: Float) {
        for (index in viewport.firstVisiblePage..viewport.lastVisiblePage) {
            val background = backgrounds[index - shownRange.first]
            val pageId = background.page.id
            val images = session.ink.pageInk(pageId)?.images ?: continue
            // Nothing is allocated for a page without images.
            if (images.isEmpty()) continue
            imageLayer.show(
                pageId,
                background.size,
                images,
                viewport.visiblePart(index),
                scale,
                session.images.selected,
                lasso = session.selection.selected?.takeIf { it.pageId == pageId },
                isCropping = session.images.crop != null,
            )
        }
        imageLayer.request()
    }

    /** Follows the pages to keep loaded. Those already recorded and unchanged are kept. */
    private fun loadPages() {
        shownPages = session.pages
        shownRange = session.loadedPages
        val previous = backgrounds.associateByTo(HashMap()) { it.page }
        backgrounds = shownRange.map { index ->
            val page = shownPages[index]
            previous.remove(page) ?: BackgroundNode(page)
        }
        for (background in previous.values) background.release()
        dryLayer.keepPages(backgrounds.mapTo(HashSet()) { it.page.id })
        imageLayer.retryFailed()
    }

    private fun onViewportChanged() {
        session.onViewportChanged()
        invalidate()
    }

    // Input

    /** Around all that handles the touch, so that a finished stroke is saved before the end. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) session.ink.touches.start()
        val isHandled = super.dispatchTouchEvent(event)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            session.ink.touches.end()
        }
        return isHandled
    }

    @SuppressLint("ClickableViewAccessibility") // Scroll and zoom only, nothing to click.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (!touchGate.lets(isFirstDown = action == MotionEvent.ACTION_DOWN)) return true
        // A touch that stops the pages is not a tap.
        val stopsScroll = action == MotionEvent.ACTION_DOWN && !scroller.isFinished
        if (action == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            scroller.forceFinished(true)
            ignoredPointers.clear()
            ruler.releaseFingers()
            // The pages must not slide under the stylus.
            if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) finishOverscroll()
        }
        val isIgnored = isIgnoredChange(event)
        stylus.onTouchEvent(event, isIgnored)
        followImageTouch(event, isIgnored, stopsScroll)
        followLongPress(event, isIgnored)
        val doubleTapFingers = followDoubleTaps(event, isIgnored)
        // After a long press, the fingers neither scroll nor fling.
        if (isIgnored || longPress.isDone) return true
        if (action == MotionEvent.ACTION_CANCEL) {
            velocityTracker.clear()
            newPageSwipe.cancel()
            animateOverscroll()
            return true
        }
        if (action == MotionEvent.ACTION_MOVE) {
            readFingers(event, liftedIndex = -1)
            if (fingerCount > 0) onFingersMoved(event)
            // After the pages, so that it stays under its fingers.
            if (ruler.move(event)) invalidate()
        } else if (event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_FINGER) {
            onFingersChanged(event)
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            // The finger already there may be the palm of the hand that now writes.
            newPageSwipe.ignoreTouch()
        }
        // Last, because they can scroll to another page.
        if (doubleTapFingers == 2) onUndo?.invoke()
        if (doubleTapFingers == 3) onRedo?.invoke()
        return true
    }

    /** Before the views on top: only the buttons of the stylus are read, nothing is handled. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        stylus.onGenericMotionEvent(event)
        return super.dispatchGenericMotionEvent(event)
    }

    /** The notebook is left: it must be found again as it is now. */
    private fun finishGestures() {
        touchGate.close()
        longPress.cancel()
        removeCallbacks(longPressTimeout)
        doubleTaps.cancel()
        velocityTracker.clear()
        newPageSwipe.cancel()
        stopPages()
        stylus.finishGestures()
    }

    /** The stylus lands: nothing must move under it. */
    private fun stopPages() {
        ruler.releaseFingers()
        scroller.forceFinished(true)
        finishOverscroll()
    }

    /**
     * Whether [event] only says that an ignored pointer landed or was lifted. The fingers on the
     * ruler are ignored too: they do nothing to the pages.
     */
    private fun isIgnoredChange(event: MotionEvent): Boolean {
        val index = event.actionIndex
        val id = event.getPointerId(index)
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN -> {
                // The first pointer of a touch: the end of the last gesture may never have come.
                val isPenDown = event.actionMasked != MotionEvent.ACTION_DOWN && stylus.isPenDown
                val covered =
                    coveredArea.covers(event.getX(index), event.getY(index)) ||
                        ruler.land(event, index, isPenDown)
                if (covered) ignoredPointers.add(id)
                covered
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP -> {
                ruler.lift(id)
                ignoredPointers.remove(id)
            }
            else -> false
        }
    }

    /** Before the pages: they do not move while an image does. */
    private fun followImageTouch(event: MotionEvent, isIgnored: Boolean, stopsScroll: Boolean) {
        val index = event.actionIndex
        val isFinger = event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER
        val isCanceled = event.flags and MotionEvent.FLAG_CANCELED != 0
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                if (isFinger && !isIgnored) {
                    // Nor is the palm of a hand that writes.
                    val canTap = !stopsScroll && !stylus.holdsPages(event.eventTime)
                    imageTouch.land(event.getPointerId(0), event.x, event.y, canTap)
                } else {
                    imageTouch.cancel()
                }
            MotionEvent.ACTION_POINTER_DOWN ->
                if (isFinger) imageTouch.landOther() else imageTouch.cancel()
            // The first pointer moves the images. It can no longer be there once it is lifted.
            MotionEvent.ACTION_MOVE ->
                event.findPointerIndex(imageTouch.pointerId).let {
                    if (it >= 0) imageTouch.moveTo(event.getX(it), event.getY(it))
                }
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_UP ->
                imageTouch.lift(
                    event.getPointerId(index),
                    event.getX(index),
                    event.getY(index),
                    isCanceled,
                )
            MotionEvent.ACTION_CANCEL -> imageTouch.cancel()
        }
    }

    /** Any other pointer cancels the long press, even an ignored one. */
    private fun followLongPress(event: MotionEvent, isIgnored: Boolean) {
        val wasPending = longPress.isPending
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val isFinger = event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                longPress.start(event.x, event.y, canPress = isFinger && !isIgnored)
                removeCallbacks(longPressTimeout)
                if (longPress.isPending) {
                    postDelayed(longPressTimeout, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }
            MotionEvent.ACTION_MOVE -> longPress.move(event.x, event.y)
            else -> longPress.cancel()
        }
        if (wasPending && !longPress.isPending) removeCallbacks(longPressTimeout)
    }

    private fun onLongPressTimeout() {
        val index = viewport.pageAt(longPress.x, longPress.y)
        // No menu while images are cropped or unlocked: the finger goes on with what it does.
        val canPress = index != PageLayout.NO_PAGE && !session.isEditingImages
        if (!longPress.timeout(isOnPage = canPress)) return
        velocityTracker.clear()
        // The rest of this touch is ignored: nothing else would close the overscroll.
        newPageSwipe.cancel()
        animateOverscroll()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val touched = imageTouch.imageToPress(longPress.x, longPress.y)
        imageTouch.cancel()
        if (touched == null) {
            onPageLongPress?.invoke(session.pages[index], longPress.x, longPress.y)
        } else {
            onImageLongPress?.invoke(touched.page, touched.image, longPress.x, longPress.y)
        }
    }

    /**
     * Returns how many fingers just made a double tap, or 0. Any other pointer cancels it: the
     * stylus, or one on the toolbar.
     */
    private fun followDoubleTaps(event: MotionEvent, isIgnored: Boolean): Int {
        val action = event.actionMasked
        val index = event.actionIndex
        when (action) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (action == MotionEvent.ACTION_DOWN) doubleTaps.start(event.eventTime)
                if (isIgnored || event.getToolType(index) != MotionEvent.TOOL_TYPE_FINGER) {
                    doubleTaps.cancel()
                } else {
                    doubleTaps.land(event.getPointerId(index), event.getX(index), event.getY(index))
                }
            }
            MotionEvent.ACTION_MOVE ->
                for (i in 0 until event.pointerCount) {
                    doubleTaps.move(event.getPointerId(i), event.getX(i), event.getY(i))
                }
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_UP -> {
                // The system took the finger for a palm.
                if (event.flags and MotionEvent.FLAG_CANCELED != 0) doubleTaps.cancel()
                if (action == MotionEvent.ACTION_UP) return doubleTaps.release(event.eventTime)
                doubleTaps.lift()
            }
            MotionEvent.ACTION_CANCEL -> doubleTaps.cancel()
        }
        return 0
    }

    private fun onFingersChanged(event: MotionEvent) {
        val lifted =
            event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_POINTER_UP
        readFingers(event, liftedIndex = if (lifted) event.actionIndex else -1)
        when {
            fingerCount == 0 -> {
                // The tracker sees with it that the finger stopped before it was lifted.
                velocityTracker.addMovement(event)
                val canceled = event.flags and MotionEvent.FLAG_CANCELED != 0
                // With the stylus still down, the pages must not slide under it.
                val isLast = event.actionMasked == MotionEvent.ACTION_UP
                if (canceled) {
                    newPageSwipe.cancel()
                } else if (!isLast) {
                    newPageSwipe.ignoreTouch()
                } else if (
                    gesture.canFling(event.eventTime) && !stylus.holdsPages(event.eventTime)
                ) {
                    fling(event.getPointerId(event.actionIndex))
                }
                if (newPageSwipe.release()) onNewPage?.invoke()
                animateOverscroll()
            }
            fingerCount == 1 && !lifted -> {
                gesture.start(centerX, centerY)
                overscroller.forceFinished(true)
                newPageSwipe.start()
                // Not the first pointer: the stylus may be writing.
                if (event.actionMasked != MotionEvent.ACTION_DOWN) newPageSwipe.ignoreTouch()
            }
            lifted -> gesture.liftFinger(centerX, centerY, span, event.eventTime)
            else -> {
                gesture.changeFingers(centerX, centerY, span)
                newPageSwipe.cancel()
                animateOverscroll()
            }
        }
        // The speed is the one since the last change: the end of a pinch must not fling.
        velocityTracker.clear()
    }

    private fun onFingersMoved(event: MotionEvent) {
        if (stylus.holdsPages(event.eventTime) || imageTouch.holdsPages) {
            // The scroll will start from here, not from where the fingers were before.
            gesture.changeFingers(centerX, centerY, span)
            velocityTracker.clear()
            return
        }
        velocityTracker.addMovement(event)
        val hasStep = gesture.move(centerX, centerY, span)
        if (gesture.isMoving) doubleTaps.cancel()
        if (!hasStep) return
        val scrolledY = newPageSwipe.drag(-gesture.stepY, viewport.roomBelowPx)
        viewport.scrollBy(-gesture.stepX, scrolledY)
        if (gesture.stepZoom != 1f) viewport.zoomBy(gesture.stepZoom, centerX, centerY)
        onViewportChanged()
        onOverscrollChanged()
    }

    /** Finds the center and the span of the fingers, without the one being lifted. */
    private fun readFingers(event: MotionEvent, liftedIndex: Int) {
        fingerCount = 0
        centerX = 0f
        centerY = 0f
        span = 0f
        for (index in 0 until event.pointerCount) {
            if (!isFingerDown(event, index, liftedIndex)) continue
            fingerCount++
            centerX += event.getX(index)
            centerY += event.getY(index)
        }
        if (fingerCount == 0) return
        centerX /= fingerCount
        centerY /= fingerCount
        for (index in 0 until event.pointerCount) {
            if (!isFingerDown(event, index, liftedIndex)) continue
            span += hypot(event.getX(index) - centerX, event.getY(index) - centerY)
        }
        span /= fingerCount
    }

    private fun isFingerDown(event: MotionEvent, index: Int, liftedIndex: Int) =
        index != liftedIndex &&
            event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER &&
            event.getPointerId(index) !in ignoredPointers

    // Overscroll, for a new page

    private fun onOverscrollChanged() {
        viewport.overscrollPx = newPageSwipe.overscrollPx
        invalidate()
        if (newPageSwipe.isInviting == showsInvitation) return
        showsInvitation = newPageSwipe.isInviting
        onNewPageInvitation?.invoke(showsInvitation)
    }

    /** Lets go of the pages: they rest on the invitation, or come back to their end. */
    private fun animateOverscroll() {
        val from = newPageSwipe.overscrollPx.roundToInt()
        val distance = newPageSwipe.targetPx.roundToInt() - from
        overscroller.forceFinished(true)
        if (distance == 0) {
            finishOverscroll()
        } else {
            overscroller.startScroll(0, from, 0, distance, OVERSCROLL_ANIMATION_MS)
            onOverscrollChanged()
        }
    }

    private fun finishOverscroll() {
        overscroller.forceFinished(true)
        newPageSwipe.animateTo(newPageSwipe.targetPx)
        onOverscrollChanged()
    }

    private fun resetNewPageSwipe() {
        overscroller.forceFinished(true)
        newPageSwipe.reset()
        onOverscrollChanged()
    }

    // Fling

    private fun fling(pointerId: Int) {
        velocityTracker.computeCurrentVelocity(
            1_000,
            configuration.scaledMaximumFlingVelocity.toFloat(),
        )
        val velocityX = velocityTracker.getXVelocity(pointerId)
        val velocityY = velocityTracker.getYVelocity(pointerId)
        val minimum = configuration.scaledMinimumFlingVelocity
        if (abs(velocityX) < minimum && abs(velocityY) < minimum) return
        // Back over the pages: they must not rest past their end.
        if (velocityY > minimum) newPageSwipe.cancel()
        flingX = 0
        flingY = 0
        // Relative to where the pages are now.
        scroller.fling(
            0,
            0,
            -velocityX.toInt(),
            -velocityY.toInt(),
            -viewport.roomLeftPx.toInt(),
            viewport.roomRightPx.toInt(),
            -viewport.roomAbovePx.toInt(),
            viewport.roomBelowPx.toInt(),
        )
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (overscroller.computeScrollOffset()) {
            newPageSwipe.animateTo(overscroller.currY.toFloat())
            onOverscrollChanged()
            postInvalidateOnAnimation()
        }
        if (!scroller.computeScrollOffset()) return
        viewport.scrollBy(
            (scroller.currX - flingX).toFloat(),
            (scroller.currY - flingY).toFloat(),
        )
        flingX = scroller.currX
        flingY = scroller.currY
        session.onViewportChanged()
        postInvalidateOnAnimation()
    }
}
