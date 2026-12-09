package com.example.musicvisualizer

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.musicvisualizer.editor.AnimProp
import com.example.musicvisualizer.editor.EditorState
import com.example.musicvisualizer.editor.Fx
import com.example.musicvisualizer.editor.Generator
import com.example.musicvisualizer.editor.KeyEase
import com.example.musicvisualizer.editor.Layer
import com.example.musicvisualizer.editor.LayerEffect
import com.example.musicvisualizer.editor.LayerType
import com.example.musicvisualizer.editor.Lyrics
import com.example.musicvisualizer.editor.MusicSource
import com.example.musicvisualizer.editor.MusicTarget
import com.example.musicvisualizer.editor.ProjectExport
import com.example.musicvisualizer.editor.ProjectStore
import com.example.musicvisualizer.editor.Templates
import com.example.musicvisualizer.editor.TextPresets
import kotlin.math.roundToInt

/** File pickers the editor uses; each knows what to do with the picked file. */
class EditorPickers(
    val song: () -> Unit, val image: () -> Unit, val video: () -> Unit, val font: () -> Unit,
    val sequence: () -> Unit, val album: () -> Unit, val lrc: () -> Unit,
)

@Composable
fun rememberEditorPickers(vm: VisualizerViewModel): EditorPickers {
    val st = vm.editor
    val context = LocalContext.current
    fun persist(uri: Uri) { try { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {} }
    val song = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) { persist(uri); vm.editorSetSong(uri) } }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ProjectStore.importFile(context, uri, "media", "img")?.let { path ->
            addImageLayer(st, path)
        }
    }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            st.note("Copying the video into the app…")
            Thread {
                val path = ProjectStore.importFile(context, uri, "media", "mp4")
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (path == null) st.note("Couldn't read that video.") else addVideoLayer(st, path)
                }
            }.start()
        }
    }
    val font = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ProjectStore.importFile(context, uri, "fonts", "ttf")?.let { path ->
            st.selected?.let { l -> st.edit { l.str["font"] = path } }
            st.note("Font imported.")
        }
    }
    val seq = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val paths = uris.sortedBy { it.lastPathSegment ?: "" }.mapNotNull { ProjectStore.importFile(context, it, "media", "png") }
            st.addLayer(LayerType.SEQUENCE, "Frame sequence") { str["files"] = paths.joinToString("\n"); p("w").value = st.project.width * 0.5f; p("h").value = st.project.height * 0.5f }
        }
    }
    val album = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) try {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }?.let { st.palette = Templates.palette(it) }
        } catch (_: Throwable) {}
    }
    val lrc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) try {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
            st.edit { Lyrics.importLrc(it, text) }
            st.note("Lyrics imported with their timing (${st.project.lyricWords.size} words).")
        } catch (_: Throwable) { st.note("Couldn't read that .lrc file.") }
    }
    return remember {
        EditorPickers(
            { song.launch(arrayOf("audio/*")) }, { image.launch(arrayOf("image/*")) }, { video.launch(arrayOf("video/*")) },
            { font.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")) },
            { seq.launch(arrayOf("image/*")) }, { album.launch(arrayOf("image/*")) }, { lrc.launch(arrayOf("*/*")) },
        )
    }
}

// ------------------------------------------------------------------ small building blocks

@Composable internal fun Header(t: String) = Text(t, color = ED_TEXT, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
@Composable internal fun Sub(t: String) = Text(t, color = ED_SUB, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))

/** Adds an image file (already in app storage) as a layer sized to 60% of the frame. Also used by the Project panel. */
internal fun addImageLayer(st: EditorState, path: String) {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
    val sc = minOf(st.project.width * 0.6f / o.outWidth.coerceAtLeast(1), st.project.height * 0.6f / o.outHeight.coerceAtLeast(1))
    st.addLayer(LayerType.IMAGE, "Image") { str["path"] = path; p("w").value = o.outWidth * sc; p("h").value = o.outHeight * sc }
}

/** Adds a video file (already in app storage) as a layer sized to 60% of the frame. */
internal fun addVideoLayer(st: EditorState, path: String) {
    val sz = st.renderer.media().video.size(path) ?: (1280 to 720)
    val sc = minOf(st.project.width * 0.6f / sz.first, st.project.height * 0.6f / sz.second)
    st.addLayer(LayerType.VIDEO, "Video clip") { str["path"] = path; p("w").value = sz.first * sc; p("h").value = sz.second * sc }
    st.note("Video added. Preview shows it at lower quality; export uses every frame at full size.")
}

/** Adds effect [k] to [l] with a sensible starting amount. */
internal fun addEffect(st: EditorState, l: Layer, k: String) {
    st.edit { l.effects.add(LayerEffect(k, AnimProp(when (k) { Fx.BLUR -> 12f; Fx.RGB -> 8f; else -> 1f }), if (k == Fx.TINT) 0xFFE61E2D.toInt() else if (k == Fx.FLASH) -1 else 0)) }
}

@Composable
internal fun Chips(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (id, label) ->
            Box(Modifier.clip(RoundedCornerShape(3.dp)).background(if (id == selected) ED_ACCENT else Color(0xFF333333))
                .clickable { onPick(id) }.padding(horizontal = 9.dp, vertical = 5.dp)) { Text(label, color = Color.White, fontSize = 11.sp) }
        }
    }
}

@Composable
internal fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(if (on) ED_ACCENT else Color(0xFF1E1E1E)).border(1.dp, Color(0xFF4A4A4A), RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center) { if (on) Text("✓", color = Color.White, fontSize = 11.sp) }
        Text("  $label", color = ED_TEXT, fontSize = 12.sp)
    }
}

private val SWATCHES = listOf(0xFFFFFFFF, 0xFF000000, 0xFFE61E2D, 0xFF0A1646, 0xFF2448BE, 0xFF7896FF, 0xFFF7B8D0, 0xFFFFD9A8, 0xFFBDEBD9,
    0xFF19B5B0, 0xFFFFEB3B, 0xFF6E9B5A, 0xFF46405F, 0xFFF4F8F2, 0xFF1E3A5A, 0xFFB9A8FF).map { it.toInt() }

@Composable
internal fun ColorRow(label: String, current: Int, extra: List<Int>, onPick: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = ED_SUB, fontSize = 11.sp, modifier = Modifier.width(64.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (extra + SWATCHES).forEach { c ->
                Box(Modifier.size(22.dp).clip(CircleShape).background(Color(c))
                    .border(if ((c or 0xFF000000.toInt()) == (current or 0xFF000000.toInt())) 2.dp else 1.dp, if ((c or 0xFF000000.toInt()) == (current or 0xFF000000.toInt())) Color.White else Color(0x44FFFFFF), CircleShape)
                    .clickable { onPick((c and 0x00FFFFFF) or (current and 0xFF000000.toInt()).let { a -> if (a == 0) 0xFF000000.toInt() else a }) })
            }
        }
    }
}

/**
 * One animatable property: slider, fine ± buttons, value, and the keyframe button (◆ key here, ◇ animated, · not
 * animated). Changing an animated property sets a key at the playhead automatically.
 */
@Composable
internal fun PropRow(st: EditorState, l: Layer, key: String, label: String, def: Float, min: Float, max: Float, step: Float = (max - min) / 100f) =
    AnimRow(st, l.p(key, def), label, min, max, step)

/** Slider, ± buttons, keyframe toggle and easing for any animatable value (a layer's or the project's). */
@Composable
internal fun AnimRow(st: EditorState, prop: AnimProp, label: String, min: Float, max: Float, step: Float = (max - min) / 100f) {
    val f = st.shownFrame
    val v = prop.at(f.toDouble())
    val keyHere = prop.keyAt(f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).clickable { st.edit { prop.toggleKey(f, v) } }, contentAlignment = Alignment.Center) {
            Glyph(if (keyHere != null) "diamond" else if (prop.animated) "diamondOutline" else "stopwatch", 12.dp, if (prop.animated) ED_ACCENT else ED_SUB)
        }
        Text(label, color = ED_TEXT, fontSize = 11.sp, modifier = Modifier.width(78.dp))
        ScrubValue(v, step) { nv -> st.edit { prop.set(f, nv) } }
        Slider(v.coerceIn(min, max), { nv -> st.edit { prop.set(f, nv) } }, Modifier.weight(1f).height(26.dp), valueRange = min..max, colors = edSlider())
    }
    if (keyHere != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("      ease", color = ED_SUB, fontSize = 10.sp)
            Chips(KeyEase.entries.map { it.name to it.label }, keyHere.ease.name) { e ->
                st.edit { val i = prop.keys.indexOf(keyHere); if (i >= 0) prop.keys[i] = keyHere.copy(ease = KeyEase.valueOf(e)) }
            }
        }
    }
}

@Composable
internal fun edSlider() = androidx.compose.material3.SliderDefaults.colors(thumbColor = Color(0xFFDDDDDD), activeTrackColor = ED_ACCENT, inactiveTrackColor = Color(0xFF3A3A3A))

private fun fmt(v: Float) = if (kotlin.math.abs(v) >= 100) v.roundToInt().toString() else "%.2f".format(v)

@Composable
internal fun FrameStepper(st: EditorState, label: String, value: Int, set: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = ED_SUB, fontSize = 11.sp, modifier = Modifier.width(48.dp))
        EdButton("−1s") { st.edit { set(value - st.project.fps) } }
        EdButton("−1") { st.edit { set(value - 1) } }
        Text("${st.timecode(value)}", color = Color.White, fontSize = 11.sp)
        EdButton("+1") { st.edit { set(value + 1) } }
        EdButton("+1s") { st.edit { set(value + st.project.fps) } }
        EdButton("⇤ here") { st.edit { set(st.shownFrame) } }
    }
}

@Composable
internal fun TextBox(value: String, label: String, lines: Int = 1, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 11.sp) }, minLines = lines, maxLines = maxOf(lines, 8),
        textStyle = TextStyle(color = Color.White, fontSize = 13.sp))
}

// ------------------------------------------------------------------ panels

/**
 * Every "new layer" command in one place, used by the Layer menu, the tool bar (text/shape tools) and the
 * Effects & Presets panel. [x]/[y] = where on the frame (null = centre).
 */
internal object LayerPresets {
    val shapes = listOf("rect" to "Rectangle", "ellipse" to "Circle", "star" to "Star", "polygon" to "Polygon", "line" to "Line")
    val structure = listOf("text" to "Text", "lyrics" to "Lyrics (synced)", "drawing" to "Drawing (S Pen)", "group" to "Group (null)", "cuts" to "Cut list")
    val adjust = listOf("grade" to "Adjustment: color grade", "film" to "Adjustment: film finish", "invert" to "Invert flash", "flash" to "White flash")

    fun add(st: EditorState, id: String, x: Float? = null, y: Float? = null) {
        val pr = st.project
        fun Layer.at() { x?.let { p("x", pr.width / 2f).value = it }; y?.let { p("y", pr.height / 2f).value = it } }
        when (id) {
            "rect", "ellipse", "star", "polygon", "line" -> st.addLayer(LayerType.SHAPE, shapes.first { it.first == id }.second) {
                str["shape"] = id; color = 0xFFE61E2D.toInt(); if (id == "line") { p("stroke").value = 6f; p("h").value = 0f }; at() }
            "text" -> st.addLayer(LayerType.TEXT, "Text") { str["text"] = "TEXT"; str["in"] = "fadeUp"; at() }
            "lyrics" -> st.addLayer(LayerType.LYRICS, "Lyrics") { str["in"] = "fadeUp"; str["unit"] = "word"; p("size").value = 72f; p("y").value = pr.height * 0.8f; at() }
            "drawing" -> { st.addLayer(LayerType.DRAWING, "Drawing") { color = 0xFF111111.toInt(); p("x").value = 0f; p("y").value = 0f }; st.tool = "pen" }
            "group" -> st.addLayer(LayerType.GROUP, "Group") { at() }
            "cuts" -> { st.addLayer(LayerType.CUTS, "Cut list") { str["cutMode"] = "beats" }; st.note("Cut list added: set other layers' Parent to it; one shows at a time, switching on each cut.") }
            "grade" -> st.addLayer(LayerType.ADJUST, "Color grade") { effects.add(LayerEffect(Fx.GRADE, AnimProp(1f))) }
            "film" -> st.addLayer(LayerType.ADJUST, "Film finish") { effects.add(LayerEffect(Fx.FILM, AnimProp(1f))); color2 = 0xFFFF6040.toInt() }
            "invert" -> st.addLayer(LayerType.ADJUST, "Invert") { endFrame = startFrame + 3; effects.add(LayerEffect(Fx.INVERT, AnimProp(1f))) }
            "flash" -> st.addLayer(LayerType.ADJUST, "Flash") { endFrame = startFrame + 10; effects.add(LayerEffect(Fx.FLASH, AnimProp(1f), 0xFFFFFFFF.toInt()))
                p("opacity", 1f).also { o -> o.keys.add(com.example.musicvisualizer.editor.Keyframe(startFrame, 1f, KeyEase.OUT)); o.keys.add(com.example.musicvisualizer.editor.Keyframe(startFrame + 9, 0f)) } }
            else -> Generator.kinds.firstOrNull { it.first == id }?.let { (k, label) ->
                st.addLayer(LayerType.GENERATOR, label) { str["gen"] = k; if (k == "rays") { color = 0xFFE61E2D.toInt(); color2 = 0xFFFFE1E1.toInt() } } }
        }
    }
}

@Composable
internal fun AddPanel(st: EditorState, pk: EditorPickers) {
    Sub("New layers start at the playhead.")
    Header("Shapes")
    Chips(LayerPresets.shapes, "") { LayerPresets.add(st, it) }
    Header("Text and structure")
    Chips(LayerPresets.structure, "") { LayerPresets.add(st, it) }
    Header("Media")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EdButton("Image") { pk.image() }
        EdButton("Video clip") { pk.video() }
        EdButton("Frame sequence (PNGs)") { pk.sequence() }
    }
    Header("Generators")
    Column { Generator.kinds.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 2.dp)) {
            row.forEach { (k, label) -> EdButton(label) { LayerPresets.add(st, k) } }
        }
    } }
    Header("Adjustments")
    Chips(LayerPresets.adjust, "") { LayerPresets.add(st, it) }
}

@Composable
internal fun LayerPanel(st: EditorState, pk: EditorPickers, withEffects: Boolean = true) {
    val l = st.selected
    if (l == null) {
        Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
            Text("Select a layer to see its properties", color = ED_SUB, fontSize = 12.sp)
        }
        return
    }
    val pr = st.project
    Header("${l.type.label}: ${l.name}")
    TextBox(l.name, "Name") { v -> st.edit { l.name = v } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EdButton("Duplicate") { val c = l.copy(pr.nextId++); st.edit { it.layers.add(it.layers.indexOf(l) + 1, c) }; st.selectedId = c.id }
        EdButton("Forward") { st.edit { val i = it.layers.indexOf(l); if (i < it.layers.size - 1) { it.layers.removeAt(i); it.layers.add(i + 1, l) } } }
        EdButton("Backward") { st.edit { val i = it.layers.indexOf(l); if (i > 0) { it.layers.removeAt(i); it.layers.add(i - 1, l) } } }
        EdButton("Delete", danger = true) { st.edit { it.layers.remove(l); it.layers.forEach { o -> if (o.parent == l.id) o.parent = 0 } }; st.selectedId = 0 }
    }
    Header("Time")
    FrameStepper(st, "Start", l.startFrame) { l.startFrame = it.coerceIn(0, l.endFrame - 1) }
    FrameStepper(st, "End", l.endFrame) { l.endFrame = it.coerceIn(l.startFrame + 1, pr.durationFrames) }

    Header("Transform")
    PropRow(st, l, "x", "X", pr.width / 2f, -pr.width * 0.5f, pr.width * 1.5f, 1f)
    PropRow(st, l, "y", "Y", pr.height / 2f, -pr.height * 0.5f, pr.height * 1.5f, 1f)
    PropRow(st, l, "scale", "Scale", 1f, 0f, 5f, 0.01f)
    PropRow(st, l, "rotation", "Rotation", 0f, -360f, 360f, 1f)
    PropRow(st, l, "opacity", "Opacity", 1f, 0f, 1f, 0.01f)
    PropRow(st, l, "depth", "Depth", 0f, -1000f, 1000f, 10f)
    Sub("Parent (moves with it; a Cut list parent makes this a shot)")
    Chips(listOf("0" to "None") + pr.layers.filter { it !== l && (it.type == LayerType.GROUP || it.type == LayerType.CUTS || it.type == LayerType.SHAPE || it.type == LayerType.TEXT) }.map { it.id.toString() to it.name },
        l.parent.toString()) { v -> st.edit { l.parent = v.toInt() } }

    TypeSettings(st, l, pk)

    Header("Color")
    ColorRow("Main", l.color, st.palette) { c -> st.edit { l.color = c } }
    ColorRow("Second", l.color2, st.palette) { c -> st.edit { l.color2 = c } }

    Header("Music reaction (off unless you turn it up)")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Amount", color = ED_SUB, fontSize = 11.sp, modifier = Modifier.width(70.dp))
        Slider(l.musicAmount, { v -> st.edit { l.musicAmount = if (v < 0.03f) 0f else v } }, Modifier.weight(1f).height(28.dp), valueRange = 0f..2f, colors = edSlider())
        Text(if (l.musicAmount == 0f) "off" else "%.2f".format(l.musicAmount), color = Color.White, fontSize = 11.sp, modifier = Modifier.width(40.dp))
    }
    if (l.musicAmount > 0f) {
        Chips(MusicSource.entries.map { it.name to it.label }, l.musicSource.name) { v -> st.edit { l.musicSource = MusicSource.valueOf(v) } }
        Chips(MusicTarget.entries.map { it.name to it.label }, l.musicTarget.name) { v -> st.edit { l.musicTarget = MusicTarget.valueOf(v) } }
    }
    if (l.type != LayerType.GENERATOR && l.type != LayerType.ADJUST) Toggle("Blocks light rays", l.blocksLight) { v -> st.edit { l.blocksLight = v } }

    if (withEffects) EffectsEditor(st, l)
}

/** Align: put the selected layer at the centre or near an edge of the frame (at the playhead; keys if animated). */
@Composable
internal fun AlignSection(st: EditorState) {
    val l = st.selected
    if (l == null) { Sub("Select a layer to align it."); return }
    val pr = st.project
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val f = st.shownFrame
        EdButton("Center") { st.edit { l.p("x", pr.width / 2f).set(f, pr.width / 2f); l.p("y", pr.height / 2f).set(f, pr.height / 2f) } }
        EdButton("Center H") { st.edit { l.p("x", pr.width / 2f).set(f, pr.width / 2f) } }
        EdButton("Center V") { st.edit { l.p("y", pr.height / 2f).set(f, pr.height / 2f) } }
        EdButton("Left") { st.edit { l.p("x").set(f, pr.width * 0.1f) } }
        EdButton("Right") { st.edit { l.p("x").set(f, pr.width * 0.9f) } }
        EdButton("Top") { st.edit { l.p("y").set(f, pr.height * 0.1f) } }
        EdButton("Bottom") { st.edit { l.p("y").set(f, pr.height * 0.9f) } }
    }
}

@Composable
internal fun TypeSettings(st: EditorState, l: Layer, pk: EditorPickers) {
    val pr = st.project
    when (l.type) {
        LayerType.SHAPE -> {
            Header("Shape")
            Chips(listOf("rect" to "Rectangle", "ellipse" to "Circle", "star" to "Star", "polygon" to "Polygon", "line" to "Line"), l.s("shape", "rect")) { v -> st.edit { l.str["shape"] = v } }
            PropRow(st, l, "w", "Width", 400f, 0f, pr.width * 1.5f, 1f)
            PropRow(st, l, "h", "Height", 400f, 0f, pr.height * 1.5f, 1f)
            PropRow(st, l, "corner", "Corner", 0f, 0f, 400f, 1f)
            PropRow(st, l, "stroke", "Outline (0=fill)", 0f, 0f, 60f, 0.5f)
            PropRow(st, l, "reveal", "Draw-on", 1f, 0f, 1f, 0.01f)
            if (l.s("shape") == "star" || l.s("shape") == "polygon") { PropRow(st, l, "points", "Points", 5f, 3f, 24f, 1f); PropRow(st, l, "inner", "Inner", 0.45f, 0.05f, 1f, 0.01f) }
            PropRow(st, l, "glow", "Glow", 0f, 0f, 80f, 1f)
        }
        LayerType.TEXT, LayerType.LYRICS -> {
            Header(if (l.type == LayerType.TEXT) "Text" else "Lyrics (uses the synced words from the Lyrics panel)")
            if (l.type == LayerType.TEXT) TextBox(l.s("text", "TEXT"), "Text (new line = Enter)", 2) { v -> st.edit { l.str["text"] = v } }
            Sub("Font")
            val ctx = LocalContext.current
            Chips(listOf("sans-serif-black" to "Black", "sans-serif" to "Sans", "sans-serif-light" to "Light", "sans-serif-condensed" to "Condensed", "serif" to "Serif", "monospace" to "Mono") +
                ProjectStore.fonts(ctx).map { it.absolutePath to it.nameWithoutExtension.takeLast(10) }, l.s("font", "sans-serif-black")) { v -> st.edit { l.str["font"] = v } }
            EdButton("Import font (.ttf/.otf)") { pk.font() }
            PropRow(st, l, "size", "Size", 120f, 8f, 400f, 1f)
            PropRow(st, l, "tracking", "Spacing", 0.05f, -0.1f, 1f, 0.01f)
            PropRow(st, l, "glow", "Glow", 0f, 0f, 80f, 1f)
            Sub("Animate in")
            Chips(TextPresets.names.map { it to TextPresets.label(it) }, l.s("in", "fadeUp")) { v -> st.edit { l.str["in"] = v } }
            Sub("Animate out")
            Chips(TextPresets.names.map { it to TextPresets.label(it) }, l.s("out", "fade")) { v -> st.edit { l.str["out"] = v } }
            Chips(listOf("letter" to "Per letter", "word" to "Per word"), l.s("unit", "letter")) { v -> st.edit { l.str["unit"] = v } }
            PropRow(st, l, "inDur", "In frames", 12f, 1f, 60f, 1f)
            PropRow(st, l, "outDur", "Out frames", 8f, 1f, 60f, 1f)
            PropRow(st, l, "stagger", "Stagger", 2f, 0f, 20f, 0.5f)
            Sub("Text on a path")
            Chips(com.example.musicvisualizer.editor.TextPath.kinds, l.s("path", "none")) { v -> st.edit { l.str["path"] = v } }
            when (l.s("path", "none")) {
                "arc", "circle" -> PropRow(st, l, "pathBend", "Radius", 600f, -2000f, 2000f, 10f)
                "wave" -> { PropRow(st, l, "pathAmp", "Wave height", 60f, -400f, 400f, 2f); PropRow(st, l, "pathLen", "Wave length", 600f, 20f, 3000f, 10f) }
            }
            if (l.s("path", "none") != "none") PropRow(st, l, "pathShift", "Slide along", 0f, -4000f, 4000f, 5f)
            if (l.type == LayerType.LYRICS) {
                Toggle("Highlight box on sung word (Second color)", l.s("box", "0") == "1") { v -> st.edit { l.str["box"] = if (v) "1" else "0" } }
                PropRow(st, l, "hold", "Hold frames", 0f, 0f, 60f, 1f)
            }
        }
        LayerType.IMAGE, LayerType.VIDEO, LayerType.SEQUENCE -> {
            Header(l.type.label)
            PropRow(st, l, "w", "Width", 800f, 10f, pr.width * 2f, 1f)
            PropRow(st, l, "h", "Height", 450f, 10f, pr.height * 2f, 1f)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EdButton("Fill frame") { st.edit { val f = st.shownFrame; l.p("w").set(f, pr.width.toFloat()); l.p("h").set(f, pr.height.toFloat()); l.p("x").set(f, pr.width / 2f); l.p("y").set(f, pr.height / 2f) } }
            }
            if (l.type == LayerType.VIDEO) {
                PropRow(st, l, "speed", "Speed", 1f, 0f, 4f, 0.05f)
                PropRow(st, l, "trimIn", "Start in clip (s)", 0f, 0f, 60f, 0.1f)
                Toggle("Loop", l.s("loop", "1") == "1") { v -> st.edit { l.str["loop"] = if (v) "1" else "0" } }
            }
            if (l.type == LayerType.SEQUENCE) {
                PropRow(st, l, "seqFps", "Drawing fps", 12f, 1f, 60f, 1f)
                Chips(listOf("loop" to "Loop", "bounce" to "Bounce", "once" to "Once"), l.s("loopMode", "loop")) { v -> st.edit { l.str["loopMode"] = v } }
                Sub("Tip: 12 or 8 fps keeps the hand-drawn feel (animating on twos/threes).")
            }
        }
        LayerType.DRAWING -> {
            Header("Drawing")
            Toggle("Draw on stage (S Pen or finger)", st.drawMode) { v -> st.drawMode = v }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Brush", color = ED_SUB, fontSize = 11.sp, modifier = Modifier.width(70.dp))
                Slider(st.brushWidth, { st.brushWidth = it }, Modifier.weight(1f).height(28.dp), valueRange = 1f..60f, colors = edSlider())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EdButton("Undo stroke") { st.edit { l.str["strokes"] = l.s("strokes").trim().substringBeforeLast('\n', "") } }
                EdButton("Clear", danger = true) { st.edit { l.str["strokes"] = "" } }
            }
            PropRow(st, l, "reveal", "Draw-on", 1f, 0f, 1f, 0.01f)
            PropRow(st, l, "width", "Line width ×", 1f, 0.1f, 5f, 0.05f)
            PropRow(st, l, "glow", "Glow", 0f, 0f, 80f, 1f)
            Toggle("Use layer color for all strokes", l.s("useLayerColor", "0") == "1") { v -> st.edit { l.str["useLayerColor"] = if (v) "1" else "0" } }
        }
        LayerType.GENERATOR -> {
            Header("Generator")
            Chips(Generator.kinds, l.s("gen", "sparkles")) { v -> st.edit { l.str["gen"] = v } }
            when (l.s("gen")) {
                "rays" -> { PropRow(st, l, "size", "Light size", 90f, 5f, 400f, 1f); PropRow(st, l, "strength", "Strength", 1.2f, 0f, 4f, 0.05f); PropRow(st, l, "length", "Beam length", 0.6f, 0.1f, 1f, 0.01f)
                    Toggle("Show light disk", l.s("disk", "1") == "1") { v -> st.edit { l.str["disk"] = if (v) "1" else "0" } }
                    Sub("Set 'Blocks light rays' on shapes/text/images to cast beams through them.") }
                "scribble" -> { PropRow(st, l, "count", "Lines", 6f, 1f, 40f, 1f); PropRow(st, l, "grow", "Draw time (s)", 1f, 0.05f, 10f, 0.05f); PropRow(st, l, "spread", "Spread", 0.5f, 0.05f, 1.5f, 0.01f); PropRow(st, l, "width", "Thickness", 9f, 1f, 40f, 0.5f); PropRow(st, l, "seed", "Variation", 1f, 1f, 100f, 1f) }
                "glyphs" -> { PropRow(st, l, "count", "Glyphs", 40f, 1f, 300f, 1f); PropRow(st, l, "size", "Size", 22f, 4f, 100f, 1f) }
                "splatter" -> { PropRow(st, l, "every", "Every N frames (0 = beats)", 0f, 0f, 60f, 1f); PropRow(st, l, "count", "Bursts", 3f, 1f, 10f, 1f); PropRow(st, l, "power", "Power", 900f, 100f, 3000f, 10f) }
                "glitch" -> { PropRow(st, l, "count", "Blocks", 10f, 1f, 60f, 1f); PropRow(st, l, "hold", "Change every (frames)", 3f, 1f, 30f, 1f) }
                else -> Sub("Colors below change this generator. Music reaction applies where it makes sense.")
            }
        }
        LayerType.CUTS -> {
            Header("Cut list")
            Sub("Layers whose Parent is this cut list are its shots. One shows at a time; it switches at each cut.")
            Chips(listOf("beats" to "On beats", "frames" to "Every N frames", "markers" to "On markers"), l.s("cutMode", "beats")) { v -> st.edit { l.str["cutMode"] = v } }
            when (l.s("cutMode", "beats")) {
                "beats" -> PropRow(st, l, "everyBeats", "Every N beats", 1f, 1f, 16f, 1f)
                "frames" -> PropRow(st, l, "every", "Every N frames", 4f, 1f, 60f, 1f)
                else -> Sub("Add markers on the timeline ruler with + Marker.")
            }
            Chips(listOf("cycle" to "In order", "random" to "Random"), l.s("order", "cycle")) { v -> st.edit { l.str["order"] = v } }
            Sub("Shots: " + pr.layers.filter { it.parent == l.id }.joinToString { it.name }.ifEmpty { "none yet" })
        }
        LayerType.ADJUST -> {
            Header("Adjustment layer (affects everything below it)")
            if (l.effects.any { it.kind == Fx.GRADE }) {
                Sub("Grade presets")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    fun preset(e: Float, c: Float, s: Float, lr: Float, lg: Float, lb: Float, gr: Float, gg: Float, gb: Float) = st.edit {
                        val f = st.shownFrame
                        l.p("exposure", 1f).set(f, e); l.p("contrast", 1f).set(f, c); l.p("saturation", 1f).set(f, s)
                        l.p("liftR").set(f, lr); l.p("liftG").set(f, lg); l.p("liftB").set(f, lb); l.p("gainR", 1f).set(f, gr); l.p("gainG", 1f).set(f, gg); l.p("gainB", 1f).set(f, gb)
                    }
                    EdButton("Neutral") { preset(1f, 1f, 1f, 0f, 0f, 0f, 1f, 1f, 1f) }
                    EdButton("Teal-orange") { preset(1.02f, 1.1f, 1.1f, 0f, 0.03f, 0.06f, 1.08f, 1f, 0.9f) }
                    EdButton("Warm") { preset(1.06f, 1.08f, 1.1f, 0f, 0.02f, 0.05f, 1.08f, 1f, 0.9f) }
                    EdButton("Cool") { preset(1f, 1.05f, 0.95f, 0f, 0.02f, 0.08f, 0.95f, 1f, 1.08f) }
                    EdButton("Dreamy") { preset(1.04f, 0.92f, 0.85f, 0.03f, 0.01f, 0.06f, 1.02f, 0.98f, 1.04f) }
                    EdButton("B&W") { preset(1f, 1.15f, 0f, 0f, 0f, 0f, 1f, 1f, 1f) }
                }
                PropRow(st, l, "exposure", "Exposure", 1f, 0.3f, 2f, 0.01f)
                PropRow(st, l, "contrast", "Contrast", 1f, 0.3f, 2f, 0.01f)
                PropRow(st, l, "saturation", "Saturation", 1f, 0f, 2f, 0.01f)
                PropRow(st, l, "liftB", "Shadow blue", 0f, -0.2f, 0.2f, 0.005f)
                PropRow(st, l, "gainR", "Highlight red", 1f, 0.7f, 1.3f, 0.005f)
            }
            if (l.effects.any { it.kind == Fx.FILM }) {
                PropRow(st, l, "letterbox", "Letterbox", 0f, 0f, 1f, 0.01f)
                PropRow(st, l, "leak", "Light leak", 0f, 0f, 1f, 0.01f)
                Sub("Light leak uses the Second color.")
            }
        }
        LayerType.GROUP -> Sub("A group moves, scales, rotates and fades every layer whose Parent is this group.")
    }
}

@Composable
internal fun EffectsEditor(st: EditorState, l: Layer) {
    Header("Effects")
    val kinds = if (l.type == LayerType.ADJUST) Fx.adjustKinds else Fx.layerKinds
    l.effects.toList().forEachIndexed { i, e ->
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x10FFFFFF)).padding(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Fx.label(e.kind), color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                EdButton("Remove", danger = true) { st.edit { l.effects.removeAt(i) } }
            }
            val f = st.shownFrame
            val (min, max) = when (e.kind) { Fx.BLUR -> 0f to 80f; Fx.RGB -> 0f to 40f; Fx.GRADE -> 0f to 2f; else -> 0f to 1f }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Amount", color = ED_SUB, fontSize = 11.sp, modifier = Modifier.width(60.dp))
                Slider(e.amount.at(f.toDouble()).coerceIn(min, max), { v -> st.edit { e.amount.set(f, v) } }, Modifier.weight(1f).height(28.dp), valueRange = min..max, colors = edSlider())
                Text(if (e.amount.keyAt(f) != null) "◆" else if (e.amount.animated) "◇" else "·", color = Color(0xFFFFEB3B),
                    modifier = Modifier.clickable { st.edit { e.amount.toggleKey(f, e.amount.at(f.toDouble())) } }.padding(4.dp))
            }
            if (e.kind == Fx.MATTE) {
                Sub("Mask shape layer (it is hidden and used as the mask). Amount below 0 = inverted.")
                Chips(st.project.layers.filter { it !== l }.map { it.id.toString() to it.name }, e.color.toString()) { v ->
                    st.edit {
                        st.project.layers.forEach { o -> if (o.id == e.color) o.str.remove("isMatte") }
                        l.effects[i] = LayerEffect(e.kind, e.amount, v.toInt())
                        st.project.layer(v.toInt())?.str?.put("isMatte", "1")
                    }
                }
            }
            if (e.kind == Fx.TINT || e.kind == Fx.FLASH) ColorRow("Color", e.color, st.palette) { c -> st.edit { l.effects[i] = LayerEffect(e.kind, e.amount, c) } }
        }
    }
    Chips(kinds.map { it to "+ " + Fx.label(it) }, "") { k -> addEffect(st, l, k) }
}

@Composable
internal fun ProjectPanel(vm: VisualizerViewModel, st: EditorState, pk: EditorPickers) {
    val pr = st.project
    Header("Project")
    TextBox(pr.name, "Project name") { v -> st.edit { it.name = v } }
    Sub("${pr.width}×${pr.height} · ${pr.fps} fps · ${st.timecode(pr.durationFrames)}")
    Sub("Aspect (layers keep their positions relative to the centre)")
    Chips(listOf("1920x1080" to "16:9", "1080x1920" to "9:16 Shorts/Reels", "1080x1080" to "1:1"), "${pr.width}x${pr.height}") { v ->
        val (w, h) = v.split('x').map { it.toInt() }
        st.edit { p ->
            val dx = (w - p.width) / 2f; val dy = (h - p.height) / 2f
            p.layers.filter { it.parent == 0 }.forEach { l -> l.p("x", p.width / 2f).let { x -> x.value += dx; x.keys.replaceAll { k -> k.copy(value = k.value + dx) } }; l.p("y", p.height / 2f).let { y -> y.value += dy; y.keys.replaceAll { k -> k.copy(value = k.value + dy) } } }
            p.width = w; p.height = h
        }
    }
    Toggle("Safe-area guides", st.showSafeArea) { st.showSafeArea = it }
    Sub("Frame rate")
    Chips(listOf("24" to "24", "30" to "30", "60" to "60"), pr.fps.toString()) { v ->
        st.edit { p -> val k = v.toInt() / p.fps.toDouble(); p.fps = v.toInt(); p.durationFrames = (p.durationFrames * k).toInt()
            p.layers.forEach { l -> l.startFrame = (l.startFrame * k).toInt(); l.endFrame = (l.endFrame * k).toInt(); l.props.values.forEach { pp -> pp.keys.replaceAll { kf -> kf.copy(frame = (kf.frame * k).toInt()) } } }
            p.props.values.forEach { pp -> pp.keys.replaceAll { kf -> kf.copy(frame = (kf.frame * k).toInt()) } }
            p.markers.replaceAll { (it * k).toInt() }; p.lyricWords.replaceAll { it.copy(frame = (it.frame * k).toInt()) } }
        st.refreshBeats()
    }
    FrameStepper(st, "Length", pr.durationFrames) { pr.durationFrames = it.coerceAtLeast(pr.fps) }
    SongSection(vm, st, pk)
    Header("Background")
    ColorRow("Color", pr.background, st.palette) { c -> st.edit { it.background = c or 0xFF000000.toInt() } }
    Header("Colors from an album cover")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EdButton("Pick cover image") { pk.album() }
        if (st.palette.isNotEmpty()) EdButton("Recolor whole project") { st.edit { Templates.recolor(it, st.palette) } }
    }
    if (st.palette.isNotEmpty()) Sub("Palette added at the start of every color row.")
    Header("Depth of field")
    Sub("Each layer has a Depth (Layer > Transform). Layers away from the focus depth get blurred. Keyframe Focus to rack focus.")
    AnimRow(st, pr.p("dof", 0f), "Blur strength", 0f, 40f, 0.5f)
    AnimRow(st, pr.p("focus", 0f), "Focus depth", -1000f, 1000f, 10f)
    Header("Preview")
    Chips(listOf("0.33" to "Fast", "0.5" to "Normal", "1.0" to "Full"), st.previewQuality.toString()) { v -> st.previewQuality = v.toFloat() }
    Header("Templates")
    var tname by remember { mutableStateOf("") }
    TextBox(tname, "Save this project as a template named…") { tname = it }
    EdButton("Save template", enabled = tname.isNotBlank()) { ProjectStore.saveTemplate(vm.getApplication<android.app.Application>(), pr, tname); st.note("Template saved: $tname"); tname = "" }
}

/** Song of the project: choose, set where it starts, nudge by frames; shows the beat analysis state. */
@Composable
internal fun SongSection(vm: VisualizerViewModel, st: EditorState, pk: EditorPickers) {
    val pr = st.project
    Header("Song")
    Sub(pr.songName ?: "No song yet")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EdButton("Choose song") { pk.song() }
        if (pr.songUri != null) EdButton("Song starts here") { st.edit { it.songStartSec = it.songStartSec + st.shownFrame / it.fps.toDouble() }; st.refreshBeats(); vm.editorSeek(0.0) }
    }
    if (pr.songUri != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Song offset", color = ED_SUB, fontSize = 11.sp, modifier = Modifier.width(80.dp))
            EdButton("−1s") { st.edit { it.songStartSec = (it.songStartSec - 1).coerceAtLeast(0.0) }; st.refreshBeats() }
            EdButton("−1f") { st.edit { it.songStartSec = (it.songStartSec - 1.0 / it.fps).coerceAtLeast(0.0) }; st.refreshBeats() }
            Text("%d:%05.2f".format((pr.songStartSec / 60).toInt(), pr.songStartSec % 60), color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
            EdButton("+1f") { st.edit { it.songStartSec += 1.0 / it.fps }; st.refreshBeats() }
            EdButton("+1s") { st.edit { it.songStartSec += 1.0 }; st.refreshBeats() }
        }
        Sub(if (st.beatMap != null) "Beats and sections found (blue ticks = beats, orange = sections)." else "Analyzing the song… beats appear when it's done.")
    }
    st.beatMap?.let { Sub("%.1f BPM · %d beats in this video".format(it.bpm, st.beatFrames.size)) }
}

@Composable
internal fun LyricsPanel(vm: VisualizerViewModel, st: EditorState, pk: EditorPickers) {
    val pr = st.project
    Header("Lyrics")
    Sub("1) Paste or type the lyrics (one line per line). 2) Press Start tap-sync, play, and tap TAP on each word as it's sung. Or import a .lrc file.")
    TextBox(pr.lyricsText, "Lyrics", 4) { v -> st.edit { it.lyricsText = v } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EdButton("Import .lrc") { pk.lrc() }
        EdButton("Start tap-sync from playhead") { st.edit { Lyrics.prepare(it) }; vm.lyricSync.start(st); if (!st.playing) vm.editorTogglePlay() }
        EdButton("Add lyrics layer") { st.addLayer(com.example.musicvisualizer.editor.LayerType.LYRICS, "Lyrics") { str["in"] = "fadeUp"; str["unit"] = "word"; str["box"] = "1"; p("size").value = 72f; p("y").value = pr.height * 0.8f; startFrame = 0 } }
    }
    val sync = vm.lyricSync
    if (sync.active) {
        val next = Lyrics.allWords(pr).getOrNull(sync.index)
        Box(Modifier.fillMaxWidth().height(110.dp).padding(vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFE61E2D)).clickable { sync.tap(st) }, contentAlignment = Alignment.Center) {
            Text(if (next != null) "TAP: \"${next.second}\"" else "Done ✓", color = Color.White, fontSize = 24.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EdButton("Back one word") { sync.back(st) }
            EdButton("Stop sync") { sync.stop() }
        }
    }
    Header("Synced words (${pr.lyricWords.size})")
    Sub("Tap a word to jump there; nudge it by single frames.")
    pr.lyricWords.withIndex().toList().takeLast(400).forEach { (i, w) ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(st.timecode(w.frame), color = ED_SUB, fontSize = 10.sp, modifier = Modifier.width(62.dp))
            Text(w.text, color = if (st.shownFrame >= w.frame && (pr.lyricWords.getOrNull(i + 1)?.frame ?: Int.MAX_VALUE) > st.shownFrame) Color(0xFFFFEB3B) else Color.White,
                fontSize = 12.sp, modifier = Modifier.weight(1f).clickable { vm.editorSeek(w.frame.toDouble()) })
            EdButton("−1") { st.edit { it.lyricWords[i] = w.copy(frame = (w.frame - 1).coerceAtLeast(0)) } }
            EdButton("+1") { st.edit { it.lyricWords[i] = w.copy(frame = w.frame + 1) } }
            EdButton("here") { st.edit { it.lyricWords[i] = w.copy(frame = st.shownFrame) } }
        }
    }
}

@Composable
internal fun ExportPanel(vm: VisualizerViewModel, st: EditorState) {
    val pr = st.project
    Header("Export")
    var mp4 by remember { mutableStateOf(true) }
    var audio by remember { mutableStateOf(true) }
    var blur by remember { mutableStateOf(0) }
    var transparent by remember { mutableStateOf(false) }
    Chips(listOf("mp4" to "MP4 video", "png" to "PNG sequence"), if (mp4) "mp4" else "png") { mp4 = it == "mp4" }
    if (mp4) Toggle("Include the song", audio) { audio = it } else Toggle("Transparent background", transparent) { transparent = it }
    Sub("Motion blur (smoother fast moves; renders slower)")
    Chips(listOf("0" to "Off", "3" to "Light", "5" to "Medium", "8" to "Strong"), blur.toString()) { blur = it.toInt() }
    Sub("${pr.width}×${pr.height}, ${pr.fps} fps, ${st.timecode(pr.durationFrames)} long.")
    val p = st.exportProgress
    EdButton(if (p != null) "Exporting ${(p * 100).roundToInt()}%" else "Export now", enabled = p == null) {
        vm.editorExport(ProjectExport.Options(mp4 = mp4, withAudio = audio, motionBlur = blur, transparent = transparent))
    }
}

@Composable
internal fun ProjectsPanel(st: EditorState) {
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    refresh
    Header("New project")
    var name by remember { mutableStateOf("") }
    var aspect by remember { mutableStateOf("1920x1080") }
    var fps by remember { mutableStateOf(30) }
    var secs by remember { mutableStateOf(60) }
    var template by remember { mutableStateOf("Empty") }
    TextBox(name, "Name") { name = it }
    Chips(listOf("1920x1080" to "16:9", "1080x1920" to "9:16", "1080x1080" to "1:1"), aspect) { aspect = it }
    Chips(listOf("24" to "24 fps", "30" to "30 fps", "60" to "60 fps"), fps.toString()) { fps = it.toInt() }
    Chips(listOf("15" to "15 s", "30" to "30 s", "60" to "1 min", "180" to "3 min", "240" to "4 min"), secs.toString()) { secs = it.toInt() }
    Sub("Start from")
    val userTemplates = ProjectStore.listTemplates(ctx)
    Chips(Templates.builtIn.map { it to it } + userTemplates.map { it.absolutePath to "★ " + it.nameWithoutExtension }, template) { template = it }
    EdButton("Create") {
        val (w, h) = aspect.split('x').map { it.toInt() }
        val n = ProjectStore.uniqueName(ctx, name.ifBlank { "Untitled" })
        val p = if (template.startsWith("/")) (ProjectStore.load(java.io.File(template))?.also { it.name = n } ?: Templates.build("Empty", n, w, h, fps, secs))
                else Templates.build(template, n, w, h, fps, secs)
        st.open(p); st.edit { }; st.saveNow(); st.dialog = null
    }
    Header("Open")
    ProjectStore.list(ctx).forEach { f ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(f.nameWithoutExtension, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
            EdButton("Open") { ProjectStore.load(f)?.let { st.open(it); st.dialog = null } }
            EdButton("Copy") { ProjectStore.load(f)?.let { p -> p.name = ProjectStore.uniqueName(ctx, p.name + " copy"); ProjectStore.save(ctx, p); refresh++ } }
            EdButton("Delete", danger = true) { f.delete(); refresh++ }
        }
    }
}
