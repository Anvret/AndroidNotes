package com.anvret.androidnotes.prototype

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.anvret.androidnotes.R
import com.anvret.androidnotes.export.PDF_MIME_TYPE
import com.anvret.androidnotes.ui.theme.AppTheme
import kotlin.math.roundToInt

/** The only screen of the prototype of issue #90. Never merged. */
class PdfPrototypeActivity : ComponentActivity() {
    private lateinit var prototype: PdfPrototype
    private var position by mutableStateOf("")

    private val picker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) prototype.show { contentResolver.openInputStream(uri) }
        }

    private val frameListener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        prototype.frames.add(
            metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP),
            metrics.getMetric(FrameMetrics.TOTAL_DURATION),
            metrics.getMetric(FrameMetrics.DEADLINE),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestHighestRefreshRate()
        // The measures take minutes.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val view = PdfPagesView(this)
        prototype = PdfPrototype(this, lifecycleScope, view)
        view.onMoved = {
            val viewport = view.viewport
            position =
                getString(
                    R.string.proto_position,
                    viewport.currentPage + 1,
                    viewport.layout.pageCount,
                    (viewport.zoom * 100).roundToInt(),
                )
        }
        window.addOnFrameMetricsAvailableListener(frameListener, Handler(Looper.getMainLooper()))
        setContent {
            AppTheme(darkTheme = false) {
                Row(
                    Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .safeDrawingPadding(),
                ) {
                    Panel(Modifier.width(360.dp).fillMaxHeight())
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                        Text(
                            position,
                            Modifier.align(Alignment.BottomCenter)
                                .background(MaterialTheme.colorScheme.background)
                                .padding(8.dp),
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        window.removeOnFrameMetricsAvailableListener(frameListener)
        super.onDestroy()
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
                .maxBy { it.refreshRate }
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    @Composable
    private fun Panel(modifier: Modifier) {
        Column(modifier.padding(8.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Files()
                Measures()
                View()
                Export()
            }
            // Not an animation: it would count in the frames measured.
            if (prototype.isBusy) Text(stringResource(R.string.proto_busy))
            Report(Modifier.weight(1f))
        }
    }

    @Composable
    private fun Files() {
        Section(R.string.proto_section_files) {
            Action(R.string.proto_create, isMain = true, onClick = prototype::createSamples)
            Action(R.string.proto_pick) { picker.launch(arrayOf(PDF_MIME_TYPE)) }
            for (sample in SamplePdf.entries) {
                FilterChip(
                    selected = prototype.shown?.name == sample.fileName,
                    enabled = !prototype.isBusy,
                    onClick = { prototype.showSample(sample) },
                    label = { Text(sample.fileName.removeSuffix(".pdf")) },
                )
            }
        }
    }

    @Composable
    private fun Measures() {
        Section(R.string.proto_section_measure) {
            Action(R.string.proto_measure_all, isMain = true, onClick = prototype::measureAll)
            Action(R.string.proto_measure_this, onClick = prototype::measure)
            Action(R.string.proto_bad_files, onClick = prototype::badFiles)
        }
    }

    @Composable
    private fun View() {
        Section(R.string.proto_section_view) {
            for (dpi in listOf(0, 150, 200, 300)) {
                FilterChip(
                    selected = prototype.dpi == dpi,
                    enabled = !prototype.isBusy,
                    onClick = { prototype.changeMode(dpi) },
                    label = {
                        Text(
                            if (dpi == 0) stringResource(R.string.proto_mode_pdf)
                            else stringResource(R.string.proto_mode_dpi, dpi),
                        )
                    },
                )
            }
            for (zoom in listOf(100, 200, 400)) {
                OutlinedButton(
                    enabled = !prototype.isBusy,
                    onClick = { prototype.changeZoom(zoom) },
                ) {
                    Text(stringResource(R.string.proto_zoom, zoom))
                }
            }
        }
    }

    @Composable
    private fun Export() {
        Section(R.string.proto_section_export) {
            FilterChip(
                selected = prototype.hasExactInk,
                onClick = { prototype.hasExactInk = true },
                label = { Text(stringResource(R.string.proto_ink_outline)) },
            )
            FilterChip(
                selected = !prototype.hasExactInk,
                onClick = { prototype.hasExactInk = false },
                label = { Text(stringResource(R.string.proto_ink_line)) },
            )
            FilterChip(
                selected = prototype.hasMuchInk,
                onClick = { prototype.hasMuchInk = !prototype.hasMuchInk },
                label = { Text(stringResource(R.string.proto_ink_much)) },
            )
            for ((index, assembler) in prototype.assemblers.withIndex()) {
                OutlinedButton(
                    enabled = !prototype.isBusy,
                    onClick = { prototype.exportMixed(index) },
                ) {
                    Text(stringResource(R.string.proto_export_mixed, assembler.name))
                }
                OutlinedButton(
                    enabled = !prototype.isBusy && prototype.shown != null,
                    onClick = { prototype.exportShown(index) },
                ) {
                    Text(stringResource(R.string.proto_export_shown, assembler.name))
                }
            }
            OutlinedButton(enabled = prototype.lastExport != null, onClick = ::share) {
                Text(stringResource(R.string.proto_share))
            }
        }
    }

    @Composable
    private fun Report(modifier: Modifier) {
        val list = rememberLazyListState()
        LaunchedEffect(prototype.report.size) {
            if (prototype.report.isNotEmpty()) list.scrollToItem(prototype.report.size - 1)
        }
        Column(modifier) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = ::copyReport) {
                    Text(stringResource(R.string.proto_copy))
                }
                OutlinedButton(onClick = { prototype.report.clear() }) {
                    Text(stringResource(R.string.proto_clear))
                }
            }
            SelectionContainer {
                LazyColumn(state = list) {
                    if (prototype.report.isEmpty()) {
                        item { Text(stringResource(R.string.proto_ready)) }
                    }
                    items(prototype.report.toList()) { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Section(title: Int, content: @Composable () -> Unit) {
        Text(
            stringResource(title),
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }

    @Composable
    private fun Action(text: Int, isMain: Boolean = false, onClick: () -> Unit) {
        if (isMain) {
            Button(onClick, enabled = !prototype.isBusy) { Text(stringResource(text)) }
        } else {
            OutlinedButton(onClick, enabled = !prototype.isBusy) { Text(stringResource(text)) }
        }
    }

    private fun copyReport() {
        val text = prototype.report.joinToString("\n")
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(LOG_TAG, text))
    }

    private fun share() {
        val uri = prototype.lastExport?.toUri() ?: return
        val send =
            Intent(Intent.ACTION_SEND)
                .setType(PDF_MIME_TYPE)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }
}
