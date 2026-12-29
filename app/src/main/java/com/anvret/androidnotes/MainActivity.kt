package com.anvret.androidnotes

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.anvret.androidnotes.prototype.InkPrototypeView
import com.anvret.androidnotes.prototype.PrototypeTool
import com.anvret.androidnotes.ui.theme.AppTheme

/** Throwaway: runs the checks of ADR 0003. Never merged. */
class MainActivity : ComponentActivity() {
    private lateinit var inkView: InkPrototypeView

    private val frameListener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        inkView.onFrameMetrics(metrics)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        requestHighestRefreshRate()
        inkView = InkPrototypeView(this)
        window.addOnFrameMetricsAvailableListener(frameListener, Handler(Looper.getMainLooper()))
        setContent {
            AppTheme {
                Box(Modifier.fillMaxSize()) {
                    AndroidView(factory = { inkView }, modifier = Modifier.fillMaxSize())
                    PrototypePanel(inkView)
                }
            }
        }
    }

    override fun onDestroy() {
        window.removeOnFrameMetricsAvailableListener(frameListener)
        super.onDestroy()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** Without this the system may keep the app at 60 Hz. */
    private fun requestHighestRefreshRate() {
        val current = display.mode
        val best =
            display.supportedModes
                .filter {
                    it.physicalWidth == current.physicalWidth &&
                        it.physicalHeight == current.physicalHeight
                }
                .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrototypePanel(inkView: InkPrototypeView) {
    var prediction by remember { mutableStateOf(inkView.usePrediction) }
    var tool by remember { mutableStateOf(inkView.tool) }
    var mask by remember { mutableStateOf(inkView.useMask) }
    var zoom by remember { mutableStateOf(inkView.zoom) }
    var generating by remember { mutableStateOf(false) }
    val spacing = dimensionResource(R.dimen.prototype_panel_spacing)

    Surface(
        modifier =
            Modifier.onGloballyPositioned {
                val bounds = it.boundsInRoot()
                inkView.setPanelBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
            },
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(dimensionResource(R.dimen.prototype_panel_padding))) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                PanelButton(
                    if (prediction) R.string.prototype_prediction_on
                    else R.string.prototype_prediction_off,
                ) {
                    prediction = !prediction
                    inkView.usePrediction = prediction
                }
                PanelButton(
                    if (tool == PrototypeTool.PEN) R.string.prototype_tool_pen
                    else R.string.prototype_tool_highlighter,
                ) {
                    tool =
                        if (tool == PrototypeTool.PEN) PrototypeTool.HIGHLIGHTER
                        else PrototypeTool.PEN
                    inkView.tool = tool
                }
                PanelButton(
                    if (mask) R.string.prototype_mask_on else R.string.prototype_mask_off,
                ) {
                    mask = !mask
                    inkView.useMask = mask
                }
                for (percent in listOf(50, 100, 400)) {
                    val selected = zoom == percent / 100f
                    Button(
                        onClick = {
                            zoom = percent / 100f
                            inkView.zoom = zoom
                        },
                    ) {
                        Text(
                            stringResource(
                                if (selected) R.string.prototype_zoom_selected
                                else R.string.prototype_zoom,
                                percent,
                            ),
                        )
                    }
                }
                PanelButton(
                    if (generating) R.string.prototype_generating else R.string.prototype_generate,
                    enabled = !generating,
                ) {
                    generating = true
                    inkView.generate { generating = false }
                }
                PanelButton(R.string.prototype_clear, enabled = !generating) { inkView.clear() }
            }
            PrototypeReadout(inkView)
        }
    }
}

@Composable
private fun PanelButton(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled) { Text(stringResource(label)) }
}

/** On its own, so that a new measure does not recompose the buttons. */
@Composable
private fun PrototypeReadout(inkView: InkPrototypeView) {
    var readout by remember { mutableStateOf("") }
    SideEffect { inkView.onReadout = { readout = it } }
    Text(readout, style = MaterialTheme.typography.bodySmall)
}
