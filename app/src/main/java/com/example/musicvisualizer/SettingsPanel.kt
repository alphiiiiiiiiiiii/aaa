@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.musicvisualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val LABEL = Color.White
private val SUBTLE = Color(0xFFB8B8C0)

/** Each settings category gets its own colour so it is easy to see where one ends and the next begins. */
private val ACCENTS = listOf(
    Color(0xFFFF8A3D), // orange
    Color(0xFF4DA3FF), // blue
    Color(0xFF3DDC84), // green
    Color(0xFFB388FF), // purple
    Color(0xFFFF4081), // pink
    Color(0xFFFFD54F), // yellow
    Color(0xFF26C6DA), // cyan
    Color(0xFFFF5252), // red
)

/** Everything inside the floating settings panel. */
@Composable
fun PanelBody(
    vm: VisualizerViewModel,
    onOpenFile: () -> Unit,
    onToggleCapture: () -> Unit,
    onPickImage: (String) -> Unit,
    onEditOnScreen: () -> Unit
) {
    val scene = vm.scene

    AccentCard(Color(0xFF90A4AE), "Panel", "panel", false) {
        NumControl(Param.Num("panel.opacity", "Panel opacity", 0.3f, 1f, 0.85f, "", 2), scene.panelOpacity) {
            vm.setPanelOpacity(it)
        }
        Text("Tap the picture behind the panel to hide or show it.", color = SUBTLE, fontSize = 11.sp)
    }

    AccentCard(Color(0xFF00BFA5), "Audio source", "source", true) {
        SourceBlock(vm, onOpenFile, onToggleCapture)
    }

    AccentCard(Color(0xFFFFC107), "Objects", "objects", true) {
        ObjectList(vm, onEditOnScreen)
    }

    val sel = scene.selected
    if (sel != null) {
        val s = sel.settings
        if (s.mode != Mode.UI) Registry.modes.getValue(s.mode).forEachIndexed { index, section ->
            if (section.isShown(s)) {
                AccentCard(
                    ACCENTS[index % ACCENTS.size],
                    "${sel.name}: ${section.title}",
                    "${sel.id}-${section.title}",
                    index == 0
                ) {
                    section.params.forEach { ParamControl(it, s, vm, onPickImage) }
                }
            }
        }
        if (s.mode == Mode.BARS) {
            AccentCard(Color(0xFFEC407A), "${sel.name}: single bar", "${sel.id}-single", true) {
                SingleBar(vm, s, onPickImage, onEditOnScreen)
            }
        }
        if (s.mode == Mode.UI) AppUiPanel(vm, sel, onPickImage, onEditOnScreen)
    }

    Registry.global.forEach { section ->
        AccentCard(Color(0xFF78909C), section.title, "bg-${section.title}", false) {
            section.params.forEach { ParamControl(it, scene.background, vm, onPickImage) }
            TextButton(onClick = { vm.resetBackground() }) { Text("Reset background") }
        }
    }

    AccentCard(Color(0xFF9575CD), "Audio levels", "meters", false) {
        MeterRow("Bass", vm, Color(0xFFFF6B3D)) { it.bass }
        MeterRow("Mid", vm, Color(0xFF3DDC84)) { it.mid }
        MeterRow("High", vm, Color(0xFF4DA3FF)) { it.high }
        MeterRow("Loudness", vm, Color.White) { it.loudness }
        MeterRow("Beat", vm, Color(0xFFFFD54F)) { it.beat }
        Registry.levels.forEach { ParamControl(it, scene.background, vm, onPickImage) }
        Text(
            "Contrast changes Bass, Mid, High and Loudness for every object that follows them. " +
                "Watch the meters above while you adjust it.",
            color = SUBTLE, fontSize = 11.sp
        )
    }
}

/** A collapsible card with a coloured header and a softly tinted body. */
@Composable
private fun AccentCard(
    accent: Color, title: String, id: String, startOpen: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    var open by rememberSaveable(id) { mutableStateOf(startOpen) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.16f))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(accent.copy(alpha = 0.60f))
                .clickable { open = !open }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, color = LABEL, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.weight(1f)
            )
            Text(if (open) "−" else "+", color = LABEL, fontSize = 18.sp)
        }
        if (open) {
            Column(Modifier.padding(12.dp), content = content)
        }
    }
}

/** Seek bar, skip buttons and the song-analysis status. */
@Composable
private fun SeekBlock(vm: VisualizerViewModel) {
    val dur = vm.durationMs
    var dragging by remember { mutableStateOf<Float?>(null) }
    if (dur > 0) {
        val shown = dragging ?: (vm.positionMs.toFloat() / dur).coerceIn(0f, 1f)
        Slider(
            value = shown,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { vm.seekTo((it * dur).toLong()) }
                dragging = null
            }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${formatTime((shown * dur).toLong())} / ${formatTime(dur)}",
                color = LABEL, fontSize = 12.sp, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { vm.skip(-10_000L) }) { Text("−10 s") }
            TextButton(onClick = { vm.skip(10_000L) }) { Text("+10 s") }
        }
    }
    val p = vm.analysisProgress
    val note = when {
        vm.analysisFailed -> "Couldn't analyze this file, so it is visualized live (still works, just not seek-exact)."
        p != null && p < 1f -> "Analyzing the song… ${(p * 100).roundToInt()}% (visuals are live until it's done)"
        vm.analysisReady -> "Song analyzed: visuals are exact and repeatable."
        else -> null
    }
    if (note != null) Text(note, color = SUBTLE, fontSize = 11.sp)
}

@Composable
private fun SourceBlock(vm: VisualizerViewModel, onOpenFile: () -> Unit, onToggleCapture: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onOpenFile) { Text("Open audio file") }
        Button(onClick = { vm.togglePlay() }, enabled = vm.fileName != null && !vm.capturing) {
            Text(if (vm.isPlaying) "Pause" else "Play")
        }
    }
    Spacer(Modifier.height(6.dp))
    Button(onClick = onToggleCapture) {
        Text(if (vm.capturing) "Stop capturing other apps" else "Capture other apps")
    }
    if (vm.fileName != null && !vm.capturing) SeekBlock(vm)
    Registry.playback.forEach { ParamControl(it, vm.scene.background, vm, {}) }
    val status = vm.errorText
        ?: vm.captureNote
        ?: vm.fileName?.let { "$it   ${formatTime(vm.positionMs)} / ${formatTime(vm.durationMs)}" }
        ?: "Open an audio file, or capture audio from other apps"
    Text(
        status,
        color = if (vm.errorText != null || vm.captureNoteIsError) Color(0xFFFF8A80) else LABEL,
        fontSize = 13.sp,
        modifier = Modifier.padding(top = 6.dp)
    )
    vm.imageError?.let {
        Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Settings of one bar. Anything left untouched follows the group ("all bars") settings above. */
@Composable
private fun SingleBar(
    vm: VisualizerViewModel, s: Settings, onPickImage: (String) -> Unit, onEditOnScreen: () -> Unit
) {
    val n = BarLayout.count(s)
    val j = vm.selectedBar.coerceIn(0, n - 1)
    val free = s.choice("bars.layout") == 1
    Text(
        "The cards above apply to all bars. Changes here only affect the chosen bar." +
            (if (free) " You can also drag bars on screen with \"Edit on screen\"." else ""),
        color = SUBTLE, fontSize = 11.sp
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { vm.selectBar(j - 1) }, enabled = j > 0) { Text("◀") }
        Text("Bar ${j + 1} of $n", color = LABEL, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        TextButton(onClick = { vm.selectBar(j + 1) }, enabled = j < n - 1) { Text("▶") }
    }
    if (n > 1) {
        NumControl(Param.Num("ui.bar", "Bar number", 1f, n.toFloat(), 1f), (j + 1).toFloat()) {
            vm.selectBar(it.roundToInt() - 1)
        }
    }
    if (free) {
        Registry.perBarPosition.forEach { p ->
            val p0 = p as Param.Num
            val value = when (p.key) {
                "fb.x" -> BarLayout.x(s, j, n)
                "fb.y" -> BarLayout.y(s, j)
                else -> s.num("${p.key}#$j")
            }
            NumControl(p0, value) { vm.setNum("${p.key}#$j", it) }
        }
    }
    Registry.perBar.forEach { p ->
        val shown = when (p.key) {
            "fb.freq" -> s.choice("fb.follow#$j") == 1
            "fb.color" -> s.flag("fb.ownColor#$j")
            else -> true
        }
        if (shown) ParamControl(p, s, vm, onPickImage, "${p.key}#$j")
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton(onClick = { vm.resetBar(j) }) { Text("Reset this bar") }
        if (free) TextButton(onClick = { vm.rowAllBars() }) { Text("Put all bars in a row") }
        TextButton(onClick = { vm.resetAllBars() }) { Text("Reset all bars", color = Color(0xFFFF8A80)) }
    }
    if (free) {
        Button(onClick = onEditOnScreen) { Text("Edit on screen") }
    }
}

// ------------------------------------------------------------------ App UI (compact, tabbed)

private val UI_SETUP_TABS = listOf("Screenshot", "Frame", "Fill", "Response")
private val ELEMENT_TABS = listOf("Look", "Place", "React")
private val ADD_LABELS = listOf("Icon", "Circle", "Box", "Line", "Text", "Piece")

/** Which tab each element setting lives in: 0 = Look, 1 = Place, 2 = React. */
private fun elementTab(key: String): Int = when (key) {
    "el.x", "el.y", "el.size", "el.h", "el.rot", "el.cropL", "el.cropT", "el.cropR", "el.cropB" -> 1
    "el.follow", "el.freq", "el.pulse", "el.bounce", "el.wiggle", "el.fade", "el.beat",
    "el.glow", "el.glowColor", "el.activeOn", "el.activeColor" -> 2
    else -> 0
}

/** The whole App UI editor in two cards: setup (tabs) and elements (preview strip + tabs). */
@Composable
private fun AppUiPanel(vm: VisualizerViewModel, sel: SceneObject, onPickImage: (String) -> Unit, onEditOnScreen: () -> Unit) {
    val s = sel.settings
    val sections = Registry.modes.getValue(Mode.UI)
    ImageStore.version.intValue
    val ref = ImageStore.get(s.image("ui.ref"))

    AccentCard(Color(0xFF26A69A), "${sel.name}: setup", "${sel.id}-uisetup", true) {
        var tab by rememberSaveable("${sel.id}-setuptab") { mutableStateOf(0) }
        TabChips(UI_SETUP_TABS, tab, Color(0xFF26A69A)) { tab = it }
        when (tab) {
            0 -> {
                sections[1].params.forEach { ParamControl(it, s, vm, onPickImage, compact = true) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("Auto-split into pieces", enabled = ref != null && !vm.splitting) { vm.autoSplitScreenshot() }
                    SmallButton("Match frame shape", enabled = ref != null) { vm.matchFrameToScreenshot() }
                }
                Registry.uiTools.forEach { ParamControl(it, s, vm, onPickImage, compact = true) }
                Text(
                    vm.splitNote ?: "Auto-split finds every icon, dot and word in the screenshot and makes each a " +
                        "reacting piece. Run it again after changing Detail or Join; it replaces the old pieces.",
                    color = SUBTLE, fontSize = 11.sp
                )
            }
            1 -> sections[0].params.forEach { ParamControl(it, s, vm, onPickImage, compact = true) }
            2 -> sections[2].params.forEach { ParamControl(it, s, vm, onPickImage, compact = true) }
            else -> sections[3].params.forEach { ParamControl(it, s, vm, onPickImage, compact = true) }
        }
    }

    AccentCard(Color(0xFFEC407A), "${sel.name}: elements", "${sel.id}-elements", true) {
        ElementsEditor(vm, sel, ref, onPickImage, onEditOnScreen)
    }
}

@Composable
private fun ElementsEditor(
    vm: VisualizerViewModel, sel: SceneObject, ref: ImageBitmap?,
    onPickImage: (String) -> Unit, onEditOnScreen: () -> Unit
) {
    val s = sel.settings
    val n = s.num("ui.count").roundToInt().coerceIn(0, MAX_ELEMENTS)
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Add", color = SUBTLE, fontSize = 11.sp)
        ADD_LABELS.forEachIndexed { kind, label -> SmallButton("+ $label") { vm.addElement(kind) } }
    }
    if (n == 0) {
        Text(
            "No elements yet. Add one above, or use Auto-split in the setup card's Screenshot tab.",
            color = SUBTLE, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
        )
        return
    }
    val i = vm.selectedBar.coerceIn(0, n - 1)
    fun k(name: String) = BarLayout.key(name, i)
    val kind = s.choice(k("el.kind"))

    // Preview strip: tap to choose an element.
    LazyRow(
        Modifier
            .fillMaxWidth()
            .height(70.dp)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(n) { idx -> ElementThumb(s, idx, ref, idx == i) { vm.selectElement(idx) } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallButton("Duplicate") { vm.duplicateElement(i) }
        SmallButton("◀ Back", enabled = i > 0) { vm.moveElement(i, -1) }
        SmallButton("Front ▶", enabled = i < n - 1) { vm.moveElement(i, 1) }
        SmallButton("Edit on screen") { onEditOnScreen() }
        SmallButton("Delete", danger = true) { vm.deleteElement(i) }
    }
    Text(
        "${i + 1} of $n · " + Registry.elementKinds.getOrElse(kind) { "?" } +
            (if (kind == 0) ": " + IconLib.names.getOrElse(s.choice(k("el.icon"))) { "?" } else "") +
            (if (kind == 5) " · in edit mode drag it to move the cut-out, drag its corners to resize" else ""),
        color = LABEL, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp)
    )

    var tab by rememberSaveable("${sel.id}-eltab") { mutableStateOf(0) }
    TabChips(ELEMENT_TABS, tab, Color(0xFFEC407A)) { tab = it }
    Registry.perElement.forEach { p ->
        if (elementTab(p.key) != tab) return@forEach
        val shown = when (p.key) {
            "el.icon", "el.stroke" -> kind == 0
            "el.text", "el.bold" -> kind == 4
            "el.cropL", "el.cropT", "el.cropR", "el.cropB", "el.cover" -> kind == 5
            "el.coverColor" -> kind == 5 && s.flag(k("el.cover"))
            "el.image", "el.tint", "el.color", "el.x", "el.y", "el.size", "el.activeOn" -> kind != 5
            "el.h" -> kind == 2 || kind == 3 || kind == 4
            "el.corner" -> kind == 2
            "el.freq" -> s.choice(k("el.follow")) == 5
            "el.glowColor" -> s.num(k("el.glow")) > 0f
            "el.activeColor" -> s.flag(k("el.activeOn")) && kind != 5
            else -> true
        }
        if (!shown) return@forEach
        if (p.key == "el.icon") {
            IconGrid(s.choice(k("el.icon"))) { vm.setNum(k("el.icon"), it.toFloat()) }
        } else {
            ParamControl(p, s, vm, onPickImage, k(p.key), compact = true)
        }
    }
}

/** A small preview of element [i] for the strip. */
@Composable
private fun ElementThumb(s: Settings, i: Int, ref: ImageBitmap?, selected: Boolean, onClick: () -> Unit) {
    fun k(name: String) = BarLayout.key(name, i)
    val kind = s.choice(k("el.kind"))
    ImageStore.version.intValue
    val own = ImageStore.get(s.image(k("el.image")))
    val color = Color(s.color(k("el.color")))
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFFEDEDED))
                .border(if (selected) 3.dp else 1.dp, if (selected) Color(0xFFFFD54F) else Color(0x55FFFFFF), RoundedCornerShape(8.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            if (kind == 4 && own == null) {
                Text(s.text(k("el.text")).take(4), color = color, fontSize = 12.sp, maxLines = 1)
            } else {
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val img = if (kind == 5) ref else own
                    if (img != null) {
                        var sx = 0
                        var sy = 0
                        var sw = img.width
                        var sh = img.height
                        if (kind == 5) {
                            val l = min(s.num(k("el.cropL")), s.num(k("el.cropR"))) / 100f
                            val r = max(s.num(k("el.cropL")), s.num(k("el.cropR"))) / 100f
                            val t = min(s.num(k("el.cropT")), s.num(k("el.cropB"))) / 100f
                            val b = max(s.num(k("el.cropT")), s.num(k("el.cropB"))) / 100f
                            sx = (img.width * l).roundToInt().coerceIn(0, img.width - 1)
                            sy = (img.height * t).roundToInt().coerceIn(0, img.height - 1)
                            sw = (img.width * (r - l)).roundToInt().coerceIn(1, img.width - sx)
                            sh = (img.height * (b - t)).roundToInt().coerceIn(1, img.height - sy)
                        }
                        val scale = min(size.width / sw, size.height / sh)
                        val dw = (sw * scale).roundToInt().coerceAtLeast(1)
                        val dh = (sh * scale).roundToInt().coerceAtLeast(1)
                        drawImage(
                            img, IntOffset(sx, sy), IntSize(sw, sh),
                            IntOffset(((size.width - dw) / 2f).roundToInt(), ((size.height - dh) / 2f).roundToInt()), IntSize(dw, dh)
                        )
                    } else {
                        val d = min(size.width, size.height)
                        when (kind) {
                            0 -> IconLib.draw(this, s.choice(k("el.icon")), c, d, color, s.num(k("el.stroke")))
                            1 -> drawCircle(color, d * 0.4f, c)
                            2 -> drawRoundRect(color, Offset(c.x - d * 0.45f, c.y - d * 0.25f), Size(d * 0.9f, d * 0.5f), CornerRadius(d * 0.1f))
                            3 -> drawLine(color, Offset(c.x - d * 0.45f, c.y), Offset(c.x + d * 0.45f, c.y), strokeWidth = d * 0.1f)
                            else -> drawCircle(color, d * 0.2f, c)
                        }
                    }
                }
            }
        }
        Text("${i + 1}", color = SUBTLE, fontSize = 9.sp)
    }
}

/** Every built-in icon as a tappable preview. */
@Composable
private fun IconGrid(selected: Int, onPick: (Int) -> Unit) {
    Text("Icon: ${IconLib.names.getOrElse(selected) { "?" }}", color = LABEL, fontSize = 11.sp)
    IconLib.names.indices.chunked(7).forEach { row ->
        Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { idx ->
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (idx == selected) Color(0xFFFFD54F) else Color(0x22FFFFFF))
                        .clickable { onPick(idx) },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.size(26.dp)) {
                        IconLib.draw(
                            this, idx, Offset(size.width / 2f, size.height / 2f), size.width,
                            if (idx == selected) Color.Black else Color.White, 8f
                        )
                    }
                }
            }
        }
    }
}

/** A row of tabs; the chosen one is filled with [accent]. */
@Composable
private fun TabChips(labels: List<String>, selected: Int, accent: Color, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x22FFFFFF))
    ) {
        labels.forEachIndexed { i, label ->
            Box(
                Modifier
                    .weight(1f)
                    .background(if (i == selected) accent.copy(alpha = 0.85f) else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label, color = LABEL, fontSize = 12.sp,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1
                )
            }
        }
    }
}

/** A small rounded text button, so rows of actions fit without wrapping. */
@Composable
private fun SmallButton(label: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                when {
                    !enabled -> Color(0x14FFFFFF)
                    danger -> Color(0x55FF5252)
                    else -> Color(0x3390CAF9)
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(label, color = if (enabled) LABEL else Color(0xFF777780), fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ObjectList(vm: VisualizerViewModel, onEditOnScreen: () -> Unit) {
    val scene = vm.scene
    if (scene.objects.isEmpty()) {
        Text("Nothing on screen yet. Add something below.", color = SUBTLE, fontSize = 12.sp)
    }
    scene.objects.forEach { ob ->
        val selected = ob.id == scene.selectedId
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Color(0x44FFFFFF) else Color(0x14FFFFFF))
                .clickable { vm.select(ob.id) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                ob.name,
                color = if (ob.visible) LABEL else Color(0xFF8A8A92),
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            Text(if (ob.visible) "visible" else "hidden", color = SUBTLE, fontSize = 11.sp)
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.addStar() }) { Text("+ Star") }
        Button(onClick = { vm.addSun() }) { Text("+ Sun") }
        Button(onClick = { vm.addBoxBars() }) { Text("+ Box bars") }
        Button(onClick = { vm.addFreeBars() }) { Text("+ Free bars") }
        Button(onClick = { vm.addAppUi() }) { Text("+ App UI") }
        Button(onClick = { vm.addSamsungNotes() }) { Text("+ Samsung Notes toolbar") }
    }
    Spacer(Modifier.height(6.dp))
    Button(onClick = onEditOnScreen, enabled = scene.objects.isNotEmpty()) { Text("Edit on screen (drag objects)") }
    val sel = scene.selected
    if (sel != null) {
        Spacer(Modifier.height(6.dp))
        Text("Selected: ${sel.name}", color = SUBTLE, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { vm.toggleVisible(sel.id) }) { Text(if (sel.visible) "Hide" else "Show") }
            TextButton(onClick = { vm.duplicateSelected() }) { Text("Duplicate") }
            TextButton(onClick = { vm.moveSelected(1) }) { Text("Bring forward") }
            TextButton(onClick = { vm.moveSelected(-1) }) { Text("Send back") }
            TextButton(onClick = { vm.resetSelected() }) { Text("Reset") }
            TextButton(onClick = { vm.deleteSelected() }) { Text("Delete", color = Color(0xFFFF8A80)) }
        }
    }
}

/** One control. [key] is normally the setting's own key; for a single bar it is e.g. "fb.color#3". */
@Composable
private fun ParamControl(
    p: Param, s: Settings, vm: VisualizerViewModel, onPickImage: (String) -> Unit, key: String = p.key,
    compact: Boolean = false
) {
    when (p) {
        is Param.Num -> if (compact) CompactNum(p, s.num(key)) { vm.setNum(key, it) } else NumControl(p, s.num(key)) { vm.setNum(key, it) }
        is Param.Choice -> if (compact) {
            CompactChoice(p, s.choice(key)) { vm.setNum(key, it.toFloat()) }
        } else {
            ChoiceControl(p, s.choice(key)) { vm.setNum(key, it.toFloat()) }
        }
        is Param.Toggle -> ToggleControl(p.label, s.flag(key)) { vm.setNum(key, if (it) 1f else 0f) }
        is Param.ColorPick -> ColorControl(p, key, s.color(key)) { vm.setColor(key, it) }
        is Param.ImageSlot -> ImageControl(p, key, s.image(key), onPickImage) { vm.clearImage(key) }
        is Param.TextInput -> TextControl(p.label, s.text(key)) { vm.setText(key, it) }
    }
}

@Composable
private fun TextControl(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = LABEL, fontSize = 12.sp, modifier = Modifier.width(70.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier
                .weight(1f)
                .background(Color(0x33FFFFFF), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

/** One-line version of [NumControl]: label, slider and typed number side by side. */
@Composable
private fun CompactNum(p: Param.Num, value: Float, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(92.dp)) {
            Text(p.label, color = LABEL, fontSize = 11.sp, lineHeight = 12.sp, maxLines = 2)
            if (p.unit.isNotBlank()) Text(p.unit.trim(), color = SUBTLE, fontSize = 9.sp, maxLines = 1)
        }
        Slider(
            value = value.coerceIn(p.min, p.max),
            onValueChange = onChange,
            valueRange = p.min..p.max,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp)
        )
        NumberField(p, value, onChange, 62.dp)
    }
}

/** One-line version of [ChoiceControl]: label on the left, options scroll on the right. */
@Composable
private fun CompactChoice(p: Param.Choice, value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(p.label, color = LABEL, fontSize = 11.sp, lineHeight = 12.sp, maxLines = 2, modifier = Modifier.width(92.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            p.options.forEachIndexed { i, option ->
                FilterChip(selected = value == i, onClick = { onChange(i) }, label = { Text(option, fontSize = 11.sp) })
            }
        }
    }
}

/** A slider plus a box where an exact number can be typed. */
@Composable
private fun NumControl(p: Param.Num, value: Float, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(p.label, color = LABEL, fontSize = 12.sp, modifier = Modifier.weight(1f))
            NumberField(p, value, onChange)
            if (p.unit.isNotEmpty()) {
                Text(p.unit, color = SUBTLE, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
            }
        }
        Slider(
            value = value.coerceIn(p.min, p.max),
            onValueChange = onChange,
            valueRange = p.min..p.max
        )
    }
}

@Composable
private fun NumberField(p: Param.Num, value: Float, onCommit: (Float) -> Unit, width: Dp = 76.dp) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val fmt = "%.${p.decimals}f"

    fun commit() {
        val v = text.replace(',', '.').toFloatOrNull()
        if (v != null) onCommit(v.coerceIn(p.min, p.max))
    }

    BasicTextField(
        value = if (focused) text else fmt.format(value),
        onValueChange = { text = it },
        singleLine = true,
        textStyle = TextStyle(color = Color.White, fontSize = 13.sp, textAlign = TextAlign.End),
        cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(
            // The plain number keypad has no minus sign on many keyboards.
            keyboardType = if (p.min < 0f) KeyboardType.Text else KeyboardType.Decimal,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = {
            commit()
            focus.clearFocus()
        }),
        modifier = Modifier
            .width(width)
            .background(Color(0x33FFFFFF), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .onFocusChanged { state ->
                if (state.isFocused && !focused) text = fmt.format(value)
                if (!state.isFocused && focused) commit()
                focused = state.isFocused
            }
    )
}

@Composable
private fun ToggleControl(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = LABEL, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChoiceControl(p: Param.Choice, value: Int, onChange: (Int) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Text(p.label, color = LABEL, fontSize = 12.sp)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            p.options.forEachIndexed { i, option ->
                FilterChip(
                    selected = value == i,
                    onClick = { onChange(i) },
                    label = { Text(option, fontSize = 12.sp) }
                )
            }
        }
    }
}

private val SWATCHES = listOf(
    0xFFFFFFFF, 0xFFFFE8A3, 0xFFFFC107, 0xFFFF7043, 0xFFFF1744, 0xFFFF4081,
    0xFFB388FF, 0xFF448AFF, 0xFF18FFFF, 0xFF69F0AE, 0xFF76FF03, 0xFF000000
).map { it.toInt() }

@Composable
private fun ColorControl(p: Param.ColorPick, key: String, argb: Int, onChange: (Int) -> Unit) {
    var open by rememberSaveable(key) { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { open = !open }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(p.label, color = LABEL, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Box(
            Modifier
                .size(28.dp)
                .background(Color(argb), CircleShape)
                .border(1.dp, Color.White, CircleShape)
        )
    }
    if (open) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SWATCHES.forEach { sw ->
                Box(
                    Modifier
                        .size(32.dp)
                        .background(Color(sw), CircleShape)
                        .border(1.dp, Color(0x88FFFFFF), CircleShape)
                        .clickable { onChange(sw) }
                )
            }
        }
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(argb, hsv)
        val fromHsv = { h: Float, sat: Float, v: Float ->
            onChange(android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v)))
        }
        Text("Hue", color = SUBTLE, fontSize = 11.sp)
        Slider(value = hsv[0], onValueChange = { fromHsv(it, hsv[1], hsv[2]) }, valueRange = 0f..360f)
        Text("Saturation", color = SUBTLE, fontSize = 11.sp)
        Slider(value = hsv[1], onValueChange = { fromHsv(hsv[0], it, hsv[2]) }, valueRange = 0f..1f)
        Text("Brightness", color = SUBTLE, fontSize = 11.sp)
        Slider(value = hsv[2], onValueChange = { fromHsv(hsv[0], hsv[1], it) }, valueRange = 0f..1f)
    }
}

@Composable
private fun ImageControl(
    p: Param.ImageSlot, key: String, path: String?, onPick: (String) -> Unit, onClear: () -> Unit
) {
    ImageStore.version.intValue // re-read when a background load finishes, so the thumbnail appears
    val img = ImageStore.get(path)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(48.dp)
                .background(Color(0xFF333333), RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (img != null) {
                Image(bitmap = img, contentDescription = null, modifier = Modifier.fillMaxSize().padding(2.dp))
            }
        }
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 10.dp)
        ) {
            Text(p.label, color = LABEL, fontSize = 12.sp)
            Text(if (path == null) "Using the default shape" else "Custom image", color = SUBTLE, fontSize = 11.sp)
        }
        TextButton(onClick = { onPick(key) }) { Text("Choose") }
        if (path != null) TextButton(onClick = onClear) { Text("Clear") }
    }
}

@Composable
private fun MeterRow(label: String, vm: VisualizerViewModel, color: Color, read: (AudioAnalyzer) -> Float) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = LABEL, fontSize = 12.sp, modifier = Modifier.width(68.dp))
        Canvas(
            Modifier
                .weight(1f)
                .height(8.dp)
        ) {
            vm.frameTick.intValue
            val r = CornerRadius(size.height / 2f)
            drawRoundRect(color = Color(0x33FFFFFF), cornerRadius = r)
            val w = size.width * read(vm.analyzer).coerceIn(0f, 1f)
            if (w > 0f) drawRoundRect(color = color, size = Size(w, size.height), cornerRadius = r)
        }
    }
}

private fun formatTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
