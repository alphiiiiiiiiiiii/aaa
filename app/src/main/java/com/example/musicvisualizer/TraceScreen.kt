package com.example.musicvisualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Trace tool screen. Tools: Trace (draw around the thing, it snaps to the edge), Add and Remove brushes.
 * One finger or the S Pen draws; two fingers zoom and move the picture.
 */
@Composable
fun TraceEditor(vm: VisualizerViewModel, t: TraceSession) {
    var tool by remember { mutableStateOf(0) } // 0 = Trace, 1 = Add, 2 = Remove
    var penOnly by remember { mutableStateOf(false) }
    var brushDp by remember { mutableFloatStateOf(18f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    // The line being drawn right now, in picture pixels.
    val stroke = remember { ArrayList<Offset>() }
    var strokeVersion by remember { mutableStateOf(0) }
    val density = LocalDensity.current

    Column(Modifier.fillMaxSize().background(PanelStyle.PanelBg)) {
        t.version.intValue // the buttons below depend on the mask and undo steps
        Row(
            Modifier
                .fillMaxWidth()
                .background(PanelStyle.Card)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallButton("Cancel", danger = true) { vm.traceCancel() }
            ToolDivider()
            SmallButton("Trace", selected = tool == 0) { tool = 0 }
            SmallButton("Add", selected = tool == 1) { tool = 1 }
            SmallButton("Remove", selected = tool == 2) { tool = 2 }
            ToolDivider()
            SmallButton("Snap again", enabled = !vm.traceBusy && t.traceX != null) { vm.traceSnap(null, null) }
            SmallButton("Undo", enabled = t.canUndo && !vm.traceBusy) { vm.traceUndo() }
            SmallButton("Fit") { zoom = 1f; panX = 0f; panY = 0f }
            ToolDivider()
            SmallButton("AI snap", selected = vm.traceAi) { vm.traceAi = !vm.traceAi }
            SmallButton("Pen only", selected = penOnly) { penOnly = !penOnly }
            ToolDivider()
            SmallButton("Add as object", enabled = !vm.traceBusy && t.mask != null, selected = t.mask != null) { vm.traceFinish() }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .background(PanelStyle.Card)
                .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Brush", color = PanelStyle.Subtle, fontSize = PanelStyle.Small, modifier = Modifier.width(40.dp))
            ThinSlider(value = brushDp, onValueChange = { brushDp = it }, valueRange = 3f..80f, modifier = Modifier.width(180.dp))
            if (!vm.traceAi) {
                Text("Tolerance", color = PanelStyle.Subtle, fontSize = PanelStyle.Small, modifier = Modifier.padding(start = 12.dp).width(58.dp))
                ThinSlider(
                    value = vm.traceTolerance, onValueChange = { vm.traceTolerance = it }, valueRange = 0f..100f,
                    modifier = Modifier.width(150.dp)
                )
            }
            Text(
                vm.traceNote, color = PanelStyle.Subtle, fontSize = PanelStyle.Small, maxLines = 2,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(PanelStyle.Hairline))

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            val viewW = constraints.maxWidth.toFloat()
            val viewH = constraints.maxHeight.toFloat()
            val fit = min(viewW / t.w, viewH / t.h)
            fun scale() = fit * zoom
            fun originX() = (viewW - t.w * scale()) / 2f + panX
            fun originY() = (viewH - t.h * scale()) / 2f + panY
            fun toPicture(p: Offset) = Offset((p.x - originX()) / scale(), (p.y - originY()) / scale())
            val brushPx = with(density) { brushDp.dp.toPx() }

            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(tool, penOnly, t, brushPx, viewW, viewH) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val drawAllowed = !penOnly || down.type == PointerType.Stylus
                            var drawing = drawAllowed
                            var last = toPicture(down.position)
                            if (drawing) {
                                stroke.clear()
                                stroke.add(last)
                                if (tool != 0) {
                                    vm.traceBrushStart()
                                    vm.traceBrush(last.x, last.y, last.x, last.y, brushPx / scale(), tool == 1)
                                }
                                strokeVersion++
                            }
                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2 || !drawAllowed) {
                                    // Two fingers (or a finger while "Pen only" is on): zoom and move the picture.
                                    if (drawing) {
                                        drawing = false
                                        stroke.clear()
                                        strokeVersion++
                                    }
                                    val z = ev.calculateZoom()
                                    val pan = ev.calculatePan()
                                    val c = ev.calculateCentroid()
                                    if (c != Offset.Unspecified) {
                                        val before = toPicture(c)
                                        zoom = (zoom * z).coerceIn(1f, 12f)
                                        // keep the picture point under the fingers in place, then follow the pan
                                        panX += c.x - (originX() + before.x * scale()) + pan.x
                                        panY += c.y - (originY() + before.y * scale()) + pan.y
                                    }
                                    ev.changes.forEach { it.consume() }
                                } else if (drawing) {
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: continue
                                    val p = toPicture(ch.position)
                                    if (tool == 0) {
                                        stroke.add(p)
                                    } else {
                                        vm.traceBrush(last.x, last.y, p.x, p.y, brushPx / scale(), tool == 1)
                                        stroke.clear()
                                        stroke.add(p) // only the brush position is shown
                                    }
                                    last = p
                                    strokeVersion++
                                    ch.consume()
                                }
                            }
                            if (drawing && tool == 0 && stroke.size >= 2) {
                                vm.traceSnap(FloatArray(stroke.size) { stroke[it].x }, FloatArray(stroke.size) { stroke[it].y })
                            }
                            stroke.clear()
                            strokeVersion++
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    t.version.intValue
                    strokeVersion
                    val sc = scale()
                    val ox = originX()
                    val oy = originY()
                    val dst = IntOffset(ox.roundToInt(), oy.roundToInt())
                    val size = IntSize(max(1, (t.w * sc).roundToInt()), max(1, (t.h * sc).roundToInt()))
                    drawImage(t.photo, dstOffset = dst, dstSize = size, filterQuality = FilterQuality.Medium)
                    drawImage(t.overlay, dstOffset = dst, dstSize = size, filterQuality = FilterQuality.None)
                    if (tool == 0 && stroke.size >= 2) {
                        val path = Path()
                        path.moveTo(ox + stroke[0].x * sc, oy + stroke[0].y * sc)
                        for (i in 1 until stroke.size) path.lineTo(ox + stroke[i].x * sc, oy + stroke[i].y * sc)
                        drawPath(path, Color(0xFFFFD54F), style = Stroke(width = 3f))
                    }
                    if (tool != 0 && stroke.isNotEmpty()) {
                        val p = stroke.last()
                        drawCircle(
                            Color.White, radius = brushPx, center = Offset(ox + p.x * sc, oy + p.y * sc),
                            style = Stroke(width = 2f)
                        )
                    }
                }
            }
        }
    }
}

/** A thin vertical line between groups of tool buttons. */
@Composable
private fun ToolDivider() {
    Box(
        Modifier
            .padding(horizontal = 4.dp)
            .width(1.dp)
            .height(14.dp)
            .background(PanelStyle.ControlBorder)
    )
}
