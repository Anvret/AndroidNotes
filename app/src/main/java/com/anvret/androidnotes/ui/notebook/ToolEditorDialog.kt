package com.anvret.androidnotes.ui.notebook

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.anvret.androidnotes.R
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.ink.drawnColor
import com.anvret.androidnotes.model.BrushSettings
import com.anvret.androidnotes.model.EraserSettings
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import com.anvret.androidnotes.ui.theme.AppTheme
import java.io.Serializable
import kotlin.math.roundToInt

/** Sliders go by hundredths of a millimeter, the precision of the text next to them. */
private const val WIDTH_STEP = 10

private const val MICROMETERS_PER_MM = 1_000f

/** What a double tap in the toolbar opens. Serializable to stay open after a rotation. */
sealed interface ToolEditor : Serializable {
    data class FavoriteColor(val tool: StrokeTool, val index: Int) : ToolEditor

    data class FavoriteWidth(val tool: StrokeTool, val index: Int) : ToolEditor

    data class Options(val tool: Tool) : ToolEditor
}

/** Shows the [editor]. Nothing changes until the user confirms: then [onChange] is called once. */
@Composable
internal fun ToolEditorDialog(
    editor: ToolEditor,
    settings: ToolSettings,
    onChange: ((ToolSettings) -> ToolSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    when (editor) {
        is ToolEditor.FavoriteColor ->
            BrushDialog(
                title = R.string.favorite_color_title,
                tool = editor.tool,
                initialColor = settings.brush(editor.tool).favoriteColors[editor.index],
                initialWidth = null,
                onConfirm = { color, _, _ ->
                    if (color != null) {
                        onChange { all ->
                            all.withBrush(editor.tool) { it.withFavoriteColor(editor.index, color) }
                        }
                    }
                },
                onDismiss = onDismiss,
            )
        is ToolEditor.FavoriteWidth ->
            BrushDialog(
                title = R.string.favorite_width_title,
                tool = editor.tool,
                initialColor = null,
                initialWidth = settings.brush(editor.tool).favoriteWidths[editor.index],
                onConfirm = { _, width, _ ->
                    if (width != null) {
                        onChange { all ->
                            all.withBrush(editor.tool) { it.withFavoriteWidth(editor.index, width) }
                        }
                    }
                },
                onDismiss = onDismiss,
            )
        is ToolEditor.Options -> OptionsDialog(editor.tool, settings, onChange, onDismiss)
    }
}

@Composable
private fun OptionsDialog(
    tool: Tool,
    settings: ToolSettings,
    onChange: ((ToolSettings) -> ToolSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    when (tool) {
        Tool.PEN -> BrushOptions(StrokeTool.PEN, tool.label, settings, onChange, onDismiss)
        Tool.HIGHLIGHTER ->
            BrushOptions(StrokeTool.HIGHLIGHTER, tool.label, settings, onChange, onDismiss)
        Tool.ERASER ->
            EraserDialog(
                initial = settings.eraser,
                onConfirm = { eraser -> onChange { it.copy(eraser = eraser) } },
                onDismiss = onDismiss,
            )
        Tool.LASSO ->
            LassoDialog(
                initial = settings,
                onConfirm = { mode, scalesWidths, selectsImages ->
                    onChange {
                        it.copy(
                            lassoMode = mode,
                            lassoScalesWidths = scalesWidths,
                            lassoSelectsImages = selectsImages,
                        )
                    }
                },
                onDismiss = onDismiss,
            )
    }
}

/** The exact color, width and opacity of a tool. Its favorites do not change. */
@Composable
private fun BrushOptions(
    tool: StrokeTool,
    @StringRes title: Int,
    settings: ToolSettings,
    onChange: ((ToolSettings) -> ToolSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val brush = settings.brush(tool)
    BrushDialog(
        title = title,
        tool = tool,
        initialColor = brush.color,
        initialWidth = brush.width,
        initialOpacity = brush.opacity,
        onConfirm = { color, width, opacity ->
            onChange { all ->
                all.withBrush(tool) {
                    it.copy(
                        color = color ?: it.color,
                        width = width ?: it.width,
                        opacity = opacity ?: it.opacity,
                    )
                }
            }
        },
        onDismiss = onDismiss,
    )
}

/**
 * Edits a color, a width, an opacity, or several. Those whose initial value is null are not shown.
 */
@Composable
private fun BrushDialog(
    @StringRes title: Int,
    tool: StrokeTool,
    initialColor: Int?,
    initialWidth: Int?,
    onConfirm: (color: Int?, width: Int?, opacity: Int?) -> Unit,
    onDismiss: () -> Unit,
    initialOpacity: Int? = null,
) {
    var color by rememberSaveable { mutableStateOf(initialColor?.let { HsvColor.of(it) }) }
    var width by rememberSaveable { mutableStateOf(initialWidth) }
    var opacity by rememberSaveable { mutableStateOf(initialOpacity) }
    val theme = AppTheme.colors.pageTheme
    EditorFrame(
        title = title,
        onConfirm = { onConfirm(color?.toArgb(), width, opacity) },
        onDismiss = onDismiss,
    ) {
        color?.let { real -> RealColorPicker(real, setOf(tool), onChange = { color = it }) }
        width?.let { shown ->
            SizeSlider(
                label = R.string.option_width,
                size = shown,
                range = BrushSettings.widthRange(tool),
                onChange = { width = it },
            ) {
                val ink = color?.let { Color(theme.shown(tool, it.toArgb())) }
                WidthMark(tool, shown, ink ?: MaterialTheme.colorScheme.onSurface)
            }
        }
        opacity?.let { shown ->
            OpacitySlider(shown, onChange = { opacity = it })
            color?.let { OpacityPreview(drawnColor(tool, it.toArgb(), shown, theme)) }
        }
    }
}

@Composable
private fun EraserDialog(
    initial: EraserSettings,
    onConfirm: (EraserSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var size by rememberSaveable { mutableIntStateOf(initial.size) }
    var highlighterOnly by rememberSaveable { mutableStateOf(initial.highlighterOnly) }
    EditorFrame(
        title = Tool.ERASER.label,
        onConfirm = { onConfirm(EraserSettings(size, highlighterOnly)) },
        onDismiss = onDismiss,
    ) {
        SizeSlider(R.string.option_eraser_size, size, EraserSettings.SIZES, { size = it }) {
            EraserMark(size, MaterialTheme.colorScheme.primary)
        }
        SwitchRow(R.string.option_highlighter_only, highlighterOnly) { highlighterOnly = it }
    }
}

@Composable
private fun LassoDialog(
    initial: ToolSettings,
    onConfirm: (LassoMode, scalesWidths: Boolean, selectsImages: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(initial.lassoMode) }
    var scalesWidths by rememberSaveable { mutableStateOf(initial.lassoScalesWidths) }
    var selectsImages by rememberSaveable { mutableStateOf(initial.lassoSelectsImages) }
    EditorFrame(
        title = Tool.LASSO.label,
        onConfirm = { onConfirm(mode, scalesWidths, selectsImages) },
        onDismiss = onDismiss,
    ) {
        Column(Modifier.selectableGroup()) {
            for (option in LassoMode.entries) {
                OptionRow(
                    label = option.label,
                    modifier =
                        Modifier.selectable(
                            selected = option == mode,
                            role = Role.RadioButton,
                            onClick = { mode = option },
                        ),
                ) {
                    RadioButton(selected = option == mode, onClick = null)
                }
            }
        }
        SwitchRow(R.string.option_scale_widths, scalesWidths) { scalesWidths = it }
        SwitchRow(R.string.option_select_images, selectsImages) { selectsImages = it }
    }
}

@Composable
private fun SwitchRow(@StringRes label: Int, isOn: Boolean, onChange: (Boolean) -> Unit) {
    OptionRow(
        label = label,
        modifier = Modifier.toggleable(value = isOn, role = Role.Switch, onValueChange = onChange),
    ) {
        Switch(checked = isOn, onCheckedChange = null)
    }
}

/** Chooses one color for the selected strokes, drawn with these [tools]. */
@Composable
internal fun SelectionColorDialog(
    initialColor: Int,
    tools: Set<StrokeTool>,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var color by rememberSaveable { mutableStateOf(HsvColor.of(initialColor)) }
    EditorFrame(
        title = R.string.selection_color_title,
        onConfirm = { onConfirm(color.toArgb()) },
        onDismiss = onDismiss,
    ) {
        RealColorPicker(color, tools, onChange = { color = it })
    }
}

/**
 * Chooses a real color: the wheel would make no sense with the inverted ones. On dark pages, shows
 * below what it becomes with each of the [tools].
 */
@Composable
private fun RealColorPicker(
    color: HsvColor,
    tools: Set<StrokeTool>,
    onChange: (HsvColor) -> Unit,
) {
    ColorPicker(color, onChange)
    val theme = AppTheme.colors.pageTheme
    if (theme == PageTheme.LIGHT) return
    for (tool in tools) {
        val label =
            when {
                tools.size == 1 -> R.string.option_dark_color
                tool == StrokeTool.PEN -> R.string.option_dark_color_pen
                else -> R.string.option_dark_color_highlighter
            }
        OptionRow(label) { ColorSwatch(theme.shown(tool, color.toArgb())) }
    }
}

/** The dialog around every editor. Confirming closes it. */
@Composable
private fun EditorFrame(
    @StringRes title: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        title = { Text(stringResource(title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_16)),
            ) {
                content()
            }
        },
    )
}

/** A size in micrometers: its name, its value, a slider and its [mark]. */
@Composable
private fun SizeSlider(
    @StringRes label: Int,
    size: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
    mark: @Composable () -> Unit,
) {
    ValueSlider(
        label = label,
        text = stringResource(R.string.option_millimeters, size.toMm()),
        value = size.toFloat(),
        range = range.first.toFloat()..range.last.toFloat(),
        onChange = { onChange((it / WIDTH_STEP).roundToInt() * WIDTH_STEP) },
        mark = mark,
    )
}

/** How strong the highlighter is: from 0 to 255, chosen in whole percents. */
@Composable
private fun OpacitySlider(opacity: Int, onChange: (Int) -> Unit) {
    val percent = BrushSettings.percentOf(opacity)
    val range = BrushSettings.OPACITY_PERCENTS
    ValueSlider(
        label = R.string.option_opacity,
        text = stringResource(R.string.option_percent, percent),
        value = percent.toFloat(),
        range = range.first.toFloat()..range.last.toFloat(),
        onChange = { onChange(BrushSettings.opacityOf(it.roundToInt())) },
    )
}

/** The name of a value, the value as [text], a slider and maybe its [mark]. */
@Composable
private fun ValueSlider(
    @StringRes label: Int,
    text: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    mark: @Composable () -> Unit = {},
) {
    val name = stringResource(label)
    Column {
        OptionRow(label) { Text(text) }
        Row(
            horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Slider(
                value = value,
                onValueChange = onChange,
                modifier =
                    Modifier.weight(1f).semantics {
                        contentDescription = name
                        // Otherwise the place in the range is read, not the value.
                        stateDescription = text
                    },
                valueRange = range,
            )
            mark()
        }
    }
}

/** The name of an option, then its [control] at the end of the row. */
@Composable
private fun OptionRow(
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    control: @Composable () -> Unit,
) {
    Row(
        modifier =
            modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.option_row_height)),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        control()
    }
}

/** From micrometers. */
internal fun Int.toMm(): Float = this / MICROMETERS_PER_MM

@get:StringRes
private val LassoMode.label: Int
    get() =
        when (this) {
            LassoMode.TOUCHED -> R.string.lasso_touched
            LassoMode.ENCLOSED -> R.string.lasso_enclosed
        }

@PreviewLightDark
@Composable
private fun PenOptionsPreview() {
    AppTheme { ToolEditorDialog(ToolEditor.Options(Tool.PEN), ToolSettings(), {}, {}) }
}

@PreviewLightDark
@Composable
private fun HighlighterOptionsPreview() {
    AppTheme { ToolEditorDialog(ToolEditor.Options(Tool.HIGHLIGHTER), ToolSettings(), {}, {}) }
}

@PreviewLightDark
@Composable
private fun LassoOptionsPreview() {
    AppTheme { ToolEditorDialog(ToolEditor.Options(Tool.LASSO), ToolSettings(), {}, {}) }
}

@PreviewLightDark
@Composable
private fun EraserOptionsPreview() {
    AppTheme { ToolEditorDialog(ToolEditor.Options(Tool.ERASER), ToolSettings(), {}, {}) }
}
