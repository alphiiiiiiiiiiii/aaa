package com.example.musicvisualizer

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

/**
 * The settings panel's look in one place: colours, shapes and text sizes, plus the small basic controls
 * (button, tabs, slider, switch, check box, chevron, eye) that every card is built from.
 * Change the look here, not in the cards. (A later Skin engine can swap these values.)
 */
object PanelStyle {
    val Text = Color(0xFFECECF1)
    val Subtle = Color(0xFF9A9AA6)
    val Disabled = Color(0xFF55555E)
    val PanelBg = Color(0xFF101014)
    val Card = Color(0xFF18181E)
    val Raised = Color(0xFF23232B)
    val Control = Color(0x12FFFFFF)
    val ControlBorder = Color(0x1AFFFFFF)
    val Hairline = Color(0x12FFFFFF)
    val Accent = Color(0xFF5AA9FF)
    val OnAccent = Color(0xFF07111F)
    val Danger = Color(0xFFFF6B6B)

    val Pill = RoundedCornerShape(50)
    val CardShape = RoundedCornerShape(12.dp)
    val FieldShape = RoundedCornerShape(6.dp)

    val Body = 11.sp
    val Small = 10.sp
    val Tiny = 9.sp
}

/** A small pill button. [selected] fills it with the accent (used for choices and tool toggles). */
@Composable
internal fun SmallButton(
    label: String, enabled: Boolean = true, danger: Boolean = false, selected: Boolean = false,
    accent: Color = PanelStyle.Accent, onClick: () -> Unit
) {
    val fill by animateColorAsState(
        when {
            !enabled -> Color(0x0AFFFFFF)
            selected -> accent
            danger -> PanelStyle.Danger.copy(alpha = 0.14f)
            else -> PanelStyle.Control
        }, label = "button-fill"
    )
    val border = when {
        selected || !enabled -> Color.Transparent
        danger -> PanelStyle.Danger.copy(alpha = 0.35f)
        else -> PanelStyle.ControlBorder
    }
    Box(
        Modifier
            .defaultMinSize(minHeight = 22.dp)
            .clip(PanelStyle.Pill)
            .background(fill)
            .border(1.dp, border, PanelStyle.Pill)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                !enabled -> PanelStyle.Disabled
                selected -> PanelStyle.OnAccent
                danger -> Color(0xFFFF9A9A)
                else -> PanelStyle.Text
            },
            fontSize = PanelStyle.Small, lineHeight = 12.sp, maxLines = 1, letterSpacing = 0.2.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

/** A segmented control: one row of tabs; the chosen one is raised and tinted with [accent]. */
@Composable
internal fun TabChips(labels: List<String>, selected: Int, accent: Color, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(PanelStyle.Control)
            .padding(2.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (on) accent.copy(alpha = 0.20f) else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label, color = if (on) lighten(accent) else PanelStyle.Subtle, fontSize = PanelStyle.Small,
                    lineHeight = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1
                )
            }
        }
    }
}

/** A lighter version of [c], readable as text on the dark panel. */
internal fun lighten(c: Color): Color = Color(
    red = c.red + (1f - c.red) * 0.35f, green = c.green + (1f - c.green) * 0.35f, blue = c.blue + (1f - c.blue) * 0.35f
)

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
    accent: Color = PanelStyle.Accent,
) {
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    val range by rememberUpdatedState(valueRange)
    val knob = 6.dp
    fun valueAt(x: Float, width: Float, knobPx: Float): Float {
        val t = ((x - knobPx) / max(1f, width - 2f * knobPx)).coerceIn(0f, 1f)
        return range.start + t * (range.endInclusive - range.start)
    }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(20.dp)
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
        drawLine(Color(0x26FFFFFF), Offset(k, y), Offset(size.width - k, y), strokeWidth = track, cap = StrokeCap.Round)
        drawLine(accent, Offset(k, y), Offset(x, y), strokeWidth = track, cap = StrokeCap.Round)
        drawCircle(Color(0x66000000), radius = k + 1.5f, center = Offset(x, y + 0.8f))
        drawCircle(Color.White, radius = k, center = Offset(x, y))
    }
}

/** A small on/off switch. */
@Composable
internal fun MiniSwitch(checked: Boolean, accent: Color = PanelStyle.Accent, onChange: (Boolean) -> Unit) {
    val pos by animateFloatAsState(if (checked) 1f else 0f, label = "switch")
    val track by animateColorAsState(if (checked) accent else Color(0x26FFFFFF), label = "switch-track")
    Canvas(
        Modifier
            .size(width = 30.dp, height = 17.dp)
            .clip(PanelStyle.Pill)
            .clickable { onChange(!checked) }
    ) {
        val r = size.height / 2f
        drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
        val kr = r - 2.dp.toPx()
        val cx = r + pos * (size.width - 2f * r)
        drawCircle(Color.White, radius = kr, center = Offset(cx, r))
    }
}

/** A small check box (for picking objects). */
@Composable
internal fun CheckMark(checked: Boolean, accent: Color = PanelStyle.Accent) {
    Canvas(Modifier.size(14.dp)) {
        val cr = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
        if (checked) {
            drawRoundRect(accent, cornerRadius = cr)
            val p = Path().apply {
                moveTo(size.width * 0.25f, size.height * 0.52f)
                lineTo(size.width * 0.43f, size.height * 0.70f)
                lineTo(size.width * 0.76f, size.height * 0.32f)
            }
            drawPath(p, PanelStyle.OnAccent, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        } else {
            drawRoundRect(PanelStyle.Subtle, cornerRadius = cr, style = Stroke(width = 1.2.dp.toPx()))
        }
    }
}

/** A chevron that points down when [open], right when closed (turns smoothly). */
@Composable
internal fun Chevron(open: Boolean, color: Color = PanelStyle.Subtle) {
    val angle by animateFloatAsState(if (open) 0f else -90f, label = "chevron")
    Canvas(Modifier.size(12.dp).rotate(angle)) {
        val p = Path().apply {
            moveTo(size.width * 0.22f, size.height * 0.38f)
            lineTo(size.width * 0.5f, size.height * 0.66f)
            lineTo(size.width * 0.78f, size.height * 0.38f)
        }
        drawPath(p, color, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** An eye that shows whether something is visible; tap to show or hide it. */
@Composable
internal fun EyeToggle(visible: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(PanelStyle.Pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Canvas(Modifier.size(width = 16.dp, height = 11.dp)) {
            val c = if (visible) PanelStyle.Text else PanelStyle.Disabled
            val w = size.width
            val h = size.height
            val sw = 1.3.dp.toPx()
            val eye = Path().apply {
                moveTo(0.5f, h / 2f)
                quadraticBezierTo(w / 2f, -h * 0.35f, w - 0.5f, h / 2f)
                quadraticBezierTo(w / 2f, h * 1.35f, 0.5f, h / 2f)
                close()
            }
            drawPath(eye, c, style = Stroke(width = sw, join = StrokeJoin.Round))
            if (visible) {
                drawCircle(c, radius = h * 0.22f, center = Offset(w / 2f, h / 2f))
            } else {
                drawLine(c, Offset(w * 0.15f, h * 0.95f), Offset(w * 0.85f, h * 0.05f), strokeWidth = sw, cap = StrokeCap.Round)
            }
        }
    }
}

/** A small caption above a group of settings (e.g. "RAY SHAPE"). */
@Composable
internal fun SectionCaption(title: String, first: Boolean) {
    Text(
        title.uppercase(), color = PanelStyle.Subtle, fontSize = PanelStyle.Tiny, letterSpacing = 0.8.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = if (first) 2.dp else 10.dp, bottom = 3.dp)
    )
}
