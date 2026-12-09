package com.example.musicvisualizer

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.musicvisualizer.editor.Drawing
import com.example.musicvisualizer.editor.EditorState
import com.example.musicvisualizer.editor.Layer
import com.example.musicvisualizer.editor.LayerType
import com.example.musicvisualizer.editor.ProjectStore
import kotlin.math.abs
import kotlin.math.roundToInt

internal val ED_BG = Color(0xFF101014)
internal val ED_PANEL = Color(0xFF17171E)
internal val ED_SUB = Color(0xFFA8A8B4)
internal val ED_ACCENT = Color(0xFF7E8CE0)

/**
 * The Editor: stage (fixed project size, scaled to fit), inspector on the side, frame-based timeline below.
 * Everything edits the open Project through EditorState.edit, so undo, redraw and auto-save are automatic.
 */
@Composable
fun EditorScreen(vm: VisualizerViewModel) {
    val st = vm.editor
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false; st.saveNow() }
    }
    val pickers = rememberEditorPickers(vm)

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0.001f, 0.1f)
                last = now
                vm.editorTick(dt)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(ED_BG).systemBarsPadding()) {
        val wide = maxWidth > 700.dp
        Column(Modifier.fillMaxSize()) {
            TopBar(vm, st)
            st.message?.let { msg ->
                Row(Modifier.fillMaxWidth().background(Color(0x332E7D32)).padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(msg, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("✕", color = Color.White, modifier = Modifier.clickable { st.message = null }.padding(4.dp))
                }
            }
            if (wide) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Box(Modifier.weight(1f).fillMaxHeight()) { StageView(st) }
                    SidePanel(vm, st, pickers, Modifier.width(350.dp).fillMaxHeight())
                }
            } else {
                Box(Modifier.weight(0.9f).fillMaxWidth()) { StageView(st) }
                SidePanel(vm, st, pickers, Modifier.fillMaxWidth().weight(1f))
            }
            Timeline(st, Modifier.fillMaxWidth().height(if (wide) 250.dp else 220.dp))
        }
    }
    @Suppress("UNUSED_EXPRESSION") context
}

@Composable
private fun TopBar(vm: VisualizerViewModel, st: EditorState) {
    st.version.intValue
    Row(
        Modifier.fillMaxWidth().background(ED_PANEL).horizontalScroll(rememberScrollState()).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        SmallButton("✕") { vm.closeEditor() }
        SmallButton("Projects") { st.panel = "projects" }
        SmallButton("↶", enabled = st.canUndo) { st.undo() }
        SmallButton("↷", enabled = st.canRedo) { st.redo() }
        SmallButton("|◀") { vm.editorSeek(0.0) }
        SmallButton("◀1") { vm.editorSeek(st.shownFrame - 1.0) }
        SmallButton(if (st.playing) "❚❚" else "▶") { vm.editorTogglePlay() }
        SmallButton("1▶") { vm.editorSeek(st.shownFrame + 1.0) }
        Text("${st.timecode()}  f${st.shownFrame}", color = Color.White, fontSize = 13.sp)
        SmallButton("+ Add") { st.panel = "add" }
        SmallButton("Layer") { st.panel = "layer" }
        SmallButton("Lyrics") { st.panel = "lyrics" }
        SmallButton("Project") { st.panel = "project" }
        SmallButton("Export") { st.panel = "export" }
        SmallButton("Lab") { vm.closeEditor(); vm.openMotionLab() }
    }
}

/** Stage: the rendered frame, selection box, guides; drag/pinch/rotate the selected layer, tap to select, draw strokes. */
@Composable
private fun StageView(st: EditorState) {
    val outlinePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = 0xFF7E8CE0.toInt() } }
    val bmpPaint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    var guideX by remember { mutableStateOf<Float?>(null) }
    var guideY by remember { mutableStateOf<Float?>(null) }
    var stroke by remember { mutableStateOf<ArrayList<Float>?>(null) }
    var viewScale by remember { mutableFloatStateOf(1f) }
    var viewOx by remember { mutableFloatStateOf(0f) }
    var viewOy by remember { mutableFloatStateOf(0f) }
    fun toProject(o: Offset) = Offset((o.x - viewOx) / viewScale, (o.y - viewOy) / viewScale)

    val gestures = if (st.drawMode) Modifier.pointerInput("draw") {
        detectDragGestures(
            onDragStart = { o -> val p = toProject(o); stroke = arrayListOf(p.x, p.y) },
            onDrag = { change, _ -> change.consume(); val p = toProject(change.position); stroke?.let { it.add(p.x); it.add(p.y) }; st.version.intValue++ },
            onDragEnd = {
                val l = st.selected; val pts = stroke
                if (l != null && pts != null && pts.size >= 4) {
                    // Store points in the layer's own space so the drawing moves/scales with the layer.
                    val m = Matrix(); val inv = Matrix()
                    st.renderer.layerMatrix(st.project, l, st.shownFrame.toDouble(), st.audio, m); m.invert(inv)
                    val arr = pts.toFloatArray(); inv.mapPoints(arr)
                    val enc = Drawing.encode(st.brushWidth, l.color, arr.toList())
                    st.edit { l.str["strokes"] = (l.s("strokes") + "\n" + enc).trim() }
                }
                stroke = null
            }
        )
    } else Modifier
        .pointerInput("tap") {
            detectTapGestures(onTap = { o ->
                val p = toProject(o)
                val hit = st.renderer.hit(st.project, st.shownFrame.toDouble(), st.audio, p.x, p.y)
                st.selectedId = hit?.id ?: 0
                if (hit != null) st.panel = "layer"
                st.version.intValue++
            })
        }
        .pointerInput("transform") {
            detectTransformGestures { _, pan, zoom, rotation ->
                val l = st.selected ?: return@detectTransformGestures
                if (l.locked) return@detectTransformGestures
                val f = st.shownFrame
                val pr = st.project
                st.edit {
                    var x = l.p("x", pr.width / 2f).at(f.toDouble()) + pan.x / viewScale
                    var y = l.p("y", pr.height / 2f).at(f.toDouble()) + pan.y / viewScale
                    // Snap engine > Guides: stage centre/edges and other layers' centres.
                    val tol = 10f / viewScale
                    val xs = listOf(pr.width / 2f, 0f, pr.width.toFloat()) + pr.layers.filter { it !== l }.map { it.p("x", pr.width / 2f).at(f.toDouble()) }
                    val ys = listOf(pr.height / 2f, 0f, pr.height.toFloat()) + pr.layers.filter { it !== l }.map { it.p("y", pr.height / 2f).at(f.toDouble()) }
                    guideX = xs.firstOrNull { abs(it - x) < tol }?.also { x = it }
                    guideY = ys.firstOrNull { abs(it - y) < tol }?.also { y = it }
                    l.p("x", pr.width / 2f).set(f, x); l.p("y", pr.height / 2f).set(f, y)
                    if (zoom != 1f) { val s = l.p("scale", 1f); s.set(f, (s.at(f.toDouble()) * zoom).coerceIn(0.02f, 50f)) }
                    if (rotation != 0f) { val r = l.p("rotation"); var nr = r.at(f.toDouble()) + rotation; val snapped = (nr / 15f).roundToInt() * 15f; if (abs(snapped - nr) < 2f) nr = snapped; r.set(f, nr) }
                }
            }
        }
        .pointerInput("guides-off") { detectTapGestures(onPress = { tryAwaitRelease(); guideX = null; guideY = null }) }

    Canvas(Modifier.fillMaxSize().clipToBounds().background(Color(0xFF0B0B0E)).then(gestures)) {
        st.version.intValue; st.shownFrame
        val pr = st.project
        val s = minOf(size.width / pr.width, size.height / pr.height)
        val ox = (size.width - pr.width * s) / 2f; val oy = (size.height - pr.height * s) / 2f
        viewScale = s; viewOx = ox; viewOy = oy
        val bmp = st.renderPreview()
        drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            nc.drawBitmap(bmp, null, RectF(ox, oy, ox + pr.width * s, oy + pr.height * s), bmpPaint)
            val sel = st.selected
            if (sel != null && !st.playing) {
                st.renderer.outline(pr, sel, st.shownFrame.toDouble(), st.audio)?.let { pts ->
                    for (i in pts.indices step 2) { pts[i] = ox + pts[i] * s; pts[i + 1] = oy + pts[i + 1] * s }
                    for (i in 0 until 4) { val j = (i + 1) % 4; nc.drawLine(pts[i * 2], pts[i * 2 + 1], pts[j * 2], pts[j * 2 + 1], outlinePaint) }
                }
            }
        }
        guideX?.let { gx -> drawLine(Color(0xFFFF4081), Offset(ox + gx * s, oy), Offset(ox + gx * s, oy + pr.height * s), 1.5f) }
        guideY?.let { gy -> drawLine(Color(0xFFFF4081), Offset(ox, oy + gy * s), Offset(ox + pr.width * s, oy + gy * s), 1.5f) }
        if (st.showSafeArea) {
            for (k in listOf(0.9f, 0.8f)) {
                val w = pr.width * s * k; val h = pr.height * s * k
                drawRect(Color(0x66FFFFFF), Offset(ox + (pr.width * s - w) / 2, oy + (pr.height * s - h) / 2), Size(w, h), style = Stroke(1.5f))
            }
            if (pr.height > pr.width) { // 9:16: Shorts/Reels/TikTok UI zones
                drawRect(Color(0x33FF5252), Offset(ox, oy + pr.height * s * 0.82f), Size(pr.width * s, pr.height * s * 0.18f))
                drawRect(Color(0x33FF5252), Offset(ox + pr.width * s * 0.85f, oy + pr.height * s * 0.4f), Size(pr.width * s * 0.15f, pr.height * s * 0.42f))
            }
        }
        stroke?.let { pts ->
            for (i in 2 until pts.size - 1 step 2) drawLine(Color.White, Offset(ox + pts[i - 2] * s, oy + pts[i - 1] * s), Offset(ox + pts[i] * s, oy + pts[i + 1] * s), st.brushWidth * s)
        }
    }
}

/**
 * Timeline: ruler (seconds, beats, sections, markers, playhead; drag to scrub) and one row per layer
 * (top row = front). Drag a bar to move it in time, its ends to trim; keyframes show as diamonds.
 */
@Composable
private fun Timeline(st: EditorState, modifier: Modifier) {
    st.version.intValue
    var zoom by remember { mutableFloatStateOf(1f) }
    var scroll by remember { mutableFloatStateOf(0f) }
    val pr = st.project
    Column(modifier.background(ED_PANEL).padding(4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallButton("−") { zoom = (zoom / 1.5f).coerceAtLeast(1f) }
            SmallButton("+") { zoom = (zoom * 1.5f).coerceAtMost(60f) }
            Slider(scroll, { scroll = it }, Modifier.width(160.dp).height(24.dp))
            SmallButton(if (st.snapBeats) "Snap: beats ✓" else "Snap: frames") { st.snapBeats = !st.snapBeats }
            SmallButton("+ Marker") { st.edit { it.markers.add(st.shownFrame); it.markers.sort() } }
            SmallButton("Clear markers") { st.edit { it.markers.clear() } }
            st.beatMap?.let { Text("%.1f BPM · %d beats".format(it.bpm, st.beatFrames.size), color = ED_SUB, fontSize = 11.sp) }
                ?: Text("Open the song (Project panel) to see beats", color = ED_SUB, fontSize = 11.sp)
        }
        val visibleFrames = pr.durationFrames / zoom.toDouble()
        val first = scroll * (pr.durationFrames - visibleFrames)
        fun xOf(f: Double, w: Float) = ((f - first) / visibleFrames * w).toFloat()
        fun fOf(x: Float, w: Float): Double = first + x / w * visibleFrames
        Row {
            Box(Modifier.width(170.dp))
            Canvas(Modifier.weight(1f).height(30.dp)
                .pointerInput(zoom, scroll) {
                    detectTapGestures { o -> st.seekFromUi(st.snap(fOf(o.x, size.width.toFloat()))) }
                }
                .pointerInput(zoom, scroll, "drag") {
                    detectDragGestures { change, _ -> change.consume(); st.seekFromUi(st.snap(fOf(change.position.x, size.width.toFloat()))) }
                }) {
                st.shownFrame
                drawRect(Color(0xFF202028))
                val w = size.width
                val secStep = if (visibleFrames / pr.fps > 40) 5 else 1
                var s = (first / pr.fps).toInt()
                while (s * pr.fps <= first + visibleFrames) {
                    val x = xOf(s * pr.fps.toDouble(), w)
                    if (s % secStep == 0) {
                        drawLine(Color(0xFF666670), Offset(x, 0f), Offset(x, size.height), 1f)
                        drawIntoCanvas { it.nativeCanvas.drawText("%d:%02d".format(s / 60, s % 60), x + 3f, 22f, rulerText) }
                    }
                    s++
                }
                if (zoom > 8f) { var f = first.toInt(); while (f < first + visibleFrames) { val x = xOf(f.toDouble(), w); drawLine(Color(0xFF3A3A44), Offset(x, size.height * 0.7f), Offset(x, size.height), 1f); f++ } }
                st.beatFrames.forEach { b -> val x = xOf(b.toDouble(), w); if (x in 0f..w) drawLine(Color(0xFF4FC3F7), Offset(x, size.height * 0.55f), Offset(x, size.height), 1.5f) }
                st.sectionFrames.forEach { b -> val x = xOf(b.toDouble(), w); if (x in 0f..w) drawLine(Color(0xFFFFA726), Offset(x, 0f), Offset(x, size.height), 3f) }
                pr.markers.forEach { b -> val x = xOf(b.toDouble(), w); if (x in 0f..w) drawLine(Color(0xFFFFEB3B), Offset(x, 0f), Offset(x, size.height * 0.5f), 3f) }
                val px = xOf(st.shownFrame.toDouble(), w)
                drawLine(Color.White, Offset(px, 0f), Offset(px, size.height), 2f)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (l in pr.layers.asReversed()) LayerRow(st, l, ::xOf, ::fOf, visibleFrames)
        }
    }
}

private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFBBBBC4.toInt(); textSize = 22f }

@Composable
private fun LayerRow(st: EditorState, l: Layer, xOf: (Double, Float) -> Float, fOf: (Float, Float) -> Double, visibleFrames: Double) {
    val selected = st.selectedId == l.id
    val depth = run { var d = 0; var p = l.parent; while (p != 0 && d < 5) { d++; p = st.project.layer(p)?.parent ?: 0 }; d }
    Row(Modifier.fillMaxWidth().height(26.dp).background(if (selected) Color(0x223F51B5) else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(170.dp).padding(start = (4 + depth * 10).dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (l.visible) "👁" else "–", fontSize = 11.sp, color = Color.White, modifier = Modifier.clickable { st.edit { l.visible = !l.visible } }.padding(3.dp))
            Text(if (l.locked) "🔒" else "·", fontSize = 11.sp, color = Color.White, modifier = Modifier.clickable { st.edit { l.locked = !l.locked } }.padding(3.dp))
            Text(if (st.soloId == l.id) "S" else "s", fontSize = 11.sp, color = if (st.soloId == l.id) Color(0xFFFFEB3B) else ED_SUB,
                modifier = Modifier.clickable { st.soloId = if (st.soloId == l.id) 0 else l.id; st.version.intValue++ }.padding(3.dp))
            Text(l.name, color = if (l.visible) Color.White else ED_SUB, fontSize = 11.sp, maxLines = 1,
                modifier = Modifier.weight(1f).clickable { st.selectedId = l.id; st.panel = "layer"; st.version.intValue++ })
        }
        var mode by remember { mutableStateOf(0) }
        var acc by remember { mutableFloatStateOf(0f) }
        Canvas(Modifier.weight(1f).fillMaxHeight()
            .pointerInput(l.id, visibleFrames) {
                detectTapGestures { o -> st.selectedId = l.id; st.panel = "layer"; st.seekFromUi(st.snap(fOf(o.x, size.width.toFloat()))) }
            }
            .pointerInput(l.id, visibleFrames, "drag") {
                detectDragGestures(
                    onDragStart = { o ->
                        st.selectedId = l.id
                        val w = size.width.toFloat()
                        val x0 = xOf(l.startFrame.toDouble(), w); val x1 = xOf(l.endFrame.toDouble(), w)
                        mode = when { abs(o.x - x0) < 28f -> 1; abs(o.x - x1) < 28f -> 2; else -> 3 }
                        acc = 0f
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        acc += amount.x
                        val df = (acc / size.width * visibleFrames).roundToInt()
                        if (df != 0) {
                            acc -= (df * size.width / visibleFrames).toFloat()
                            st.edit {
                                when (mode) {
                                    1 -> l.startFrame = (l.startFrame + df).coerceIn(0, l.endFrame - 1)
                                    2 -> l.endFrame = (l.endFrame + df).coerceIn(l.startFrame + 1, st.project.durationFrames)
                                    else -> { val d = df.coerceIn(-l.startFrame, st.project.durationFrames - l.endFrame); l.startFrame += d; l.endFrame += d; l.props.values.forEach { pr -> pr.keys.replaceAll { k -> k.copy(frame = k.frame + d) } } }
                                }
                            }
                        }
                    }
                )
            }) {
            st.version.intValue; st.shownFrame
            val w = size.width
            val x0 = xOf(l.startFrame.toDouble(), w).coerceAtLeast(0f); val x1 = xOf(l.endFrame.toDouble(), w).coerceAtMost(w)
            val col = when (l.type) { LayerType.TEXT, LayerType.LYRICS -> Color(0xFF9575CD); LayerType.GENERATOR -> Color(0xFF4DB6AC); LayerType.ADJUST -> Color(0xFFE57373)
                LayerType.IMAGE, LayerType.VIDEO, LayerType.SEQUENCE -> Color(0xFF64B5F6); LayerType.CUTS -> Color(0xFFFFB74D); else -> Color(0xFF90A4AE) }
            if (x1 > x0) drawRect(col.copy(alpha = if (l.visible) 0.75f else 0.25f), Offset(x0, 4f), Size(x1 - x0, size.height - 8f))
            if (selected) drawRect(Color.White, Offset(x0, 4f), Size((x1 - x0).coerceAtLeast(1f), size.height - 8f), style = Stroke(1.5f))
            val keyFrames = l.props.values.flatMap { it.keys.map { k -> k.frame } }.toSet()
            for (k in keyFrames) {
                val x = xOf(k.toDouble(), w); if (x < 0 || x > w) continue
                val cy = size.height / 2; val r = 6f
                val path = androidx.compose.ui.graphics.Path().apply { moveTo(x, cy - r); lineTo(x + r, cy); lineTo(x, cy + r); lineTo(x - r, cy); close() }
                drawPath(path, Color(0xFFFFEB3B))
            }
            val px = xOf(st.shownFrame.toDouble(), w)
            drawLine(Color.White, Offset(px, 0f), Offset(px, size.height), 1.5f)
        }
    }
}

