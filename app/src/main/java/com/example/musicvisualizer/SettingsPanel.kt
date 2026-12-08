@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.musicvisualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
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

/** Everything inside the floating settings panel: four cards, most of them with tabs to keep scrolling short. */
@Composable
fun PanelBody(
    vm: VisualizerViewModel,
    onOpenFile: () -> Unit,
    onToggleCapture: () -> Unit,
    onPickImage: (String) -> Unit,
    onEditOnScreen: () -> Unit
) {
    val scene = vm.scene

    AccentCard(Color(0xFF00BFA5), "Music", "source", true) {
        SourceBlock(vm, onOpenFile, onToggleCapture)
    }

    AccentCard(Color(0xFFFFC107), "Objects", "objects", true) {
        ObjectList(vm, onEditOnScreen, onPickImage)
    }

    val sel = scene.selected
    if (sel != null && scene.selectedGroupId == 0) {
        when (sel.settings.mode) {
            Mode.UI -> AppUiPanel(vm, sel, onPickImage, onEditOnScreen)
            else -> ObjectTabsCard(vm, sel, onPickImage, onEditOnScreen)
        }
    }

    AccentCard(Color(0xFF9575CD), "Background, levels & panel", "global", false) {
        var tab by PanelMemory.int("global-tab", 0)
        TabChips(listOf("Background", "Audio levels", "Panel"), tab, Color(0xFF9575CD)) { tab = it }
        when (tab) {
            0 -> {
                Registry.global.forEach { section ->
                    section.params.forEach { ParamControl(it, scene.background, vm, onPickImage, compact = true) }
                }
                SmallButton("Reset background") { vm.resetBackground() }
            }
            1 -> {
                MeterRow("Bass", vm, Color(0xFFFF6B3D)) { it.bass }
                MeterRow("Mid", vm, Color(0xFF3DDC84)) { it.mid }
                MeterRow("High", vm, Color(0xFF4DA3FF)) { it.high }
                MeterRow("Loudness", vm, Color.White) { it.loudness }
                MeterRow("Beat", vm, Color(0xFFFFD54F)) { it.beat }
                Registry.levels.forEach { ParamControl(it, scene.background, vm, onPickImage, compact = true) }
                Text(
                    "Contrast changes Bass, Mid, High and Loudness for every object. Watch the meters while adjusting.",
                    color = SUBTLE, fontSize = 11.sp
                )
            }
            else -> {
                CompactNum(Param.Num("panel.opacity", "Panel opacity", 0.3f, 1f, 0.85f, "", 2), scene.panelOpacity) {
                    vm.setPanelOpacity(it)
                }
                Text("Tap the picture behind the panel to hide or show it.", color = SUBTLE, fontSize = 11.sp)
            }
        }
    }
}

/** Which settings sections go in which tab, per object type. Sections not listed land in a "More" tab. */
private val STAR_TABS = listOf(
    "Look" to listOf("Appearance", "Glow & beat"),
    "Place" to listOf("Size & position"),
    "Rays" to listOf("Rays (optional)", "Ray shape", "Ray image", "Ray motion"),
    "React" to listOf("Audio response"),
)
private val BAR_TABS = listOf(
    "Layout" to listOf("Bar layout", "Box: bars", "Box: corners (free distort)", "Free bars: all bars"),
    "Look" to listOf("Look", "Curve", "Custom image"),
    "React" to listOf("Audio response"),
    "One bar" to emptyList(),
)

/** The selected Star/Sun or Bars object: one card, its settings split into tabs. */
@Composable
private fun ObjectTabsCard(
    vm: VisualizerViewModel, sel: SceneObject, onPickImage: (String) -> Unit, onEditOnScreen: () -> Unit
) {
    val s = sel.settings
    val sections = Registry.modes.getValue(s.mode)
    val base = if (s.mode == Mode.BARS) BAR_TABS else STAR_TABS
    val listed = base.flatMap { it.second }.toSet()
    val extra = sections.filter { it.title !in listed }.map { it.title }
    val tabs = if (extra.isEmpty()) base else base + ("More" to extra)
    val accent = if (s.mode == Mode.BARS) Color(0xFF4DA3FF) else Color(0xFFFF8A3D)

    AccentCard(accent, sel.name, "${sel.id}-tabs", true) {
        var tab by PanelMemory.int("${sel.id}-tab", 0)
        val t = tab.coerceIn(0, tabs.size - 1)
        TabChips(tabs.map { it.first }, t, accent) { tab = it }
        val (name, titles) = tabs[t]
        if (s.mode == Mode.BARS && name == "One bar") {
            SingleBar(vm, s, onPickImage, onEditOnScreen)
        } else {
            var first = true
            titles.forEach { title ->
                val section = sections.firstOrNull { it.title == title } ?: return@forEach
                if (!section.isShown(s)) return@forEach
                if (!first || titles.size > 1) {
                    Text(
                        title, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = if (first) 0.dp else 8.dp, bottom = 2.dp)
                    )
                }
                first = false
                section.params.forEach { ParamControl(it, s, vm, onPickImage, compact = true) }
            }
        }
    }
}

/** A collapsible card with a coloured header and a softly tinted body. */
@Composable
private fun AccentCard(
    accent: Color, title: String, id: String, startOpen: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    var open by PanelMemory.flag("card-$id", startOpen)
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
        ThinSlider(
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
            SmallButton("−10 s") { vm.skip(-10_000L) }
            Spacer(Modifier.width(6.dp))
            SmallButton("+10 s") { vm.skip(10_000L) }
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
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallButton("Open file") { onOpenFile() }
        SmallButton(if (vm.isPlaying) "Pause" else "Play", enabled = vm.fileName != null && !vm.capturing) { vm.togglePlay() }
        SmallButton(if (vm.capturing) "Stop capturing" else "Capture other apps") { onToggleCapture() }
    }
    if (vm.fileName != null && !vm.capturing) SeekBlock(vm)
    Registry.playback.forEach { ParamControl(it, vm.scene.background, vm, {}) }
    val status = vm.errorText
        ?: vm.captureNote
        ?: vm.fileName
        ?: "Open an audio file, or capture audio from other apps"
    Text(
        status,
        color = if (vm.errorText != null || vm.captureNoteIsError) Color(0xFFFF8A80) else LABEL,
        fontSize = 12.sp,
        maxLines = 2,
        modifier = Modifier.padding(top = 4.dp)
    )
    vm.imageError?.let {
        Text(it, color = Color(0xFFFF8A80), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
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
        "Changes here affect only the chosen bar; the other tabs apply to all bars.",
        color = SUBTLE, fontSize = 11.sp
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        SmallButton("◀", enabled = j > 0) { vm.selectBar(j - 1) }
        Text(
            "Bar ${j + 1} of $n", color = LABEL, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp)
        )
        SmallButton("▶", enabled = j < n - 1) { vm.selectBar(j + 1) }
    }
    if (n > 1) {
        CompactNum(Param.Num("ui.bar", "Bar number", 1f, n.toFloat(), 1f), (j + 1).toFloat()) {
            vm.selectBar(it.roundToInt() - 1)
        }
    }
    if (free) {
        Registry.perBarPosition.filter { it.key !in Registry.handPlaced }.forEach { p ->
            val value = when (p.key) {
                "fb.x" -> BarLayout.x(s, j, n)
                "fb.y" -> BarLayout.y(s, j)
                else -> s.num(BarLayout.key(p.key, j))
            }
            CompactNum(p as Param.Num, value) { vm.setNum(BarLayout.key(p.key, j), it) }
        }
    }
    Registry.perBar.forEach { p ->
        val shown = when (p.key) {
            "fb.freq" -> s.choice(BarLayout.key("fb.follow", j)) == 1
            "fb.color" -> s.flag(BarLayout.key("fb.ownColor", j))
            else -> true
        }
        if (shown) ParamControl(p, s, vm, onPickImage, BarLayout.key(p.key, j), compact = true)
    }
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (free) SmallButton("Edit on screen") { onEditOnScreen() }
        SmallButton("Reset this bar") { vm.resetBar(j) }
        if (free) SmallButton("All bars in a row") { vm.rowAllBars() }
        SmallButton("Reset all bars", danger = true) { vm.resetAllBars() }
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
        var tab by PanelMemory.int("${sel.id}-setuptab", 0)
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

    var tab by PanelMemory.int("${sel.id}-eltab", 0)
    TabChips(ELEMENT_TABS, tab, Color(0xFFEC407A)) { tab = it }
    Registry.perElement.forEach { p ->
        if (elementTab(p.key) != tab) return@forEach
        val shown = when (p.key) {
            "el.icon", "el.stroke" -> kind == 0
            "el.text", "el.bold" -> kind == 4
            "el.cropL", "el.cropT", "el.cropR", "el.cropB", "el.cover" -> kind == 5
            "el.coverColor" -> kind == 5 && s.flag(k("el.cover"))
            "el.image", "el.color", "el.size", "el.activeOn" -> kind != 5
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
internal fun TabChips(labels: List<String>, selected: Int, accent: Color, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x22FFFFFF))
    ) {
        labels.forEachIndexed { i, label ->
            Box(
                Modifier
                    .weight(1f)
                    .background(if (i == selected) accent.copy(alpha = 0.85f) else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label, color = LABEL, fontSize = 9.sp, lineHeight = 11.sp,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1
                )
            }
        }
    }
}

/** A small rounded text button, so rows of actions fit without wrapping. */
@Composable
internal fun SmallButton(
    label: String, enabled: Boolean = true, danger: Boolean = false, selected: Boolean = false, onClick: () -> Unit
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    !enabled -> Color(0x14FFFFFF)
                    selected -> Color(0xCC4DA3FF)
                    danger -> Color(0x55FF5252)
                    else -> Color(0x3390CAF9)
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            label, color = if (enabled) LABEL else Color(0xFF777780), fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

/** The layer list: groups and objects (front-most on top) and the add buttons. Long-press a name for its actions. */
@Composable
private fun ObjectList(vm: VisualizerViewModel, onEditOnScreen: () -> Unit, onPickImage: (String) -> Unit) {
    val scene = vm.scene
    val pick = vm.groupPick
    // Renaming: which group (true) or object (false) and the text being typed.
    var renaming by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var renameText by remember { mutableStateOf("") }
    val startRename: (Boolean, Int, String) -> Unit = { isGroup, id, name -> renaming = isGroup to id; renameText = name }

    if (scene.objects.isEmpty()) {
        Text("Nothing on screen yet. Add something below.", color = SUBTLE, fontSize = 12.sp)
    }
    // Front-most object on top of the list, like layers in a photo editor. A group's header comes before its members.
    var lastGroup = -1
    scene.objects.asReversed().forEach { ob ->
        val g = scene.group(ob.groupId)
        if (g != null && g.id != lastGroup) GroupRow(vm, g, pick, startRename)
        lastGroup = ob.groupId
        if (g != null && !PanelMemory.flag("group-open-${g.id}", true).value) return@forEach
        ObjectRow(vm, ob, indent = g != null, pick, startRename)
    }

    val target = renaming
    if (target != null) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            fun commit() {
                if (target.first) vm.renameGroup(target.second, renameText) else vm.renameObject(target.second, renameText)
                renaming = null
            }
            BasicTextField(
                value = renameText,
                onValueChange = { renameText = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                modifier = Modifier
                    .weight(1f)
                    .background(Color(0x33FFFFFF), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Spacer(Modifier.width(6.dp))
            SmallButton("OK") { commit() }
            Spacer(Modifier.width(4.dp))
            SmallButton("Cancel") { renaming = null }
        }
    }

    if (pick != null) {
        Text("Tick the objects that go into the new group.", color = SUBTLE, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        ButtonRow {
            SmallButton("Make group (${pick.size})", enabled = pick.isNotEmpty()) { vm.makeGroup() }
            SmallButton("Cancel") { vm.cancelGroupPick() }
        }
        return
    }

    ButtonRow {
        Text("Add", color = SUBTLE, fontSize = 9.sp)
        SmallButton("+ Sun") { vm.addSun() }
        SmallButton("+ Box bars") { vm.addBoxBars() }
        SmallButton("+ Trace from picture") { onPickImage(TRACE_SLOT) }
        if (scene.selected != null || scene.selectedGroup != null) SmallButton("Edit on screen") { onEditOnScreen() }
    }
    Text("Long-press (or right-click) a name for rename, group, front/back, duplicate, reset and delete.", color = SUBTLE, fontSize = 9.sp)
}

/** A horizontally scrolling row of small buttons. */
@Composable
private fun ButtonRow(content: @Composable () -> Unit) {
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) { content() }
}

/** Tap, long-press and right-click on a layer row. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.layerClicks(onClick: () -> Unit, onMenu: () -> Unit): Modifier = this
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && e.buttons.isSecondaryPressed) {
                    e.changes.forEach { it.consume() }
                    onMenu()
                }
            }
        }
    }
    .combinedClickable(onClick = onClick, onLongClick = onMenu)

/** One entry of a layer's long-press menu. */
@Composable
private fun MenuEntry(label: String, danger: Boolean = false, onClick: () -> Unit) {
    androidx.compose.material3.DropdownMenuItem(
        text = { Text(label, fontSize = 12.sp, color = if (danger) Color(0xFFFF8A80) else Color.White) },
        onClick = onClick,
        modifier = Modifier.height(32.dp)
    )
}

@Composable
private fun GroupRow(vm: VisualizerViewModel, g: SceneGroup, pick: Set<Int>?, startRename: (Boolean, Int, String) -> Unit) {
    val scene = vm.scene
    var open by PanelMemory.flag("group-open-${g.id}", true)
    var menu by remember { mutableStateOf(false) }
    val members = scene.members(g.id)
    val selected = scene.selectedGroupId == g.id
    val ticked = pick != null && members.all { it.id in pick }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 1.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Color(0x66FFC107) else Color(0x22FFC107))
                .layerClicks(
                    onClick = {
                        if (pick != null) members.forEach { if ((it.id in pick) == ticked) vm.togglePick(it.id) } else vm.selectGroup(g.id)
                    },
                    onMenu = { if (pick == null) { vm.selectGroup(g.id); menu = true } }
                )
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (open) "▾" else "▸", color = LABEL, fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { open = !open }
                    .padding(horizontal = 6.dp)
            )
            if (pick != null) Text(if (ticked) "☑ " else "☐ ", color = LABEL, fontSize = 13.sp)
            Text(
                "${g.name}  (${members.size})",
                color = if (g.visible) LABEL else Color(0xFF8A8A92),
                fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            VisibleChip(g.visible) { vm.toggleGroupVisible(g.id) }
        }
        androidx.compose.material3.DropdownMenu(
            expanded = menu, onDismissRequest = { menu = false },
            modifier = Modifier.background(Color(0xFF26262E))
        ) {
            MenuEntry("Rename") { menu = false; startRename(true, g.id, g.name) }
            MenuEntry("Duplicate") { menu = false; vm.duplicateGroup(g.id) }
            MenuEntry("Front") { menu = false; vm.moveGroup(g.id, 1) }
            MenuEntry("Back") { menu = false; vm.moveGroup(g.id, -1) }
            MenuEntry("Ungroup") { menu = false; vm.ungroup(g.id) }
            MenuEntry("Delete group", danger = true) { menu = false; vm.deleteGroup(g.id) }
        }
    }
}

@Composable
private fun ObjectRow(vm: VisualizerViewModel, ob: SceneObject, indent: Boolean, pick: Set<Int>?, startRename: (Boolean, Int, String) -> Unit) {
    val scene = vm.scene
    val selected = ob.id == scene.selectedId && scene.selectedGroupId == 0
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(start = if (indent) 18.dp else 0.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 1.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Color(0x44FFFFFF) else Color(0x14FFFFFF))
                .layerClicks(
                    onClick = { if (pick != null) vm.togglePick(ob.id) else vm.select(ob.id) },
                    onMenu = { if (pick == null) { vm.select(ob.id); menu = true } }
                )
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (pick != null) Text(if (ob.id in pick) "☑ " else "☐ ", color = LABEL, fontSize = 13.sp)
            Text(
                ob.name,
                color = if (ob.visible) LABEL else Color(0xFF8A8A92),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            VisibleChip(ob.visible) { vm.toggleVisible(ob.id) }
        }
        androidx.compose.material3.DropdownMenu(
            expanded = menu, onDismissRequest = { menu = false },
            modifier = Modifier.background(Color(0xFF26262E))
        ) {
            MenuEntry("Rename") { menu = false; startRename(false, ob.id, ob.name) }
            MenuEntry("Group…") { menu = false; vm.startGroupPick() }
            MenuEntry("Front") { menu = false; vm.moveSelected(1) }
            MenuEntry("Back") { menu = false; vm.moveSelected(-1) }
            MenuEntry("Duplicate") { menu = false; vm.duplicateSelected() }
            MenuEntry("Reset") { menu = false; vm.resetSelected() }
            MenuEntry("Delete", danger = true) { menu = false; vm.deleteSelected() }
        }
    }
}

@Composable
private fun VisibleChip(visible: Boolean, onClick: () -> Unit) {
    Text(
        if (visible) "shown" else "hidden",
        color = if (visible) SUBTLE else Color(0xFFFF8A80),
        fontSize = 10.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 1.dp)
    )
}

/** One control. [key] is normally the setting's own key; for a single bar it is e.g. "fb.color#3". */
@Composable
private fun ParamControl(
    p: Param, s: Settings, vm: VisualizerViewModel, onPickImage: (String) -> Unit, key: String = p.key,
    compact: Boolean = false
) {
    if (p.key in Registry.handPlaced) return // placed by dragging on screen instead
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
        ThinSlider(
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
            p.options.forEachIndexed { i, option -> SmallButton(option, selected = value == i) { onChange(i) } }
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
        ThinSlider(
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
            p.options.forEachIndexed { i, option -> SmallButton(option, selected = value == i) { onChange(i) } }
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
        ThinSlider(value = hsv[0], onValueChange = { fromHsv(it, hsv[1], hsv[2]) }, valueRange = 0f..360f)
        Text("Saturation", color = SUBTLE, fontSize = 11.sp)
        ThinSlider(value = hsv[1], onValueChange = { fromHsv(hsv[0], it, hsv[2]) }, valueRange = 0f..1f)
        Text("Brightness", color = SUBTLE, fontSize = 11.sp)
        ThinSlider(value = hsv[2], onValueChange = { fromHsv(hsv[0], hsv[1], it) }, valueRange = 0f..1f)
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

/**
 * Remembers which cards are open and which tabs are chosen while the panel is hidden, so the panel comes back
 * exactly as it was left. (Compose forgets state of hidden parts of the screen, so it is kept here instead.)
 */
object PanelMemory {
    private val values = androidx.compose.runtime.mutableStateMapOf<String, Int>()

    fun int(key: String, default: Int): androidx.compose.runtime.MutableState<Int> =
        object : androidx.compose.runtime.MutableState<Int> {
            override var value: Int
                get() = values[key] ?: default
                set(v) { values[key] = v }
            override fun component1(): Int = value
            override fun component2(): (Int) -> Unit = { value = it }
        }

    fun flag(key: String, default: Boolean): androidx.compose.runtime.MutableState<Boolean> =
        object : androidx.compose.runtime.MutableState<Boolean> {
            override var value: Boolean
                get() = (values[key] ?: if (default) 1 else 0) == 1
                set(v) { values[key] = if (v) 1 else 0 }
            override fun component1(): Boolean = value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
}

/**
 * A thin slider (2 dp track, small knob) that takes little room in the panel. Tap or drag sideways to set it;
 * vertical drags still scroll the panel.
 */
@Composable
internal fun ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val change by androidx.compose.runtime.rememberUpdatedState(onValueChange)
    val finished by androidx.compose.runtime.rememberUpdatedState(onValueChangeFinished)
    val range by androidx.compose.runtime.rememberUpdatedState(valueRange)
    val knob = 6.dp
    fun valueAt(x: Float, width: Float, knobPx: Float): Float {
        val t = ((x - knobPx) / max(1f, width - 2f * knobPx)).coerceIn(0f, 1f)
        return range.start + t * (range.endInclusive - range.start)
    }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(18.dp)
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    change(valueAt(it.x, size.width.toFloat(), knob.toPx()))
                    finished?.invoke()
                })
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { change(valueAt(it.x, size.width.toFloat(), knob.toPx())) },
                    onDragEnd = { finished?.invoke() },
                    onDragCancel = { finished?.invoke() },
                    onHorizontalDrag = { ch, _ ->
                        ch.consume()
                        change(valueAt(ch.position.x, size.width.toFloat(), knob.toPx()))
                    }
                )
            }
    ) {
        val k = knob.toPx()
        val y = size.height / 2f
        val span = (valueRange.endInclusive - valueRange.start).takeIf { it != 0f } ?: 1f
        val t = ((value - valueRange.start) / span).coerceIn(0f, 1f)
        val x = k + t * (size.width - 2f * k)
        val track = 2.dp.toPx()
        drawLine(Color(0x55FFFFFF), Offset(k, y), Offset(size.width - k, y), strokeWidth = track)
        drawLine(Color(0xFF4DA3FF), Offset(k, y), Offset(x, y), strokeWidth = track)
        drawCircle(Color.White, radius = k, center = Offset(x, y))
    }
}
