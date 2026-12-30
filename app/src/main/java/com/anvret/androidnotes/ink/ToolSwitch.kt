package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StylusButtonMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which tool the stylus has: the one a button gives, else the lasso while strokes are selected,
 * else the one [chosen] in the toolbar.
 *
 * - [StylusButtonMode.HOLD]: a button gives its tool while it is held. With both, the last one
 *   pressed wins.
 * - [StylusButtonMode.PRESS]: a press arms the tool for the next gesture. The same button again
 *   disarms it, the other one arms its own tool instead.
 *
 * A gesture keeps the tool it started with until the stylus is up, whatever the buttons do. Without
 * Android, to test it. Nothing here allocates. Main thread only.
 */
class ToolSwitch {
    private val _tool = MutableStateFlow(Tool.PEN)

    /** What the stylus does: in the gesture in progress, or in the next one. */
    val tool: StateFlow<Tool> = _tool.asStateFlow()

    /** Called when [tool] changed. */
    var onChanged: (() -> Unit)? = null

    /** The last tool chosen in the toolbar. */
    var chosen = Tool.PEN
        private set

    /** A press that did not serve yet is forgotten when it changes. */
    var mode = StylusButtonMode.HOLD
        set(value) {
            if (value == field) return
            field = value
            forgetPress()
            refresh()
        }

    var hasSelection = false
        set(value) {
            field = value
            refresh()
        }

    // The buttons, as the last event of the stylus told them.
    private var isEraserHeld = false
    private var isLassoHeld = false

    /** Out of range, the release of a button is never told. */
    private var isInRange = false

    /** The tool of the button that is held, the last one pressed if there are two. */
    private var held: Tool? = null

    /** The tool of a press, until a gesture uses it. */
    private var armed: Tool? = null

    // The gesture in progress.
    private var gestureTool: Tool? = null
    private var isFromButton = false
    private var usedPress: Tool? = null

    private val buttonTool: Tool?
        get() =
            when (mode) {
                StylusButtonMode.HOLD -> if (isInRange) held else null
                StylusButtonMode.PRESS -> armed
            }

    /**
     * Whether the stylus only has the lasso because strokes are selected: it can change them, but a
     * gesture outside them gives back the tool of the toolbar.
     */
    val isOnlyForSelection: Boolean
        get() = hasSelection && chosen != Tool.LASSO && buttonTool == null

    /**
     * A tool is chosen in the toolbar. It replaces the one a press armed, but not the one of a
     * button that is held, nor the one a button gave to the gesture in progress.
     */
    fun choose(tool: Tool) {
        chosen = tool
        forgetPress()
        if (gestureTool != null && !isFromButton) gestureTool = tool
        refresh()
    }

    /** To call with each event of the stylus: the buttons held then. */
    fun updateButtons(eraser: Boolean, lasso: Boolean) {
        if (isInRange && eraser == isEraserHeld && lasso == isLassoHeld) return
        val pressed =
            when {
                eraser && !isEraserHeld -> Tool.ERASER
                lasso && !isLassoHeld -> Tool.LASSO
                else -> null
            }
        isInRange = true
        isEraserHeld = eraser
        isLassoHeld = lasso
        held =
            when {
                pressed != null -> pressed
                held == Tool.LASSO && lasso -> Tool.LASSO
                eraser -> Tool.ERASER
                lasso -> Tool.LASSO
                else -> null
            }
        if (pressed != null && mode == StylusButtonMode.PRESS) {
            armed = if (armed == pressed) null else pressed
        }
        refresh()
    }

    /**
     * The stylus is too far to be followed, or the notebook is not on screen: no button is held any
     * more, until an event says so again. A button still held then is not a new press.
     */
    fun leave() {
        isInRange = false
        refresh()
    }

    /** A gesture started, with [tool]. It uses the press. */
    fun startGesture() {
        gestureTool = _tool.value
        isFromButton = buttonTool != null
        usedPress = armed
        armed = null
        refresh()
    }

    /**
     * The gesture is over. Does nothing if there is none.
     *
     * @param isInterrupted the system stopped it: the press can serve again
     */
    fun endGesture(isInterrupted: Boolean) {
        if (gestureTool == null) return
        gestureTool = null
        if (isInterrupted && armed == null) armed = usedPress
        usedPress = null
        refresh()
    }

    private fun forgetPress() {
        armed = null
        usedPress = null
    }

    private fun refresh() {
        val tool = gestureTool ?: buttonTool ?: if (hasSelection) Tool.LASSO else chosen
        // Compared first, because a StateFlow takes a lock.
        if (tool == _tool.value) return
        _tool.value = tool
        onChanged?.invoke()
    }
}
