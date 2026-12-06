@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.musicvisualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        Registry.modes.getValue(s.mode).forEachIndexed { index, section ->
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
        if (s.mode == Mode.UI) {
            AccentCard(Color(0xFF26A69A), "${sel.name}: tools & tips", "${sel.id}-uitools", false) {
                Text(
                    "To build any app's UI: put a screenshot in \"Reference screenshot\", press the button below, " +
                        "then add elements on top. Use built-in icons, shapes and text, or a \"Piece of screenshot\" " +
                        "to make a part of the screenshot itself move. Your own PNGs work in every element.",
                    color = SUBTLE, fontSize = 11.sp
                )
                Button(onClick = { vm.matchFrameToScreenshot() }, enabled = s.image("ui.ref") != null) {
                    Text("Make the frame match the screenshot's shape")
                }
                Button(onClick = onEditOnScreen) { Text("Edit on screen") }
            }
            AccentCard(Color(0xFFEC407A), "${sel.name}: single element", "${sel.id}-element", true) {
                SingleElement(vm, s, onPickImage)
            }
        }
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

/** Adding, choosing and customizing the elements of an App UI. */
@Composable
private fun SingleElement(vm: VisualizerViewModel, s: Settings, onPickImage: (String) -> Unit) {
    val n = s.num("ui.count").roundToInt().coerceIn(0, MAX_ELEMENTS)
    Text("Add:", color = SUBTLE, fontSize = 11.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Registry.elementKinds.forEachIndexed { kind, name ->
            Button(onClick = { vm.addElement(kind) }) { Text("+ $name", fontSize = 12.sp) }
        }
    }
    if (n == 0) {
        Text("No elements yet.", color = SUBTLE, fontSize = 12.sp)
        return
    }
    val i = vm.selectedBar.coerceIn(0, n - 1)
    fun k(name: String) = BarLayout.key(name, i)
    val kind = s.choice(k("el.kind"))

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { vm.selectElement(i - 1) }, enabled = i > 0) { Text("◀") }
        Text(
            "Element ${i + 1} of $n: ${Registry.elementKinds.getOrElse(kind) { "?" }}" +
                (if (kind == 0) " (${IconLib.names.getOrElse(s.choice(k("el.icon"))) { "?" }})" else ""),
            color = LABEL, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { vm.selectElement(i + 1) }, enabled = i < n - 1) { Text("▶") }
    }
    if (n > 1) {
        NumControl(Param.Num("ui.element", "Element number", 1f, n.toFloat(), 1f), (i + 1).toFloat()) {
            vm.selectElement(it.roundToInt() - 1)
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton(onClick = { vm.duplicateElement(i) }) { Text("Duplicate") }
        TextButton(onClick = { vm.moveElement(i, 1) }, enabled = i < n - 1) { Text("Bring forward") }
        TextButton(onClick = { vm.moveElement(i, -1) }, enabled = i > 0) { Text("Send back") }
        TextButton(onClick = { vm.deleteElement(i) }) { Text("Delete", color = Color(0xFFFF8A80)) }
    }
    if (kind == 5) {
        Text(
            "A piece stays where it is in the screenshot and reacts there. Set its edges below " +
                "(in % of the screenshot). Needs a reference screenshot.",
            color = SUBTLE, fontSize = 11.sp
        )
    }
    Registry.perElement.forEach { p ->
        val shown = when (p.key) {
            "el.icon", "el.stroke" -> kind == 0
            "el.text", "el.bold" -> kind == 4
            "el.cropL", "el.cropT", "el.cropR", "el.cropB", "el.cover" -> kind == 5
            "el.coverColor" -> kind == 5 && s.flag(k("el.cover"))
            "el.image", "el.tint", "el.color", "el.x", "el.y", "el.size" -> kind != 5
            "el.h" -> kind == 2 || kind == 3 || kind == 4
            "el.corner" -> kind == 2
            "el.freq" -> s.choice(k("el.follow")) == 5
            "el.glowColor" -> s.num(k("el.glow")) > 0f
            "el.activeColor" -> s.flag(k("el.activeOn"))
            "el.activeOn" -> kind != 5
            else -> true
        }
        if (shown) ParamControl(p, s, vm, onPickImage, k(p.key))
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
    p: Param, s: Settings, vm: VisualizerViewModel, onPickImage: (String) -> Unit, key: String = p.key
) {
    when (p) {
        is Param.Num -> NumControl(p, s.num(key)) { vm.setNum(key, it) }
        is Param.Toggle -> ToggleControl(p.label, s.flag(key)) { vm.setNum(key, if (it) 1f else 0f) }
        is Param.Choice -> ChoiceControl(p, s.choice(key)) { vm.setNum(key, it.toFloat()) }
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
private fun NumberField(p: Param.Num, value: Float, onCommit: (Float) -> Unit) {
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
            .width(76.dp)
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
