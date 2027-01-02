package com.anvret.androidnotes.ui.notebook

import android.os.SystemClock
import android.util.DisplayMetrics
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Constraints
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import com.anvret.androidnotes.model.ToolbarPosition
import com.anvret.androidnotes.ui.theme.AppTheme

private const val CM_PER_INCH = 2.54f
private const val DISABLED_ALPHA = 0.38f

/** What the buttons of the toolbar do. */
class ToolbarActions(
    val onBack: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onUndo: () -> Unit,
    val onRedo: () -> Unit,
    val onSelectTool: (Tool) -> Unit,
    /** Chooses an image to add to the page being read. */
    val onImage: () -> Unit,
    /** Shows the ruler, or hides it. */
    val onRuler: (isShown: Boolean) -> Unit,
    val onChangeSettings: ((ToolSettings) -> ToolSettings) -> Unit,
    val onEdit: (ToolEditor) -> Unit,
)

/**
 * The bar that floats over the pages. It is placed by [placement] in the whole area given by
 * [modifier], but only the bar itself takes touches. Dragging one of its ends moves it, and
 * [onMoved] gets its new position when the drag ends.
 */
@Composable
fun FloatingToolbar(
    uiState: ToolbarUiState,
    placement: ToolbarPlacement,
    actions: ToolbarActions,
    onMoved: (ToolbarPosition) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Loading takes an instant: showing nothing avoids a jump.
    val saved = uiState.position ?: return
    val metrics = LocalResources.current.displayMetrics
    val grip = Modifier.toolbarDrag(placement, metrics, onMoved)
    val taps = rememberDoubleTaps()
    DisposableEffect(placement) { onDispose { placement.remove() } }

    FloatingPanel(
        shape = MaterialTheme.shapes.large,
        modifier = modifier.placedBy(placement, saved).secondTaps(taps, placement),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Grip(grip)
            // Scrolls when the window is too narrow, so that both grips stay on screen.
            val scroll = rememberScrollState()
            Row(
                modifier =
                    Modifier.weight(1f, fill = false)
                        .horizontalScroll(
                            scroll,
                            enabled = scroll.canScrollForward || scroll.canScrollBackward,
                        )
                        .padding(vertical = dimensionResource(R.dimen.spacing_6)),
                horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_6)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolbarContent(uiState, actions, taps)
            }
            Grip(grip)
        }
    }
}

@Composable
private fun ToolbarContent(uiState: ToolbarUiState, actions: ToolbarActions, taps: DoubleTaps) {
    ActionButton(R.drawable.ic_home, R.string.notebook_back, actions.onBack)
    ActionButton(R.drawable.ic_settings, R.string.settings_title, actions.onOpenSettings)
    ActionButton(R.drawable.ic_undo, R.string.toolbar_undo, actions.onUndo, uiState.canUndo)
    ActionButton(R.drawable.ic_redo, R.string.toolbar_redo, actions.onRedo, uiState.canRedo)
    Separator()
    Tools(uiState.tool) { tool ->
        actions.onSelectTool(tool)
        taps.onTap(SystemClock.uptimeMillis()) { actions.onEdit(ToolEditor.Options(tool)) }
    }
    ActionButton(R.drawable.ic_image, R.string.toolbar_image, actions.onImage)
    if (uiState.showRulerButton) {
        RulerButton(uiState.isRulerShown, actions.onRuler)
    }
    uiState.tool.strokeTool?.let { Favorites(it, uiState, actions, taps) }
}

/** The favorites of the active tool. A tap selects one at once, a second tap edits it. */
@Composable
private fun Favorites(
    tool: StrokeTool,
    uiState: ToolbarUiState,
    actions: ToolbarActions,
    taps: DoubleTaps,
) {
    val brush = uiState.toolSettings.brush(tool)
    Separator()
    FavoriteWidths(tool, brush, uiState.favoriteCount) { index, width ->
        actions.onChangeSettings { all -> all.withBrush(tool) { it.copy(width = width) } }
        taps.onTap(SystemClock.uptimeMillis()) {
            actions.onEdit(ToolEditor.FavoriteWidth(tool, index))
        }
    }
    Separator()
    FavoriteColors(tool, brush, uiState.favoriteCount) { index, color ->
        actions.onChangeSettings { all -> all.withBrush(tool) { it.copy(color = color) } }
        taps.onTap(SystemClock.uptimeMillis()) {
            actions.onEdit(ToolEditor.FavoriteColor(tool, index))
        }
    }
}

@Composable
private fun Tools(selected: Tool, onSelect: (Tool) -> Unit) {
    Row(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_6)),
    ) {
        for (tool in Tool.entries) {
            ToolButton(
                icon = tool.icon,
                label = tool.label,
                selected = tool == selected,
                onSelect = { onSelect(tool) },
            )
        }
    }
}

@Composable
private fun ToolButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    selected: Boolean,
    onSelect: () -> Unit,
) =
    HighlightedButton(
        icon = icon,
        label = label,
        highlighted = selected,
        modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = onSelect),
    )

/** Not a tool: the ruler is used with the pen or the highlighter. */
@Composable
private fun RulerButton(isShown: Boolean, onChange: (Boolean) -> Unit) =
    HighlightedButton(
        icon = R.drawable.ic_ruler,
        label = R.string.toolbar_ruler,
        highlighted = isShown,
        modifier = Modifier.toggleable(isShown, role = Role.Switch, onValueChange = onChange),
    )

@Composable
private fun HighlightedButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    highlighted: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    ButtonFrame(
        icon = icon,
        label = label,
        tint = if (highlighted) colors.primary else colors.onSurface,
        background = if (highlighted) colors.primaryContainer else Color.Transparent,
        modifier = modifier,
    )
}

@Composable
private fun ActionButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val color = MaterialTheme.colorScheme.onSurface
    ButtonFrame(
        icon = icon,
        label = label,
        tint = if (enabled) color else color.copy(alpha = DISABLED_ALPHA),
        background = Color.Transparent,
        modifier = Modifier.clickable(enabled, role = Role.Button, onClick = onClick),
    )
}

/** The look of every button of the bar. [modifier] says how it is pressed. */
@Composable
private fun ButtonFrame(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    tint: Color,
    background: Color,
    modifier: Modifier,
) {
    Box(
        modifier =
            Modifier.size(
                    dimensionResource(R.dimen.tool_button_width),
                    dimensionResource(R.dimen.tool_button_height),
                )
                .clip(MaterialTheme.shapes.small)
                .background(background)
                .then(modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = stringResource(label), tint = tint)
    }
}

@Composable
private fun Separator() {
    Box(
        Modifier.size(
                dimensionResource(R.dimen.border_width),
                dimensionResource(R.dimen.toolbar_separator_height),
            )
            .background(MaterialTheme.colorScheme.outline),
    )
}

/** An end of the bar, to drag it. */
@Composable
private fun Grip(modifier: Modifier) {
    val label = stringResource(R.string.toolbar_move)
    Box(
        modifier =
            modifier
                .width(dimensionResource(R.dimen.toolbar_grip_width))
                .height(dimensionResource(R.dimen.toolbar_height))
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(
                    dimensionResource(R.dimen.toolbar_grip_mark_width),
                    dimensionResource(R.dimen.toolbar_grip_mark_height),
                )
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

/** Fills the area and puts the bar at its place in it. A move only runs the placement again. */
@Composable
private fun Modifier.placedBy(placement: ToolbarPlacement, saved: ToolbarPosition): Modifier {
    val marginDp = dimensionResource(R.dimen.spacing_12)
    return fillMaxSize().layout { measurable, constraints ->
        val margin = marginDp.roundToPx()
        val bar =
            measurable.measure(
                Constraints(
                    maxWidth = (constraints.maxWidth - 2 * margin).coerceAtLeast(0),
                    maxHeight = (constraints.maxHeight - 2 * margin).coerceAtLeast(0),
                ),
            )
        val bounds =
            ToolbarBounds(
                areaWidth = constraints.maxWidth,
                areaHeight = constraints.maxHeight,
                barWidth = bar.width,
                barHeight = bar.height,
                margin = margin,
            )
        layout(constraints.maxWidth, constraints.maxHeight) {
            // The layer keeps the drawing of the bar while it moves.
            bar.placeWithLayer(placement.place(bounds, saved))
        }
    }
}

@Composable
private fun rememberDoubleTaps(): DoubleTaps {
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val slop = with(LocalDensity.current) { dimensionResource(R.dimen.double_tap_slop).toPx() }
    return remember(timeout, slop) { DoubleTaps(timeout, slop) }
}

/** Takes the second taps before the buttons see them. */
private fun Modifier.secondTaps(taps: DoubleTaps, placement: ToolbarPlacement): Modifier =
    pointerInput(taps, placement) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val action = taps.onDown(placement.toArea(down.position), down.uptimeMillis)
            if (action != null) {
                down.consume()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
                action()
            }
        }
    }

@Composable
private fun Modifier.toolbarDrag(
    placement: ToolbarPlacement,
    metrics: DisplayMetrics,
    onMoved: (ToolbarPosition) -> Unit,
): Modifier {
    val currentOnMoved by rememberUpdatedState(onMoved)
    return pointerInput(placement, metrics) {
        val drop = {
            // The real density of the screen, not the rounded one behind dp.
            placement.drop(metrics.xdpi / CM_PER_INCH, metrics.ydpi / CM_PER_INCH)?.let {
                currentOnMoved(it)
            }
            Unit
        }
        detectDragGestures(
            onDragStart = { placement.startDrag() },
            onDragEnd = drop,
            onDragCancel = drop,
        ) { change, amount ->
            change.consume()
            placement.dragBy(amount)
        }
    }
}

@get:DrawableRes
private val Tool.icon: Int
    get() =
        when (this) {
            Tool.PEN -> R.drawable.ic_pen
            Tool.HIGHLIGHTER -> R.drawable.ic_highlighter
            Tool.ERASER -> R.drawable.ic_eraser
            Tool.LASSO -> R.drawable.ic_lasso
        }

@get:StringRes
internal val Tool.label: Int
    get() =
        when (this) {
            Tool.PEN -> R.string.tool_pen
            Tool.HIGHLIGHTER -> R.string.tool_highlighter
            Tool.ERASER -> R.string.tool_eraser
            Tool.LASSO -> R.string.tool_lasso
        }

@PreviewLightDark
@Composable
private fun FloatingToolbarPreview() {
    AppTheme {
        FloatingToolbar(
            uiState =
                ToolbarUiState(
                    position = ToolbarPosition.DEFAULT,
                    canUndo = true,
                    showRulerButton = true,
                ),
            placement = remember { ToolbarPlacement() },
            actions =
                ToolbarActions(
                    onBack = {},
                    onOpenSettings = {},
                    onUndo = {},
                    onRedo = {},
                    onSelectTool = {},
                    onImage = {},
                    onRuler = {},
                    onChangeSettings = {},
                    onEdit = {},
                ),
            onMoved = {},
        )
    }
}
