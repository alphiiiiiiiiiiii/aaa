package com.example.musicvisualizer

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.musicvisualizer.editor.AnimProp
import com.example.musicvisualizer.editor.Drawing
import com.example.musicvisualizer.editor.EditorState
import com.example.musicvisualizer.editor.Fx
import com.example.musicvisualizer.editor.KeyEase
import com.example.musicvisualizer.editor.Layer
import com.example.musicvisualizer.editor.LayerType
import com.example.musicvisualizer.editor.ProjectStore
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Editor in a docked "studio" layout:
 *   menu bar + tool bar
 *   Project / Effect Controls (left) | Composition viewer (centre) | Preview + Properties + Align/Audio/Effects/Lyrics (right)
 *   Timeline (bottom): layer columns, twirl-down properties with keyframes, Render Queue tab.
 * Every change goes through EditorState.edit, so undo, redraw and auto-save are automatic.
 */
@Composable
fun EditorScreen(vm: VisualizerViewModel) {
    val st = vm.editor
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false; st.saveNow() }
    }
    val pk = rememberEditorPickers(vm)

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
        val wide = maxWidth > 900.dp
        Column(Modifier.fillMaxSize()) {
            MenuBar(vm, st, pk)
            ToolBar(vm, st)
            st.message?.let { msg ->
                Row(Modifier.fillMaxWidth().background(Color(0xFF233042)).padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(msg, color = ED_TEXT, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("✕", color = ED_SUB, modifier = Modifier.clickable { st.message = null }.padding(4.dp))
                }
            }
            Row(Modifier.weight(0.58f).fillMaxWidth().padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (wide) LeftColumn(st, pk, Modifier.width(250.dp).fillMaxHeight())
                ViewerPanel(st, Modifier.weight(1f).fillMaxHeight())
                RightColumn(vm, st, pk, Modifier.width(if (wide) 300.dp else 260.dp).fillMaxHeight())
            }
            TimelinePanel(vm, st, Modifier.weight(0.42f).fillMaxWidth().padding(horizontal = 2.dp))
        }
    }

    when (st.dialog) {
        "projects" -> EditorDialog("New / open project", { st.dialog = null }) {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) { ProjectsPanel(st) }
        }
        "comp" -> EditorDialog("Composition settings", { st.dialog = null }) {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) { ProjectPanel(vm, st, pk) }
        }
    }
}

// ------------------------------------------------------------------ menu bar and tool bar

@Composable
private fun MenuBar(vm: VisualizerViewModel, st: EditorState, pk: EditorPickers) {
    st.version.intValue
    Row(Modifier.fillMaxWidth().background(ED_BG).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        MenuTitle("File") { listOf(
            MenuEntry("New / open project…") { st.dialog = "projects" },
            MenuEntry("Save now") { st.edit { }; st.saveNow(); st.note("Saved.") },
            MenuEntry("-"),
            MenuEntry("Import song…") { pk.song() },
            MenuEntry("Import image…") { pk.image() },
            MenuEntry("Import video…") { pk.video() },
            MenuEntry("Import frame sequence…") { pk.sequence() },
            MenuEntry("Import font…", st.selected?.type == LayerType.TEXT || st.selected?.type == LayerType.LYRICS) { pk.font() },
            MenuEntry("Import lyrics (.lrc)…") { pk.lrc() },
            MenuEntry("Colors from album cover…") { pk.album() },
            MenuEntry("-"),
            MenuEntry("Export (Render Queue)") { st.bottomTab = "render" },
            MenuEntry("Motion lab") { vm.closeEditor(); vm.openMotionLab() },
            MenuEntry("Close editor") { vm.closeEditor() },
        ) }
        MenuTitle("Edit") { val l = st.selected; listOf(
            MenuEntry("Undo", st.canUndo) { st.undo() },
            MenuEntry("Redo", st.canRedo) { st.redo() },
            MenuEntry("-"),
            MenuEntry("Duplicate layer", l != null) { l?.let { duplicate(st, it) } },
            MenuEntry("Delete layer", l != null) { l?.let { delete(st, it) } },
            MenuEntry("Bring forward", l != null) { l?.let { move(st, it, 1) } },
            MenuEntry("Send backward", l != null) { l?.let { move(st, it, -1) } },
            MenuEntry("Deselect", l != null) { st.selectedId = 0; st.version.intValue++ },
        ) }
        MenuTitle("Composition") { listOf(
            MenuEntry("Composition settings…") { st.dialog = "comp" },
            MenuEntry("Add marker at playhead") { st.edit { it.markers.add(st.shownFrame); it.markers.sort() } },
            MenuEntry("Clear markers", st.project.markers.isNotEmpty()) { st.edit { it.markers.clear() } },
            MenuEntry("Song starts at playhead", st.project.songUri != null) { st.edit { it.songStartSec = it.songStartSec + st.shownFrame / it.fps.toDouble() }; st.refreshBeats(); vm.editorSeek(0.0) },
            MenuEntry("-"),
            MenuEntry("Snap to beats", checked = st.snapBeats) { st.snapBeats = !st.snapBeats },
            MenuEntry("Safe areas", checked = st.showSafeArea) { st.showSafeArea = !st.showSafeArea },
        ) }
        MenuTitle("Layer") { val l = st.selected
            LayerPresets.structure.map { (id, label) -> MenuEntry("New $label") { LayerPresets.add(st, id) } } +
            LayerPresets.shapes.map { (id, label) -> MenuEntry("New shape: $label") { LayerPresets.add(st, id) } } +
            listOf(MenuEntry("New image…") { pk.image() }, MenuEntry("New video…") { pk.video() }, MenuEntry("New frame sequence…") { pk.sequence() },
                MenuEntry("New generator…") { st.rightSection = "effects" }, MenuEntry("-")) +
            LayerPresets.adjust.map { (id, label) -> MenuEntry("New $label") { LayerPresets.add(st, id) } } +
            listOf(MenuEntry("-"),
                MenuEntry("Show layer", l != null, l?.visible) { l?.let { st.edit { _ -> it.visible = !it.visible } } },
                MenuEntry("Lock layer", l != null, l?.locked) { l?.let { st.edit { _ -> it.locked = !it.locked } } },
                MenuEntry("Solo layer", l != null, l != null && st.soloId == l.id) { l?.let { st.soloId = if (st.soloId == it.id) 0 else it.id; st.version.intValue++ } })
        }
        MenuTitle("Effect") { val l = st.selected
            if (l == null) listOf(MenuEntry("Select a layer first", false))
            else (if (l.type == LayerType.ADJUST) Fx.adjustKinds else Fx.layerKinds).map { k -> MenuEntry("Add " + Fx.label(k)) { addEffect(st, l, k); st.leftTab = "effects" } }
        }
        MenuTitle("Animation") { val l = st.selected; val f = st.shownFrame; listOf(
            MenuEntry("Keyframe transform at playhead", l != null) { l?.let { st.edit { _ -> TRANSFORM.forEach { (k, _, d) -> val p = it.p(k, d(st)); if (p.keyAt(f) == null) p.toggleKey(f, p.at(f.toDouble())) } } } },
            MenuEntry("Remove keyframes at playhead", l != null) { l?.let { st.edit { _ -> it.props.values.forEach { p -> p.keys.removeAll { k -> k.frame == f } } } } },
            MenuEntry("Previous keyframe", l != null) { l?.let { k -> allKeys(k).lastOrNull { it < f }?.let { vm.editorSeek(it.toDouble()) } } },
            MenuEntry("Next keyframe", l != null) { l?.let { k -> allKeys(k).firstOrNull { it > f }?.let { vm.editorSeek(it.toDouble()) } } },
            MenuEntry("-"),
        ) + KeyEase.entries.map { e -> MenuEntry("Ease keys at playhead: ${e.label}", l != null) {
            l?.let { st.edit { _ -> it.props.values.forEach { p -> val i = p.keys.indexOfFirst { k -> k.frame == f }; if (i >= 0) p.keys[i] = p.keys[i].copy(ease = e) } } }
        } } }
        MenuTitle("View") { listOf(
            MenuEntry("Zoom to fit", checked = st.viewZoom == 0f) { fitView(st) },
            MenuEntry("Zoom 50%", checked = st.viewZoom == 0.5f) { st.viewZoom = 0.5f; st.viewPanX = 0f; st.viewPanY = 0f },
            MenuEntry("Zoom 100%", checked = st.viewZoom == 1f) { st.viewZoom = 1f; st.viewPanX = 0f; st.viewPanY = 0f },
            MenuEntry("-"),
            MenuEntry("Preview quality: Full", checked = st.previewQuality == 1f) { st.previewQuality = 1f },
            MenuEntry("Preview quality: Half", checked = st.previewQuality == 0.5f) { st.previewQuality = 0.5f },
            MenuEntry("Preview quality: Third", checked = st.previewQuality == 0.33f) { st.previewQuality = 0.33f },
            MenuEntry("-"),
            MenuEntry("Safe areas", checked = st.showSafeArea) { st.showSafeArea = !st.showSafeArea },
        ) }
        MenuTitle("Window") { listOf(
            MenuEntry("Project", checked = st.leftTab == "project") { st.leftTab = "project" },
            MenuEntry("Effect Controls", checked = st.leftTab == "effects") { st.leftTab = "effects" },
            MenuEntry("Align", checked = st.rightSection == "align") { st.rightSection = "align" },
            MenuEntry("Audio", checked = st.rightSection == "audio") { st.rightSection = "audio" },
            MenuEntry("Effects & Presets", checked = st.rightSection == "effects") { st.rightSection = "effects" },
            MenuEntry("Lyrics", checked = st.rightSection == "lyrics") { st.rightSection = "lyrics" },
            MenuEntry("Timeline", checked = st.bottomTab == "comp") { st.bottomTab = "comp" },
            MenuEntry("Render Queue", checked = st.bottomTab == "render") { st.bottomTab = "render" },
        ) }
        MenuTitle("Help") { listOf(
            MenuEntry("Quick tips") { st.note("Tap a layer to select. Drag blue numbers to change them, tap to type. Twirl a layer (▸) in the timeline to see its keyframes; tap the stopwatch to animate. Pinch the viewer with the Hand tool to zoom.") },
        ) }
    }
}

@Composable
private fun ToolBar(vm: VisualizerViewModel, st: EditorState) {
    st.version.intValue
    Row(Modifier.fillMaxWidth().height(40.dp).background(ED_PANEL).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("‹ Visualizer", color = ED_SUB, fontSize = 12.sp, modifier = Modifier.clickable { vm.closeEditor() }.padding(horizontal = 6.dp, vertical = 6.dp))
        ToolDivider()
        GlyphButton("arrow", st.tool == "select") { st.tool = "select" }
        GlyphButton("hand", st.tool == "hand") { st.tool = "hand" }
        GlyphButton("zoom", st.tool == "zoom") { st.tool = "zoom" }
        ToolDivider()
        GlyphButton("text", st.tool == "text") { st.tool = "text" }
        Box {
            var open by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(if (st.shapeKind == "ellipse" || st.shapeKind == "star") st.shapeKind else "rect", st.tool == "shape") { st.tool = "shape" }
                Text("▾", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.clickable { open = true }.padding(2.dp))
            }
            DropdownMenu(open, { open = false }, Modifier.background(Color(0xFF2E2E2E))) {
                LayerPresets.shapes.forEach { (id, label) ->
                    DropdownMenuItem(text = { Text(label, color = ED_TEXT, fontSize = 13.sp) }, onClick = { open = false; st.shapeKind = id; st.tool = "shape" }, modifier = Modifier.height(36.dp))
                }
            }
        }
        GlyphButton("pen", st.tool == "pen") { st.tool = "pen" }
        ToolDivider()
        Toggle("Snapping", st.snapBeats) { st.snapBeats = it }
        ToolDivider()
        Text("↶", color = if (st.canUndo) ED_TEXT else ED_SUB, fontSize = 18.sp, modifier = Modifier.clickable(enabled = st.canUndo) { st.undo() }.padding(horizontal = 8.dp))
        Text("↷", color = if (st.canRedo) ED_TEXT else ED_SUB, fontSize = 18.sp, modifier = Modifier.clickable(enabled = st.canRedo) { st.redo() }.padding(horizontal = 8.dp))
        ToolDivider()
        Text(toolHint(st), color = ED_SUB, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 6.dp))
        Spacer(Modifier.width(24.dp))
        EdButton("Export", accent = true) { st.bottomTab = "render" }
    }
}

private fun toolHint(st: EditorState) = when (st.tool) {
    "hand" -> "Drag to pan, pinch to zoom the view"
    "zoom" -> "Tap to zoom in, double-tap to fit"
    "text" -> "Tap the frame to place text"
    "shape" -> "Tap the frame to place a shape"
    "pen" -> "Draw on the frame (S Pen or finger)"
    else -> "Tap to select · drag to move · pinch to scale/rotate"
}

@Composable private fun ToolDivider() = Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(20.dp).background(Color(0xFF3A3A3A)))

// ------------------------------------------------------------------ shared layer commands (menus, Properties, timeline)

/** Transform rows: key, label, default (depends on the frame size). */
private val TRANSFORM: List<Triple<String, String, (EditorState) -> Float>> = listOf(
    Triple("x", "Position X", { s -> s.project.width / 2f }), Triple("y", "Position Y", { s -> s.project.height / 2f }),
    Triple("scale", "Scale", { _ -> 1f }), Triple("rotation", "Rotation", { _ -> 0f }), Triple("opacity", "Opacity", { _ -> 1f }), Triple("depth", "Depth", { _ -> 0f }),
)

private fun allKeys(l: Layer): List<Int> = (l.props.values.flatMap { p -> p.keys.map { it.frame } } + l.effects.flatMap { e -> e.amount.keys.map { it.frame } }).distinct().sorted()

internal fun duplicate(st: EditorState, l: Layer) { val c = l.copy(st.project.nextId++); st.edit { it.layers.add(it.layers.indexOf(l) + 1, c) }; st.selectedId = c.id }
internal fun delete(st: EditorState, l: Layer) { st.edit { it.layers.remove(l); it.layers.forEach { o -> if (o.parent == l.id) o.parent = 0 } }; st.selectedId = 0 }
internal fun move(st: EditorState, l: Layer, d: Int) { st.edit { val i = it.layers.indexOf(l); val j = i + d; if (j in it.layers.indices) { it.layers.removeAt(i); it.layers.add(j, l) } } }

private fun fitView(st: EditorState) { st.viewZoom = 0f; st.viewPanX = 0f; st.viewPanY = 0f }

// ------------------------------------------------------------------ left: Project / Effect Controls

@Composable
private fun LeftColumn(st: EditorState, pk: EditorPickers, modifier: Modifier) {
    st.version.intValue
    Column(modifier.background(ED_PANEL)) {
        PanelBar {
            PanelTab("Project ≡", st.leftTab == "project") { st.leftTab = "project" }
            PanelTab("Effect Controls", st.leftTab == "effects") { st.leftTab = "effects" }
        }
        if (st.leftTab == "effects") {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp)) {
                val l = st.selected
                if (l == null) Sub("Select a layer to see its effects.") else { Text(l.name, color = ED_TEXT, fontSize = 12.sp); EffectsEditor(st, l) }
            }
        } else ProjectBin(st, pk, Modifier.weight(1f))
    }
}

@Composable
private fun ProjectBin(st: EditorState, pk: EditorPickers, modifier: Modifier) {
    val ctx = LocalContext.current
    val pr = st.project
    var search by remember { mutableStateOf("") }
    var openFolders by remember { mutableStateOf(setOf("comps", "media")) }
    var importOpen by remember { mutableStateOf(false) }
    val projects = remember(st.version.intValue / 20) { ProjectStore.list(ctx) }
    val media = remember(st.version.intValue) { ProjectStore.media(ctx) }
    val fonts = remember(st.version.intValue / 20) { ProjectStore.fonts(ctx) }
    Column(modifier) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.width(72.dp).height(42.dp).background(Color.Black)) {
                st.shownFrame
                st.lastPreview()?.let { b -> drawIntoCanvas { it.nativeCanvas.drawBitmap(b, null, RectF(0f, 0f, size.width, size.height), null) } }
            }
            Column(Modifier.padding(start = 8.dp)) {
                Text(pr.name, color = ED_TEXT, fontSize = 12.sp, maxLines = 1)
                Text("${pr.width} x ${pr.height} (1.00)", color = ED_SUB, fontSize = 10.sp)
                Text("Δ ${st.longTimecode(pr.durationFrames)}, ${pr.fps} fps", color = ED_SUB, fontSize = 10.sp)
            }
        }
        SearchField(search, "Search project", Modifier.padding(horizontal = 8.dp)) { search = it }
        Row(Modifier.fillMaxWidth().background(ED_HEAD).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text("Name", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.weight(1f)); Text("Type", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.width(76.dp))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            fun match(n: String) = search.isBlank() || n.contains(search, true)
            @Composable fun folder(id: String, label: String, count: Int) = BinRow("folder", Color(0xFFE6C34A), label, "Folder ($count)", false, indent = 0,
                twirl = if (id in openFolders) "twirlOpen" else "twirl") { openFolders = if (id in openFolders) openFolders - id else openFolders + id }
            folder("comps", "Compositions", projects.size)
            if ("comps" in openFolders) projects.filter { match(it.nameWithoutExtension) }.forEach { f ->
                val current = f.nameWithoutExtension == ProjectStore.fileFor(ctx, pr).nameWithoutExtension
                BinRow("comp", Color(0xFFC9A77A), f.nameWithoutExtension, "Composition", current) { if (!current) ProjectStore.load(f)?.let { st.open(it) } }
            }
            folder("media", "Media", media.size)
            if ("media" in openFolders) media.filter { match(it.name) }.forEach { f ->
                val video = f.extension == "mp4"
                BinRow(if (video) "film" else "image", Color(0xFF8FB3D9), f.name.substringAfter('_'), if (video) "Video · tap to add" else "Image · tap to add", false) {
                    if (video) addVideoLayer(st, f.absolutePath) else addImageLayer(st, f.absolutePath)
                }
            }
            folder("fonts", "Fonts", fonts.size)
            if ("fonts" in openFolders) fonts.filter { match(it.name) }.forEach { f ->
                BinRow("font", Color(0xFFB39DDB), f.name.substringAfter('_'), "Font · tap to use", false) {
                    val l = st.selected
                    if (l != null && (l.type == LayerType.TEXT || l.type == LayerType.LYRICS)) st.edit { l.str["font"] = f.absolutePath } else st.note("Select a text or lyrics layer first.")
                }
            }
            if (pr.songUri != null) BinRow("music", Color(0xFF81C784), pr.songName ?: "Song", "Audio", false) { st.rightSection = "audio" }
        }
        Row(Modifier.fillMaxWidth().background(ED_HEAD).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphButton("plus", size = 26.dp) { st.dialog = "projects" }
            Box {
                GlyphButton("folder", size = 26.dp) { importOpen = true }
                DropdownMenu(importOpen, { importOpen = false }, Modifier.background(Color(0xFF2E2E2E))) {
                    listOf("Song…" to pk.song, "Image…" to pk.image, "Video…" to pk.video, "Frame sequence…" to pk.sequence, "Font…" to pk.font, "Lyrics (.lrc)…" to pk.lrc)
                        .forEach { (label, go) -> DropdownMenuItem(text = { Text("Import $label", color = ED_TEXT, fontSize = 13.sp) }, onClick = { importOpen = false; go() }, modifier = Modifier.height(36.dp)) }
                }
            }
            GlyphButton("comp", size = 26.dp) { st.dialog = "comp" }
            Text("  ${pr.fps} fps", color = ED_SUB, fontSize = 10.sp)
        }
    }
}

@Composable
private fun BinRow(glyph: String, tint: Color, name: String, type: String, selected: Boolean, indent: Int = 1, twirl: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(26.dp).background(if (selected) ED_SELECT else Color.Transparent).clickable(onClick = onClick).padding(start = (6 + indent * 14).dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (twirl != null) Glyph(twirl, 8.dp, ED_SUB) else Spacer(Modifier.width(8.dp))
        Spacer(Modifier.width(4.dp))
        Glyph(glyph, 13.dp, tint)
        Text("  $name", color = ED_TEXT, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
        Text(type, color = ED_SUB, fontSize = 10.sp, maxLines = 1, modifier = Modifier.width(76.dp))
    }
}

@Composable
private fun SearchField(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    Box(modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1A1A1A)).padding(horizontal = 10.dp, vertical = 5.dp)) {
        if (value.isEmpty()) Text("⌕ $hint", color = ED_SUB, fontSize = 11.sp)
        BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(color = ED_TEXT, fontSize = 11.sp), cursorBrush = SolidColor(ED_ACCENT), modifier = Modifier.fillMaxWidth())
    }
}

// ------------------------------------------------------------------ centre: composition viewer

@Composable
private fun ViewerPanel(st: EditorState, modifier: Modifier) {
    st.version.intValue
    Column(modifier.background(ED_PANEL)) {
        PanelBar {
            PanelTab("Composition  ${st.project.name}  ≡", true) {}
            Spacer(Modifier.weight(1f))
            Text(if (st.soloId != 0) "SOLO: ${st.project.layer(st.soloId)?.name ?: ""}  " else "", color = Color(0xFFFFC107), fontSize = 11.sp)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { StageView(st) }
        Row(Modifier.fillMaxWidth().height(32.dp).background(ED_HEAD).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DropChoice(if (st.viewZoom == 0f) "Fit" else "${(st.viewZoom * 100).roundToInt()} %",
                listOf("fit" to "Fit", "0.25" to "25 %", "0.5" to "50 %", "1" to "100 %", "2" to "200 %")) { v -> if (v == "fit") fitView(st) else { st.viewZoom = v.toFloat(); st.viewPanX = 0f; st.viewPanY = 0f } }
            DropChoice(when (st.previewQuality) { 1f -> "(Full)"; 0.5f -> "(Half)"; else -> "(Third)" },
                listOf("1" to "Full", "0.5" to "Half", "0.33" to "Third")) { st.previewQuality = it.toFloat() }
            GlyphButton("safe", st.showSafeArea, 26.dp) { st.showSafeArea = !st.showSafeArea }
            Text(st.longTimecode(), color = ED_ACCENT, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
            Text("${st.renderMs.roundToInt()} ms", color = ED_SUB, fontSize = 11.sp)
        }
    }
}

/** The frame (fixed project size) in the viewer; gestures depend on the active tool. */
@Composable
private fun StageView(st: EditorState) {
    val outlinePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = 0xFF2D8CEB.toInt() } }
    val handlePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2D8CEB.toInt() } }
    val bmpPaint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    var guideX by remember { mutableStateOf<Float?>(null) }
    var guideY by remember { mutableStateOf<Float?>(null) }
    var stroke by remember { mutableStateOf<ArrayList<Float>?>(null) }
    var viewScale by remember { mutableFloatStateOf(1f) }
    var viewOx by remember { mutableFloatStateOf(0f) }
    var viewOy by remember { mutableFloatStateOf(0f) }
    var fitScale by remember { mutableFloatStateOf(1f) }
    fun toProject(o: Offset) = Offset((o.x - viewOx) / viewScale, (o.y - viewOy) / viewScale)
    fun zoomView(factor: Float, pan: Offset) {
        val cur = if (st.viewZoom == 0f) fitScale else st.viewZoom
        st.viewZoom = (cur * factor).coerceIn(0.05f, 8f)
        st.viewPanX += pan.x; st.viewPanY += pan.y
    }

    val gestures = when (st.tool) {
        "pen" -> Modifier.pointerInput("pen") {
            detectDragGestures(
                onDragStart = { o -> val p = toProject(o); stroke = arrayListOf(p.x, p.y) },
                onDrag = { change, _ -> change.consume(); val p = toProject(change.position); stroke?.let { it.add(p.x); it.add(p.y) }; st.version.intValue++ },
                onDragEnd = {
                    val pts = stroke
                    if (pts != null && pts.size >= 4) {
                        // Strokes go into the selected Drawing layer (a new one is made if needed), in its own space.
                        val l = st.selected?.takeIf { it.type == LayerType.DRAWING } ?: run { LayerPresets.add(st, "drawing"); st.selected }
                        if (l != null) {
                            val m = Matrix(); val inv = Matrix()
                            st.renderer.layerMatrix(st.project, l, st.shownFrame.toDouble(), st.audio, m); m.invert(inv)
                            val arr = pts.toFloatArray(); inv.mapPoints(arr)
                            val enc = Drawing.encode(st.brushWidth, l.color, arr.toList())
                            st.edit { l.str["strokes"] = (l.s("strokes") + "\n" + enc).trim() }
                        }
                    }
                    stroke = null
                }
            )
        }
        "hand" -> Modifier.pointerInput("hand") { detectTransformGestures { _, pan, zoom, _ -> zoomView(zoom, pan) } }
        "zoom" -> Modifier.pointerInput("zoom") { detectTapGestures(onDoubleTap = { fitView(st) }, onTap = { zoomView(1.6f, Offset.Zero) }) }
        "text", "shape" -> Modifier.pointerInput(st.tool, st.shapeKind) {
            detectTapGestures { o ->
                val p = toProject(o)
                LayerPresets.add(st, if (st.tool == "text") "text" else st.shapeKind, p.x, p.y)
                st.tool = "select"
            }
        }
        else -> Modifier
            .pointerInput("tap") {
                detectTapGestures(onTap = { o ->
                    val p = toProject(o)
                    val hit = st.renderer.hit(st.project, st.shownFrame.toDouble(), st.audio, p.x, p.y)
                    st.selectedId = hit?.id ?: 0
                    st.version.intValue++
                })
            }
            .pointerInput("transform") {
                detectTransformGestures { _, pan, zoom, rotation ->
                    val l = st.selected
                    if (l == null || l.locked) { zoomView(zoom, pan); return@detectTransformGestures }
                    val f = st.shownFrame
                    val pr = st.project
                    st.edit {
                        var x = l.p("x", pr.width / 2f).at(f.toDouble()) + pan.x / viewScale
                        var y = l.p("y", pr.height / 2f).at(f.toDouble()) + pan.y / viewScale
                        // Snap engine > Guides: frame centre/edges and other layers' centres.
                        val tol = 10f / viewScale
                        val xs = listOf(pr.width / 2f, 0f, pr.width.toFloat()) + pr.layers.filter { it !== l }.map { it.p("x", pr.width / 2f).at(f.toDouble()) }
                        val ys = listOf(pr.height / 2f, 0f, pr.height.toFloat()) + pr.layers.filter { it !== l }.map { it.p("y", pr.height / 2f).at(f.toDouble()) }
                        guideX = if (st.snapBeats) xs.firstOrNull { abs(it - x) < tol }?.also { x = it } else null
                        guideY = if (st.snapBeats) ys.firstOrNull { abs(it - y) < tol }?.also { y = it } else null
                        l.p("x", pr.width / 2f).set(f, x); l.p("y", pr.height / 2f).set(f, y)
                        if (zoom != 1f) { val s = l.p("scale", 1f); s.set(f, (s.at(f.toDouble()) * zoom).coerceIn(0.02f, 50f)) }
                        if (rotation != 0f) { val r = l.p("rotation"); var nr = r.at(f.toDouble()) + rotation; val snapped = (nr / 15f).roundToInt() * 15f; if (abs(snapped - nr) < 2f) nr = snapped; r.set(f, nr) }
                    }
                }
            }
            .pointerInput("guides-off") { detectTapGestures(onPress = { tryAwaitRelease(); guideX = null; guideY = null }) }
    }

    Canvas(Modifier.fillMaxSize().clipToBounds().background(Color(0xFF1F1F1F)).then(gestures)) {
        st.version.intValue; st.shownFrame
        val pr = st.project
        fitScale = minOf(size.width / pr.width, size.height / pr.height) * 0.94f
        val s = if (st.viewZoom == 0f) fitScale else st.viewZoom
        val ox = (size.width - pr.width * s) / 2f + st.viewPanX; val oy = (size.height - pr.height * s) / 2f + st.viewPanY
        viewScale = s; viewOx = ox; viewOy = oy
        val bmp = st.renderPreview()
        drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            nc.drawBitmap(bmp, null, RectF(ox, oy, ox + pr.width * s, oy + pr.height * s), bmpPaint)
            val sel = st.selected
            if (sel != null && !st.playing) {
                st.renderer.outline(pr, sel, st.shownFrame.toDouble(), st.audio)?.let { pts ->
                    for (i in pts.indices step 2) { pts[i] = ox + pts[i] * s; pts[i + 1] = oy + pts[i + 1] * s }
                    for (i in 0 until 4) {
                        val j = (i + 1) % 4
                        nc.drawLine(pts[i * 2], pts[i * 2 + 1], pts[j * 2], pts[j * 2 + 1], outlinePaint)
                        nc.drawRect(pts[i * 2] - 5f, pts[i * 2 + 1] - 5f, pts[i * 2] + 5f, pts[i * 2 + 1] + 5f, handlePaint)
                    }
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

// ------------------------------------------------------------------ right: Preview, Properties, sections

@Composable
private fun RightColumn(vm: VisualizerViewModel, st: EditorState, pk: EditorPickers, modifier: Modifier) {
    st.version.intValue; st.shownFrame
    Column(modifier.background(ED_PANEL)) {
        PanelBar { PanelTab("Preview ≡", true) {} }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            GlyphButton("first", size = 30.dp) { vm.editorSeek(0.0) }
            GlyphButton("prev", size = 30.dp) { vm.editorSeek(st.shownFrame - 1.0) }
            GlyphButton(if (st.playing) "pause" else "play", size = 34.dp) { vm.editorTogglePlay() }
            GlyphButton("next", size = 30.dp) { vm.editorSeek(st.shownFrame + 1.0) }
            GlyphButton("last", size = 30.dp) { vm.editorSeek(st.project.durationFrames - 1.0) }
        }
        PanelBar { PanelTab("Properties ≡", true) {} }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            LayerPanel(st, pk, withEffects = false)
            Spacer(Modifier.height(24.dp))
        }
        listOf("align" to "Align", "audio" to "Audio", "effects" to "Effects & Presets", "lyrics" to "Lyrics").forEach { (id, label) ->
            SectionBar(label, st.rightSection == id) { st.rightSection = if (st.rightSection == id) null else id }
            if (st.rightSection == id) Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                when (id) {
                    "align" -> AlignSection(st)
                    "audio" -> SongSection(vm, st, pk)
                    "effects" -> AddPanel(st, pk)
                    else -> LyricsPanel(vm, st, pk)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ------------------------------------------------------------------ bottom: timeline

private val LEFT_W = 360.dp

/**
 * Timeline: header (timecode, search, snapping, marker), ruler (seconds:frames, beats, sections, markers, playhead;
 * drag to scrub), one row per layer (front on top) with switches and parent, twirl-down property rows with keyframes.
 */
@Composable
private fun TimelinePanel(vm: VisualizerViewModel, st: EditorState, modifier: Modifier) {
    st.version.intValue
    var zoom by remember { mutableFloatStateOf(1f) }
    var scroll by remember { mutableFloatStateOf(0f) }
    val pr = st.project
    Column(modifier.background(ED_PANEL)) {
        PanelBar {
            PanelTab("■ ${pr.name} ≡", st.bottomTab == "comp") { st.bottomTab = "comp" }
            PanelTab("Render Queue", st.bottomTab == "render") { st.bottomTab = "render" }
        }
        if (st.bottomTab == "render") {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(10.dp)) { ExportPanel(vm, st) }
        } else {
            val visibleFrames = pr.durationFrames / zoom.toDouble()
            val first = scroll * (pr.durationFrames - visibleFrames)
            val xOf: (Double, Float) -> Float = { f, w -> ((f - first) / visibleFrames * w).toFloat() }
            val fOf: (Float, Float) -> Double = { x, w -> first + x / w * visibleFrames }

            Row(Modifier.fillMaxWidth().height(46.dp)) {
                Row(Modifier.width(LEFT_W).fillMaxHeight().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(120.dp)) {
                        Text(st.longTimecode(), color = ED_ACCENT, fontSize = 17.sp)
                        Text("%05d (%d fps)".format(st.shownFrame, pr.fps), color = ED_SUB, fontSize = 10.sp)
                    }
                    SearchField(st.layerSearch, "Search", Modifier.weight(1f)) { st.layerSearch = it }
                    GlyphButton("snap", st.snapBeats, 28.dp) { st.snapBeats = !st.snapBeats }
                    GlyphButton("marker", false, 28.dp) { st.edit { it.markers.add(st.shownFrame); it.markers.sort() } }
                }
                Ruler(st, Modifier.weight(1f).fillMaxHeight(), zoom, scroll, visibleFrames, xOf, fOf)
            }
            Row(Modifier.fillMaxWidth().height(22.dp).background(ED_HEAD), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(LEFT_W).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph("eye", 11.dp, ED_SUB); Spacer(Modifier.width(11.dp)); Glyph("solo", 11.dp, ED_SUB); Spacer(Modifier.width(11.dp)); Glyph("lock", 11.dp, ED_SUB)
                    Text("    #   Layer Name", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.weight(1f))
                    Text("fx   ♪", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.width(44.dp))
                    Text("Parent & Link", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.width(92.dp))
                }
                st.beatMap?.let { Text("  %.1f BPM · %d beats".format(it.bpm, st.beatFrames.size), color = ED_SUB, fontSize = 10.sp) }
                    ?: Text("  Import a song (File menu) to see beats", color = ED_SUB, fontSize = 10.sp)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                val layers = pr.layers.asReversed().filter { st.layerSearch.isBlank() || it.name.contains(st.layerSearch, true) }
                layers.forEachIndexed { i, l ->
                    LayerRow(st, l, pr.layers.size - pr.layers.indexOf(l), i % 2 == 1, xOf, fOf, visibleFrames)
                    if (l.id in st.expanded) PropertyRows(vm, st, l, xOf, fOf)
                }
                if (layers.isEmpty()) Text("No layers yet: use the Layer menu, the tool bar (text, shapes, pen) or Effects & Presets.", color = ED_SUB, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
            }
            Row(Modifier.fillMaxWidth().height(28.dp).background(ED_HEAD).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Frame Render Time  ${st.renderMs.roundToInt()}ms", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.width(LEFT_W - 8.dp))
                Text("Zoom", color = ED_SUB, fontSize = 10.sp)
                Slider(zoom, { zoom = it }, Modifier.width(160.dp).height(24.dp), valueRange = 1f..60f, colors = edSlider())
                Text("  Scroll", color = ED_SUB, fontSize = 10.sp)
                Slider(scroll, { scroll = it }, Modifier.weight(1f).height(24.dp), colors = edSlider())
            }
        }
    }
}

private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFAAAAAA.toInt(); textSize = 22f }

@Composable
private fun Ruler(st: EditorState, modifier: Modifier, zoom: Float, scroll: Float, visibleFrames: Double,
                  xOf: (Double, Float) -> Float, fOf: (Float, Float) -> Double) {
    val pr = st.project
    Canvas(modifier
        .pointerInput(zoom, scroll) { detectTapGestures { o -> st.seekFromUi(st.snap(fOf(o.x, size.width.toFloat()))) } }
        .pointerInput(zoom, scroll, "drag") { detectDragGestures { change, _ -> change.consume(); st.seekFromUi(st.snap(fOf(change.position.x, size.width.toFloat()))) } }) {
        st.shownFrame; st.version.intValue
        drawRect(Color(0xFF1E1E1E))
        val w = size.width
        val ppf = w / visibleFrames.toFloat() // pixels per frame
        val fps = pr.fps
        val steps = listOf(1, 2, 5, 10, fps / 2, fps, fps * 2, fps * 5, fps * 10, fps * 30, fps * 60).filter { it > 0 }.distinct().sorted()
        val step = steps.firstOrNull { it * ppf >= 70f } ?: steps.last()
        val minor = steps.lastOrNull { it < step && step % it == 0 && it * ppf >= 8f } ?: step
        var f = ((fOf(0f, w) / minor).toInt()).coerceAtLeast(0) * minor
        val last = fOf(w, w)
        while (f <= last) {
            val x = xOf(f.toDouble(), w)
            if (f % step == 0) {
                drawLine(Color(0xFF777777), Offset(x, size.height * 0.55f), Offset(x, size.height), 1f)
                drawIntoCanvas { it.nativeCanvas.drawText("%02d:%02df".format(f / fps, f % fps), x + 3f, size.height * 0.45f, rulerText) }
            } else drawLine(Color(0xFF4A4A4A), Offset(x, size.height * 0.8f), Offset(x, size.height), 1f)
            f += minor
        }
        st.beatFrames.forEach { b -> val x = xOf(b.toDouble(), w); if (x in 0f..w) drawLine(Color(0x994FC3F7), Offset(x, size.height * 0.62f), Offset(x, size.height), 1.5f) }
        st.sectionFrames.forEach { b -> val x = xOf(b.toDouble(), w); if (x in 0f..w) drawLine(Color(0xFFFFA726), Offset(x, 0f), Offset(x, size.height), 2.5f) }
        pr.markers.forEach { b -> val x = xOf(b.toDouble(), w); if (x in 0f..w) drawRect(Color(0xFF66BB6A), Offset(x - 4f, 2f), Size(8f, 10f)) }
        val px = xOf(st.shownFrame.toDouble(), w)
        drawRect(ED_ACCENT, Offset(px - 6f, 0f), Size(12f, 12f))
        drawLine(ED_ACCENT, Offset(px, 0f), Offset(px, size.height), 2f)
    }
}

private fun typeColor(t: LayerType) = when (t) {
    LayerType.TEXT, LayerType.LYRICS -> Color(0xFFB39DDB); LayerType.GENERATOR -> Color(0xFF4DB6AC); LayerType.ADJUST -> Color(0xFFE57373)
    LayerType.IMAGE, LayerType.VIDEO, LayerType.SEQUENCE -> Color(0xFF7FA7D9); LayerType.CUTS -> Color(0xFFFFB74D); LayerType.DRAWING -> Color(0xFFE0E0E0)
    else -> Color(0xFFC9A77A)
}

@Composable
private fun LayerRow(st: EditorState, l: Layer, number: Int, odd: Boolean, xOf: (Double, Float) -> Float, fOf: (Float, Float) -> Double, visibleFrames: Double) {
    val selected = st.selectedId == l.id
    val pr = st.project
    val depth = run { var d = 0; var p = l.parent; while (p != 0 && d < 5) { d++; p = pr.layer(p)?.parent ?: 0 }; d }
    Row(Modifier.fillMaxWidth().height(28.dp).background(if (selected) ED_SELECT else if (odd) ED_ROW else ED_PANEL), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(LEFT_W).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clickable { st.edit { l.visible = !l.visible } }, contentAlignment = Alignment.Center) { Glyph(if (l.visible) "eye" else "eyeOff", 13.dp, ED_TEXT) }
            Box(Modifier.size(22.dp).clickable { st.soloId = if (st.soloId == l.id) 0 else l.id; st.version.intValue++ }, contentAlignment = Alignment.Center) {
                Glyph("solo", 11.dp, if (st.soloId == l.id) Color(0xFFFFC107) else Color(0xFF555555)) }
            Box(Modifier.size(22.dp).clickable { st.edit { l.locked = !l.locked } }, contentAlignment = Alignment.Center) { Glyph(if (l.locked) "lock" else "unlock", 11.dp, ED_TEXT) }
            Box(Modifier.size(width = 8.dp, height = 14.dp).background(typeColor(l.type)))
            Text(" $number", color = ED_SUB, fontSize = 10.sp, modifier = Modifier.width(24.dp))
            Box(Modifier.size(width = (16 + depth * 10).dp, height = 22.dp).clickable { st.toggleExpanded(l.id) }, contentAlignment = Alignment.CenterEnd) {
                Glyph(if (l.id in st.expanded) "twirlOpen" else "twirl", 9.dp, ED_SUB)
            }
            Text(" " + l.name, color = if (l.visible) ED_TEXT else ED_SUB, fontSize = 11.sp, maxLines = 1,
                modifier = Modifier.weight(1f).clickable { st.selectedId = l.id; st.version.intValue++ }.padding(vertical = 6.dp))
            Box(Modifier.width(22.dp)) { if (l.effects.isNotEmpty()) Glyph("fx", 12.dp, ED_ACCENT) }
            Box(Modifier.width(22.dp)) { if (l.musicAmount > 0f) Glyph("music", 12.dp, Color(0xFF81C784)) }
            val parents = listOf("0" to "None") + pr.layers.filter { it !== l && it.parent != l.id && (it.type == LayerType.GROUP || it.type == LayerType.CUTS || it.type == LayerType.SHAPE || it.type == LayerType.TEXT) }
                .map { it.id.toString() to it.name }
            Box(Modifier.padding(end = 4.dp)) {
                DropChoice(pr.layer(l.parent)?.name ?: "None", parents, 88.dp) { v -> st.edit { l.parent = v.toInt() } }
            }
        }
        // time bar: drag the middle to move, the ends to trim; tap to select and seek
        var mode by remember { mutableIntStateOf(0) }
        var acc by remember { mutableFloatStateOf(0f) }
        Canvas(Modifier.weight(1f).fillMaxHeight()
            .pointerInput(l.id, visibleFrames) {
                detectTapGestures { o -> st.selectedId = l.id; st.seekFromUi(st.snap(fOf(o.x, size.width.toFloat()))) }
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
                        if (l.locked) return@detectDragGestures
                        acc += amount.x
                        val df = (acc / size.width * visibleFrames).roundToInt()
                        if (df != 0) {
                            acc -= (df * size.width / visibleFrames).toFloat()
                            st.edit {
                                when (mode) {
                                    1 -> l.startFrame = (l.startFrame + df).coerceIn(0, l.endFrame - 1)
                                    2 -> l.endFrame = (l.endFrame + df).coerceIn(l.startFrame + 1, st.project.durationFrames)
                                    else -> { val d = df.coerceIn(-l.startFrame, st.project.durationFrames - l.endFrame); l.startFrame += d; l.endFrame += d
                                        l.props.values.forEach { pr -> pr.keys.replaceAll { k -> k.copy(frame = k.frame + d) } }
                                        l.effects.forEach { e -> e.amount.keys.replaceAll { k -> k.copy(frame = k.frame + d) } } }
                                }
                            }
                        }
                    }
                )
            }) {
            st.version.intValue; st.shownFrame
            val w = size.width
            val x0 = xOf(l.startFrame.toDouble(), w).coerceAtLeast(0f); val x1 = xOf(l.endFrame.toDouble(), w).coerceAtMost(w)
            val col = typeColor(l.type)
            if (x1 > x0) {
                drawRect(col.copy(alpha = if (l.visible) 0.55f else 0.2f), Offset(x0, 5f), Size(x1 - x0, size.height - 10f))
                drawRect(col, Offset(x0, 5f), Size(4f, size.height - 10f)); drawRect(col, Offset(x1 - 4f, 5f), Size(4f, size.height - 10f))
            }
            if (selected) drawRect(Color.White, Offset(x0, 5f), Size((x1 - x0).coerceAtLeast(1f), size.height - 10f), style = Stroke(1.5f))
            if (l.id !in st.expanded) for (k in allKeys(l)) {
                val x = xOf(k.toDouble(), w); if (x < 0 || x > w) continue
                diamond(x, size.height / 2, 6f, ED_KEY)
            }
            val px = xOf(st.shownFrame.toDouble(), w)
            drawLine(ED_ACCENT, Offset(px, 0f), Offset(px, size.height), 1.5f)
        }
    }
}

private fun DrawScope.diamond(x: Float, cy: Float, r: Float, c: Color, outline: Boolean = false) {
    val path = androidx.compose.ui.graphics.Path().apply { moveTo(x, cy - r); lineTo(x + r, cy); lineTo(x, cy + r); lineTo(x - r, cy); close() }
    if (outline) drawPath(path, c, style = Stroke(2f)) else drawPath(path, c)
}

/** Twirled-open layer: Transform rows, then any other animatable property and effect amounts, each with keyframes. */
@Composable
private fun PropertyRows(vm: VisualizerViewModel, st: EditorState, l: Layer, xOf: (Double, Float) -> Float, fOf: (Float, Float) -> Double) {
    val rows = ArrayList<Pair<String, AnimProp>>()
    TRANSFORM.forEach { (k, label, d) -> rows.add(label to l.p(k, d(st))) }
    l.props.forEach { (k, p) -> if (TRANSFORM.none { it.first == k }) rows.add(prettify(k) to p) }
    l.effects.forEach { e -> rows.add(Fx.label(e.kind) to e.amount) }
    GroupLabel("Transform")
    rows.forEachIndexed { i, (label, p) ->
        if (i == TRANSFORM.size) GroupLabel("Contents & effects")
        KeyRow(vm, st, l, label, p, xOf, fOf)
    }
}

@Composable private fun GroupLabel(t: String) =
    Text(t, color = ED_SUB, fontSize = 10.sp, modifier = Modifier.fillMaxWidth().background(Color(0xFF202020)).padding(start = 70.dp, top = 3.dp, bottom = 3.dp))

private fun prettify(k: String) = k.replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }

/** One property in the timeline: stopwatch, name, ◂ ◆ ▸ key navigation, drag-to-change value; its keys on the right (drag to move). */
@Composable
private fun KeyRow(vm: VisualizerViewModel, st: EditorState, l: Layer, label: String, p: AnimProp, xOf: (Double, Float) -> Float, fOf: (Float, Float) -> Double) {
    val f = st.shownFrame
    val v = p.at(f.toDouble())
    val step = when { label.startsWith("Position") -> 1f; label == "Rotation" -> 0.5f; label == "Depth" -> 5f; abs(v) >= 10f -> 1f; else -> 0.01f }
    var dragIndex by remember { mutableIntStateOf(-1) }
    Row(Modifier.fillMaxWidth().height(26.dp).background(Color(0xFF1F1F1F)), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(LEFT_W).padding(start = 64.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clickable {
                // Stopwatch: start animating (key at playhead) or stop (keep the current value, remove keys).
                st.edit { if (p.animated) { p.value = v; p.keys.clear() } else p.toggleKey(f, v) }
            }, contentAlignment = Alignment.Center) { Glyph("stopwatch", 12.dp, if (p.animated) ED_ACCENT else ED_SUB) }
            Text(label, color = ED_TEXT, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
            if (p.animated) {
                Text("◂", color = ED_SUB, fontSize = 13.sp, modifier = Modifier.clickable { p.keys.lastOrNull { it.frame < f }?.let { vm.editorSeek(it.frame.toDouble()) } }.padding(horizontal = 4.dp))
                Box(Modifier.size(20.dp).clickable { st.edit { p.toggleKey(f, v) } }, contentAlignment = Alignment.Center) {
                    Glyph(if (p.keyAt(f) != null) "diamond" else "diamondOutline", 10.dp, ED_KEY) }
                Text("▸", color = ED_SUB, fontSize = 13.sp, modifier = Modifier.clickable { p.keys.firstOrNull { it.frame > f }?.let { vm.editorSeek(it.frame.toDouble()) } }.padding(horizontal = 4.dp))
            }
            ScrubValue(v, step, width = 62.dp) { nv -> if (!l.locked) st.edit { p.set(f, nv) } }
        }
        Canvas(Modifier.weight(1f).fillMaxHeight()
            .pointerInput(p, "tap") {
                detectTapGestures { o ->
                    val w = size.width.toFloat()
                    val near = p.keys.minByOrNull { abs(xOf(it.frame.toDouble(), w) - o.x) }?.takeIf { abs(xOf(it.frame.toDouble(), w) - o.x) < 24f }
                    st.selectedId = l.id
                    st.seekFromUi(near?.frame ?: st.snap(fOf(o.x, w)))
                }
            }
            .pointerInput(p, "drag") {
                detectDragGestures(
                    onDragStart = { o ->
                        val w = size.width.toFloat()
                        dragIndex = p.keys.indices.minByOrNull { abs(xOf(p.keys[it].frame.toDouble(), w) - o.x) }
                            ?.takeIf { abs(xOf(p.keys[it].frame.toDouble(), w) - o.x) < 28f } ?: -1
                    },
                    onDragEnd = { dragIndex = -1 },
                    onDrag = { change, _ ->
                        change.consume()
                        val w = size.width.toFloat()
                        if (dragIndex < 0) { st.seekFromUi(st.snap(fOf(change.position.x, w))); return@detectDragGestures }
                        if (l.locked) return@detectDragGestures
                        val nf = st.snap(fOf(change.position.x, w)).coerceIn(0, st.project.durationFrames - 1)
                        val k = p.keys.getOrNull(dragIndex) ?: return@detectDragGestures
                        if (nf != k.frame && p.keys.none { it.frame == nf }) st.edit {
                            val moved = k.copy(frame = nf)
                            p.keys[dragIndex] = moved
                            p.keys.sortBy { it.frame }
                            dragIndex = p.keys.indexOf(moved)
                        }
                    }
                )
            }) {
            st.version.intValue; st.shownFrame
            val w = size.width
            for (k in p.keys) {
                val x = xOf(k.frame.toDouble(), w); if (x < -10 || x > w + 10) continue
                diamond(x, size.height / 2, 6.5f, if (k.frame == f) ED_ACCENT else ED_KEY, outline = k.ease == KeyEase.HOLD)
            }
            val px = xOf(f.toDouble(), w)
            drawLine(ED_ACCENT, Offset(px, 0f), Offset(px, size.height), 1.5f)
        }
    }
}
