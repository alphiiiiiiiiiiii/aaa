package com.example.musicvisualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.min

// ------------------------------------------------------------------ Editor look (Studio layout)
// Neutral dark greys with one blue accent; values and the playhead are blue, like pro compositing apps.

internal val ED_BG = Color(0xFF1B1B1B)       // app background and gaps between panels
internal val ED_PANEL = Color(0xFF232323)    // panel body
internal val ED_HEAD = Color(0xFF2A2A2A)     // panel title bars, column headers
internal val ED_ROW = Color(0xFF262626)      // alternating rows
internal val ED_LINE = Color(0xFF141414)     // dividers
internal val ED_TEXT = Color(0xFFD4D4D4)
internal val ED_SUB = Color(0xFF8E8E8E)
internal val ED_ACCENT = Color(0xFF2D8CEB)   // blue: values, playhead, selection
internal val ED_SELECT = Color(0xFF34404F)   // selected row
internal val ED_KEY = Color(0xFFE8E8E8)      // keyframe diamonds

/** Flat small button used everywhere in the editor. */
@Composable
internal fun EdButton(label: String, enabled: Boolean = true, danger: Boolean = false, accent: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp))
            .background(when { !enabled -> Color(0xFF2B2B2B); danger -> Color(0xFF5A2A2A); accent -> ED_ACCENT; else -> Color(0xFF353535) })
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) { Text(label, color = if (enabled) Color.White else ED_SUB, fontSize = 12.sp, maxLines = 1) }
}

/** Panel title like "Project ≡": underlined when it is the active tab. */
@Composable
internal fun PanelTab(label: String, active: Boolean, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 5.dp)) {
        Text(label, color = if (active) ED_TEXT else ED_SUB, fontSize = 12.sp)
        Box(Modifier.width(if (active) 28.dp else 0.dp).height(1.5.dp).background(if (active) ED_TEXT else Color.Transparent))
    }
}

/** Title bar of a panel with optional tabs on the left and anything on the right. */
@Composable
internal fun PanelBar(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp).background(ED_HEAD).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

/** Collapsible section header (right column: Align, Audio, Effects & Presets, Lyrics). */
@Composable
internal fun SectionBar(label: String, open: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp).background(ED_HEAD).clickable(onClick = onClick).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(if (open) "twirlOpen" else "twirl", 10.dp, ED_SUB)
        Text("  $label", color = ED_TEXT, fontSize = 12.sp)
    }
}

// ------------------------------------------------------------------ menus

/** One menu entry; [checked] = null for plain commands. A label of "-" is a divider. */
internal class MenuEntry(val label: String, val enabled: Boolean = true, val checked: Boolean? = null, val action: () -> Unit = {})

@Composable
internal fun MenuTitle(title: String, entries: () -> List<MenuEntry>) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(title, color = ED_TEXT, fontSize = 12.sp, modifier = Modifier.clickable { open = true }.padding(horizontal = 8.dp, vertical = 6.dp))
        DropdownMenu(open, { open = false }, Modifier.background(Color(0xFF2E2E2E))) {
            entries().forEach { e ->
                if (e.label == "-") Box(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(1.dp).background(Color(0xFF444444)))
                else DropdownMenuItem(
                    text = { Text((if (e.checked == true) "✓  " else if (e.checked == false) "     " else "") + e.label, color = if (e.enabled) ED_TEXT else ED_SUB, fontSize = 13.sp) },
                    onClick = { open = false; e.action() }, enabled = e.enabled, modifier = Modifier.height(36.dp)
                )
            }
        }
    }
}

/** A small dropdown showing [current] (e.g. viewer zoom "Fit", quality "Full", parent layer). */
@Composable
internal fun DropChoice(current: String, options: List<Pair<String, String>>, width: Dp = 76.dp, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.width(width).clip(RoundedCornerShape(3.dp)).background(Color(0xFF1E1E1E)).border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(3.dp))
            .clickable { open = true }.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(current, color = ED_TEXT, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
            Text("▾", color = ED_SUB, fontSize = 10.sp)
        }
        DropdownMenu(open, { open = false }, Modifier.background(Color(0xFF2E2E2E))) {
            options.forEach { (id, label) -> DropdownMenuItem(text = { Text(label, color = ED_TEXT, fontSize = 13.sp) }, onClick = { open = false; onPick(id) }, modifier = Modifier.height(36.dp)) }
        }
    }
}

// ------------------------------------------------------------------ value scrubbing

/**
 * A blue number you drag left/right to change (fine steps), or tap to type an exact value.
 * [onChange] is called often while dragging; EditorState.edit coalesces those into one undo step.
 */
@Composable
internal fun ScrubValue(value: Float, step: Float, format: (Float) -> String = ::fmtValue, width: Dp = 56.dp, onChange: (Float) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    var acc by remember { mutableStateOf(0f) }
    Text(format(value), color = ED_ACCENT, fontSize = 12.sp, maxLines = 1,
        modifier = Modifier.width(width)
            .pointerInput(step) {
                detectHorizontalDragGestures(onDragStart = { acc = 0f }) { change, dx ->
                    change.consume(); acc += dx
                    val n = (acc / 6f).toInt()
                    if (n != 0) { acc -= n * 6f; onChange(value + n * step) }
                }
            }
            .pointerInput(Unit) { detectTapGestures { typing = true } }
            .padding(vertical = 4.dp))
    if (typing) NumberDialog(value) { v -> typing = false; if (v != null) onChange(v) }
}

internal fun fmtValue(v: Float): String = when {
    kotlin.math.abs(v) >= 1000 -> "%.0f".format(v)
    kotlin.math.abs(v) >= 100 -> "%.1f".format(v)
    else -> "%.2f".format(v)
}

@Composable
internal fun NumberDialog(value: Float, done: (Float?) -> Unit) {
    var text by remember { mutableStateOf(fmtValue(value)) }
    Dialog(onDismissRequest = { done(null) }) {
        Column(Modifier.clip(RoundedCornerShape(8.dp)).background(ED_PANEL).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(text, { text = it }, singleLine = true, textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EdButton("Cancel") { done(null) }
                EdButton("OK", accent = true) { done(text.replace(',', '.').toFloatOrNull()) }
            }
        }
    }
}

/** A modal panel (composition settings, new/open project). */
@Composable
internal fun EditorDialog(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.width(520.dp).clip(RoundedCornerShape(8.dp)).background(ED_PANEL)) {
            PanelBar {
                Text("  $title", color = ED_TEXT, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("✕", color = ED_SUB, modifier = Modifier.clickable(onClick = onClose).padding(8.dp))
            }
            Column(Modifier.padding(12.dp)) { content() }
        }
    }
}

// ------------------------------------------------------------------ glyphs (drawn, so they stay crisp at any size)

@Composable
internal fun Glyph(kind: String, size: Dp, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { drawGlyph(kind, color) }
}

@Composable
internal fun GlyphButton(kind: String, active: Boolean = false, size: Dp = 28.dp, tint: Color = ED_TEXT, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(RoundedCornerShape(4.dp)).background(if (active) ED_ACCENT else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) { Glyph(kind, size * 0.55f, if (active) Color.White else tint) }
}

internal fun DrawScope.drawGlyph(kind: String, c: Color) {
    val w = size.width; val h = size.height; val s = min(w, h)
    val st = Stroke(width = s * 0.1f)
    fun tri(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float) =
        drawPath(Path().apply { moveTo(x0, y0); lineTo(x1, y1); lineTo(x2, y2); close() }, c)
    when (kind) {
        "play" -> tri(w * 0.2f, h * 0.1f, w * 0.9f, h * 0.5f, w * 0.2f, h * 0.9f)
        "pause" -> { drawRect(c, Offset(w * 0.2f, h * 0.12f), Size(w * 0.2f, h * 0.76f)); drawRect(c, Offset(w * 0.6f, h * 0.12f), Size(w * 0.2f, h * 0.76f)) }
        "prev" -> { drawRect(c, Offset(w * 0.12f, h * 0.15f), Size(w * 0.12f, h * 0.7f)); tri(w * 0.88f, h * 0.15f, w * 0.3f, h * 0.5f, w * 0.88f, h * 0.85f) }
        "next" -> { drawRect(c, Offset(w * 0.76f, h * 0.15f), Size(w * 0.12f, h * 0.7f)); tri(w * 0.12f, h * 0.15f, w * 0.7f, h * 0.5f, w * 0.12f, h * 0.85f) }
        "first" -> { drawRect(c, Offset(w * 0.05f, h * 0.15f), Size(w * 0.1f, h * 0.7f)); tri(w * 0.55f, h * 0.15f, w * 0.18f, h * 0.5f, w * 0.55f, h * 0.85f); tri(w * 0.95f, h * 0.15f, w * 0.58f, h * 0.5f, w * 0.95f, h * 0.85f) }
        "last" -> { drawRect(c, Offset(w * 0.85f, h * 0.15f), Size(w * 0.1f, h * 0.7f)); tri(w * 0.45f, h * 0.15f, w * 0.82f, h * 0.5f, w * 0.45f, h * 0.85f); tri(w * 0.05f, h * 0.15f, w * 0.42f, h * 0.5f, w * 0.05f, h * 0.85f) }
        "eye" -> { drawOval(c, Offset(w * 0.05f, h * 0.25f), Size(w * 0.9f, h * 0.5f), style = st); drawCircle(c, s * 0.15f, Offset(w / 2, h / 2)) }
        "eyeOff" -> drawOval(c.copy(alpha = 0.35f), Offset(w * 0.05f, h * 0.25f), Size(w * 0.9f, h * 0.5f), style = st)
        "solo" -> { drawCircle(c, s * 0.4f, Offset(w / 2, h / 2), style = st); drawCircle(c, s * 0.18f, Offset(w / 2, h / 2)) }
        "lock" -> { drawRect(c, Offset(w * 0.2f, h * 0.45f), Size(w * 0.6f, h * 0.45f)); drawArc(c, 180f, 180f, false, Offset(w * 0.3f, h * 0.1f), Size(w * 0.4f, h * 0.6f), style = st) }
        "unlock" -> drawRect(c.copy(alpha = 0.3f), Offset(w * 0.2f, h * 0.45f), Size(w * 0.6f, h * 0.45f), style = st)
        "twirl" -> tri(w * 0.25f, h * 0.15f, w * 0.8f, h * 0.5f, w * 0.25f, h * 0.85f)
        "twirlOpen" -> tri(w * 0.15f, h * 0.25f, w * 0.85f, h * 0.25f, w * 0.5f, h * 0.8f)
        "diamond" -> drawPath(Path().apply { moveTo(w / 2, 0f); lineTo(w, h / 2); lineTo(w / 2, h); lineTo(0f, h / 2); close() }, c)
        "diamondOutline" -> drawPath(Path().apply { moveTo(w / 2, h * 0.1f); lineTo(w * 0.9f, h / 2); lineTo(w / 2, h * 0.9f); lineTo(w * 0.1f, h / 2); close() }, c, style = st)
        "stopwatch" -> { drawCircle(c, s * 0.38f, Offset(w / 2, h * 0.56f), style = st); drawLine(c, Offset(w / 2, h * 0.56f), Offset(w / 2, h * 0.32f), s * 0.1f); drawLine(c, Offset(w * 0.4f, h * 0.08f), Offset(w * 0.6f, h * 0.08f), s * 0.1f) }
        "arrow" -> drawPath(Path().apply { moveTo(w * 0.25f, h * 0.05f); lineTo(w * 0.8f, h * 0.6f); lineTo(w * 0.52f, h * 0.6f); lineTo(w * 0.68f, h * 0.95f); lineTo(w * 0.55f, h); lineTo(w * 0.4f, h * 0.67f); lineTo(w * 0.25f, h * 0.82f); close() }, c)
        "hand" -> { drawRoundRect(c, Offset(w * 0.22f, h * 0.4f), Size(w * 0.56f, h * 0.55f), androidx.compose.ui.geometry.CornerRadius(s * 0.15f)); for (i in 0..3) drawRoundRect(c, Offset(w * (0.22f + i * 0.145f), h * 0.08f), Size(w * 0.11f, h * 0.5f), androidx.compose.ui.geometry.CornerRadius(s * 0.05f)) }
        "zoom" -> { drawCircle(c, s * 0.3f, Offset(w * 0.42f, h * 0.42f), style = st); drawLine(c, Offset(w * 0.63f, h * 0.63f), Offset(w * 0.92f, h * 0.92f), s * 0.14f) }
        "text" -> { drawRect(c, Offset(w * 0.12f, h * 0.1f), Size(w * 0.76f, h * 0.14f)); drawRect(c, Offset(w * 0.43f, h * 0.1f), Size(w * 0.14f, h * 0.8f)) }
        "rect" -> drawRect(c, Offset(w * 0.12f, h * 0.2f), Size(w * 0.76f, h * 0.6f), style = st)
        "ellipse" -> drawOval(c, Offset(w * 0.1f, h * 0.2f), Size(w * 0.8f, h * 0.6f), style = st)
        "star" -> { val p = Path(); for (i in 0 until 10) { val r = if (i % 2 == 0) s * 0.46f else s * 0.2f; val a = Math.PI * (i / 5.0) - Math.PI / 2; val x = w / 2 + r * kotlin.math.cos(a).toFloat(); val y = h / 2 + r * kotlin.math.sin(a).toFloat(); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }; p.close(); drawPath(p, c, style = st) }
        "pen" -> { drawLine(c, Offset(w * 0.15f, h * 0.85f), Offset(w * 0.8f, h * 0.2f), s * 0.16f); tri(w * 0.05f, h * 0.95f, w * 0.12f, h * 0.7f, w * 0.3f, h * 0.88f) }
        "plus" -> { drawLine(c, Offset(w / 2, h * 0.1f), Offset(w / 2, h * 0.9f), s * 0.12f); drawLine(c, Offset(w * 0.1f, h / 2), Offset(w * 0.9f, h / 2), s * 0.12f) }
        "folder" -> { drawRect(c, Offset(w * 0.05f, h * 0.3f), Size(w * 0.9f, h * 0.55f)); drawRect(c, Offset(w * 0.05f, h * 0.18f), Size(w * 0.4f, h * 0.15f)) }
        "comp" -> { drawRect(c, Offset(w * 0.08f, h * 0.2f), Size(w * 0.84f, h * 0.6f), style = st); drawRect(c, Offset(w * 0.3f, h * 0.38f), Size(w * 0.4f, h * 0.24f)) }
        "film" -> { drawRect(c, Offset(w * 0.12f, h * 0.1f), Size(w * 0.76f, h * 0.8f), style = st); for (i in 0..3) { drawRect(c, Offset(w * 0.17f, h * (0.18f + i * 0.18f)), Size(w * 0.1f, h * 0.08f)); drawRect(c, Offset(w * 0.73f, h * (0.18f + i * 0.18f)), Size(w * 0.1f, h * 0.08f)) } }
        "image" -> { drawRect(c, Offset(w * 0.08f, h * 0.15f), Size(w * 0.84f, h * 0.7f), style = st); tri(w * 0.15f, h * 0.78f, w * 0.42f, h * 0.42f, w * 0.65f, h * 0.78f); drawCircle(c, s * 0.08f, Offset(w * 0.7f, h * 0.35f)) }
        "music" -> { drawCircle(c, s * 0.15f, Offset(w * 0.3f, h * 0.78f)); drawLine(c, Offset(w * 0.43f, h * 0.78f), Offset(w * 0.43f, h * 0.12f), s * 0.09f); drawLine(c, Offset(w * 0.43f, h * 0.14f), Offset(w * 0.82f, h * 0.3f), s * 0.12f) }
        "font" -> { tri(w * 0.1f, h * 0.9f, w * 0.5f, h * 0.08f, w * 0.9f, h * 0.9f) }
        "fx" -> { drawRect(c, Offset(w * 0.15f, h * 0.15f), Size(w * 0.12f, h * 0.7f)); drawRect(c, Offset(w * 0.15f, h * 0.15f), Size(w * 0.35f, h * 0.12f)); drawLine(c, Offset(w * 0.55f, h * 0.4f), Offset(w * 0.9f, h * 0.85f), s * 0.1f); drawLine(c, Offset(w * 0.9f, h * 0.4f), Offset(w * 0.55f, h * 0.85f), s * 0.1f) }
        "safe" -> { drawRect(c, Offset(w * 0.05f, h * 0.15f), Size(w * 0.9f, h * 0.7f), style = st); drawRect(c, Offset(w * 0.22f, h * 0.3f), Size(w * 0.56f, h * 0.4f), style = Stroke(s * 0.06f)) }
        "snap" -> { drawArc(c, 0f, 180f, false, Offset(w * 0.15f, h * 0.1f), Size(w * 0.7f, h * 0.7f), style = Stroke(s * 0.16f)); drawRect(c, Offset(w * 0.1f, h * 0.1f), Size(w * 0.2f, h * 0.35f)); drawRect(c, Offset(w * 0.7f, h * 0.1f), Size(w * 0.2f, h * 0.35f)) }
        "marker" -> { drawRect(c, Offset(w * 0.3f, h * 0.1f), Size(w * 0.4f, h * 0.5f)); tri(w * 0.3f, h * 0.6f, w * 0.7f, h * 0.6f, w * 0.5f, h * 0.9f) }
        else -> drawCircle(c, s * 0.3f, Offset(w / 2, h / 2))
    }
}
