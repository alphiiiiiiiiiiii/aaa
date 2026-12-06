package com.example.musicvisualizer

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.cos
import kotlin.math.sin

/**
 * Built-in vector icons, drawn sharp at any size. Each is drawn on a 24 x 24 grid and scaled.
 * The first group follows the Samsung Notes toolbar; the rest are common icons for building other apps' UIs.
 */
object IconLib {
    const val KEYBOARD = 0
    const val PEN = 1
    const val HIGHLIGHTER = 2
    const val ERASER = 3
    const val LASSO = 4
    const val SPARKLE = 5
    const val UNDO = 6
    const val REDO = 7
    const val PAGE_LOCK = 8
    const val HANDWRITING = 9
    const val TAPE_PEN = 10
    const val RAINBOW_PEN = 11
    const val MORE_GRID = 12
    const val BACK = 13
    const val BOOK = 14
    const val PLUS = 15
    const val PAGE_EDIT = 16
    const val FULLSCREEN = 17
    const val DOTS = 18

    val names = listOf(
        "Keyboard", "Pen", "Highlighter", "Eraser", "Lasso", "AI sparkle", "Undo", "Redo",
        "Page lock", "Handwriting to text", "Tape pen", "Rainbow pen", "More (grid)", "Back", "Book", "Plus",
        "Page edit", "Fullscreen", "Three dots",
        "Play", "Pause", "Next", "Previous", "Heart", "Home", "Search", "Settings", "Menu", "Share",
        "Microphone", "Bell", "Music note", "Star", "Check", "Close",
    )

    private val RAINBOW = listOf(
        Color(0xFFFF5252), Color(0xFFFFB74D), Color(0xFFFFEE58), Color(0xFF66BB6A), Color(0xFF42A5F5), Color(0xFFAB47BC)
    )

    /** Draws icon [icon] centred on [c], [size] pixels wide, lines [strokePct] % of the size thick. */
    fun draw(scope: DrawScope, icon: Int, c: Offset, size: Float, color: Color, strokePct: Float) {
        if (size < 1f) return
        val k = size / 24f
        scope.withTransform({
            translate(c.x - size / 2f, c.y - size / 2f)
            scale(k, k, pivot = Offset.Zero)
        }) {
            paint(this, icon, color, 24f * strokePct / 100f)
        }
    }

    private fun paint(d: DrawScope, icon: Int, color: Color, sw: Float): Unit = with(d) {
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val mid = Offset(12f, 12f)

        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(x1, y1), Offset(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)

        fun poly(fill: Boolean, close: Boolean, vararg p: Float) {
            val path = Path()
            path.moveTo(p[0], p[1])
            var i = 2
            while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 2 }
            if (close) path.close()
            drawPath(path, color, style = if (fill) Fill else stroke)
        }

        fun rrect(l: Float, t: Float, r: Float, b: Float, rad: Float, fill: Boolean = false) =
            drawRoundRect(color, Offset(l, t), Size(r - l, b - t), CornerRadius(rad), style = if (fill) Fill else stroke)

        fun ring(x: Float, y: Float, r: Float) = drawCircle(color, r, Offset(x, y), style = stroke)
        fun dot(x: Float, y: Float, r: Float) = drawCircle(color, r, Offset(x, y))

        /** A star with [points] tips: outer radius [r], inner radius [ri]. */
        fun star(cx: Float, cy: Float, r: Float, ri: Float, points: Int, fill: Boolean) {
            val path = Path()
            for (i in 0 until points * 2) {
                val rad = if (i % 2 == 0) r else ri
                val a = (-90f + 180f * i / points) * 0.017453292f
                val x = cx + rad * cos(a)
                val y = cy + rad * sin(a)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color, style = if (fill) Fill else stroke)
        }

        when (icon) {
            KEYBOARD -> {
                rrect(2.5f, 5f, 21.5f, 19f, 2.5f)
                for (x in listOf(6.5f, 9.8f, 13.1f, 16.4f)) { dot(x, 9f, sw * 0.45f); dot(x + 1.1f, 12f, sw * 0.45f) }
                line(8f, 15.5f, 16f, 15.5f)
            }
            PEN -> rotate(45f, mid) {
                rrect(9.5f, 0.5f, 14.5f, 15.5f, 1.2f, fill = true)
                poly(true, true, 9.5f, 16.3f, 14.5f, 16.3f, 12f, 22.5f)
            }
            HIGHLIGHTER -> rotate(45f, mid) {
                rrect(8.5f, 0.5f, 15.5f, 12.5f, 1.5f)
                poly(false, true, 8.5f, 12.5f, 15.5f, 12.5f, 14f, 16.5f, 10f, 16.5f)
                poly(true, true, 10f, 17.5f, 14f, 17.5f, 14f, 20f, 10f, 22.5f)
            }
            ERASER -> rotate(45f, mid) {
                rrect(7f, 2f, 17f, 21f, 3f)
                line(7f, 13f, 17f, 13f)
            }
            LASSO -> drawOval(
                color, Offset(3f, 5.5f), Size(18f, 13f),
                style = Stroke(width = sw, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 0.2f, sw * 1.9f)))
            )
            SPARKLE -> {
                star(10f, 13.5f, 8.5f, 2.2f, 4, true)
                star(18.5f, 5f, 4f, 1.1f, 4, true)
                star(19f, 18.5f, 2.8f, 0.8f, 4, true)
            }
            UNDO, REDO -> {
                val m = if (icon == REDO) -1f else 1f
                fun x(v: Float) = if (m > 0) v else 24f - v
                val path = Path()
                path.moveTo(x(20f), 19f)
                path.lineTo(x(20f), 14f)
                path.quadraticBezierTo(x(20f), 9f, x(15f), 9f)
                path.lineTo(x(5f), 9f)
                drawPath(path, color, style = stroke)
                poly(false, false, x(9.5f), 4.5f, x(5f), 9f, x(9.5f), 13.5f)
            }
            PAGE_LOCK -> {
                val page = Path()
                page.moveTo(10f, 21f); page.lineTo(6f, 21f)
                page.quadraticBezierTo(4f, 21f, 4f, 19f); page.lineTo(4f, 5f)
                page.quadraticBezierTo(4f, 3f, 6f, 3f); page.lineTo(15f, 3f)
                page.quadraticBezierTo(17f, 3f, 17f, 5f); page.lineTo(17f, 9.5f)
                drawPath(page, color, style = stroke)
                rrect(11f, 14f, 21f, 21.5f, 1.5f)
                val shackle = Path()
                shackle.moveTo(13.2f, 14f); shackle.lineTo(13.2f, 12.5f)
                shackle.quadraticBezierTo(13.2f, 9.8f, 16f, 9.8f)
                shackle.quadraticBezierTo(18.8f, 9.8f, 18.8f, 12.5f); shackle.lineTo(18.8f, 14f)
                drawPath(shackle, color, style = stroke)
                line(16f, 16.8f, 16f, 18.6f)
            }
            HANDWRITING -> {
                rotate(45f, mid) {
                    rrect(9f, 0.5f, 15f, 13f, 1.5f)
                    poly(false, true, 9f, 13f, 15f, 13f, 12f, 18.5f)
                }
                poly(false, false, 13.5f, 22.5f, 17f, 14.5f, 20.5f, 22.5f)
                line(14.8f, 19.8f, 19.2f, 19.8f)
            }
            TAPE_PEN -> rotate(45f, mid) {
                rrect(8f, 1.5f, 16f, 22f, 4f)
                line(8f, 7.5f, 16f, 7.5f)
            }
            RAINBOW_PEN -> rotate(45f, mid) {
                drawRoundRect(
                    Brush.verticalGradient(RAINBOW, startY = 1f, endY = 15f),
                    Offset(8.5f, 1f), Size(7f, 14f), CornerRadius(1.5f)
                )
                rrect(8.5f, 1f, 15.5f, 15f, 1.5f)
                poly(false, true, 8.5f, 15f, 15.5f, 15f, 12f, 21.5f)
            }
            MORE_GRID -> {
                ring(6.5f, 6.5f, 3.3f); ring(17.5f, 6.5f, 3.3f); ring(6.5f, 17.5f, 3.3f)
                ring(17.5f, 17.5f, 2.2f)
                for (i in 0 until 8) {
                    val a = i * 45f * 0.017453292f
                    line(17.5f + 3.3f * cos(a), 17.5f + 3.3f * sin(a), 17.5f + 4.3f * cos(a), 17.5f + 4.3f * sin(a))
                }
            }
            BACK -> poly(false, false, 15.5f, 3f, 6.5f, 12f, 15.5f, 21f)
            BOOK -> {
                val p = Path()
                p.moveTo(12f, 6f); p.quadraticBezierTo(8f, 3.8f, 2.5f, 4.8f); p.lineTo(2.5f, 18.8f)
                p.quadraticBezierTo(8f, 17.8f, 12f, 20f)
                p.quadraticBezierTo(16f, 17.8f, 21.5f, 18.8f); p.lineTo(21.5f, 4.8f)
                p.quadraticBezierTo(16f, 3.8f, 12f, 6f)
                drawPath(p, color, style = stroke)
                line(12f, 6f, 12f, 20f)
            }
            PLUS -> { line(12f, 2.5f, 12f, 21.5f); line(2.5f, 12f, 21.5f, 12f) }
            PAGE_EDIT -> {
                val p = Path()
                p.moveTo(12.5f, 21f); p.lineTo(6f, 21f)
                p.quadraticBezierTo(4f, 21f, 4f, 19f); p.lineTo(4f, 5f)
                p.quadraticBezierTo(4f, 3f, 6f, 3f); p.lineTo(16f, 3f)
                p.quadraticBezierTo(18f, 3f, 18f, 5f); p.lineTo(18f, 10.5f)
                drawPath(p, color, style = stroke)
                line(8f, 8f, 14f, 8f); line(8f, 12f, 12f, 12f)
                poly(false, false, 17f, 13.5f, 14.5f, 16.5f, 17f, 19.5f)
                poly(false, false, 19.5f, 13.5f, 22f, 16.5f, 19.5f, 19.5f)
            }
            FULLSCREEN -> {
                poly(false, false, 3f, 8.5f, 3f, 3f, 8.5f, 3f)
                poly(false, false, 15.5f, 3f, 21f, 3f, 21f, 8.5f)
                poly(false, false, 21f, 15.5f, 21f, 21f, 15.5f, 21f)
                poly(false, false, 8.5f, 21f, 3f, 21f, 3f, 15.5f)
            }
            DOTS -> { dot(12f, 4f, 1.9f); dot(12f, 12f, 1.9f); dot(12f, 20f, 1.9f) }
            19 -> poly(true, true, 7f, 3.5f, 20.5f, 12f, 7f, 20.5f) // play
            20 -> { rrect(5.5f, 4f, 10f, 20f, 1f, true); rrect(14f, 4f, 18.5f, 20f, 1f, true) } // pause
            21 -> { poly(true, true, 4.5f, 4f, 15f, 12f, 4.5f, 20f); rrect(16f, 4f, 19.5f, 20f, 1f, true) } // next
            22 -> { poly(true, true, 19.5f, 4f, 9f, 12f, 19.5f, 20f); rrect(4.5f, 4f, 8f, 20f, 1f, true) } // previous
            23 -> { // heart
                val p = Path()
                p.moveTo(12f, 20.5f)
                p.cubicTo(5f, 15f, 2f, 11.5f, 2f, 8f)
                p.cubicTo(2f, 5f, 4.5f, 3f, 7f, 3f)
                p.cubicTo(9f, 3f, 11f, 4.3f, 12f, 6f)
                p.cubicTo(13f, 4.3f, 15f, 3f, 17f, 3f)
                p.cubicTo(19.5f, 3f, 22f, 5f, 22f, 8f)
                p.cubicTo(22f, 11.5f, 19f, 15f, 12f, 20.5f)
                p.close()
                drawPath(p, color, style = stroke)
            }
            24 -> { // home
                poly(false, false, 2.5f, 11.5f, 12f, 3f, 21.5f, 11.5f)
                poly(false, false, 5f, 9.5f, 5f, 21f, 19f, 21f, 19f, 9.5f)
                poly(false, false, 10f, 21f, 10f, 15f, 14f, 15f, 14f, 21f)
            }
            25 -> { ring(10.5f, 10.5f, 6.8f); line(15.5f, 15.5f, 21f, 21f) } // search
            26 -> { // settings
                ring(12f, 12f, 3.2f)
                ring(12f, 12f, 7f)
                for (i in 0 until 8) {
                    val a = i * 45f * 0.017453292f
                    line(12f + 7f * cos(a), 12f + 7f * sin(a), 12f + 9.5f * cos(a), 12f + 9.5f * sin(a))
                }
            }
            27 -> { line(3f, 6f, 21f, 6f); line(3f, 12f, 21f, 12f); line(3f, 18f, 21f, 18f) } // menu
            28 -> { // share
                ring(18f, 5f, 2.7f); ring(6f, 12f, 2.7f); ring(18f, 19f, 2.7f)
                line(8.4f, 10.7f, 15.6f, 6.3f); line(8.4f, 13.3f, 15.6f, 17.7f)
            }
            29 -> { // microphone
                rrect(9f, 2f, 15f, 14.5f, 3f)
                val p = Path()
                p.moveTo(5f, 11f); p.quadraticBezierTo(5f, 18f, 12f, 18f); p.quadraticBezierTo(19f, 18f, 19f, 11f)
                drawPath(p, color, style = stroke)
                line(12f, 18f, 12f, 22f)
            }
            30 -> { // bell
                val p = Path()
                p.moveTo(6f, 17f); p.lineTo(6f, 11f)
                p.quadraticBezierTo(6f, 4.5f, 12f, 4.5f); p.quadraticBezierTo(18f, 4.5f, 18f, 11f); p.lineTo(18f, 17f)
                drawPath(p, color, style = stroke)
                line(4f, 17f, 20f, 17f); line(10f, 20.5f, 14f, 20.5f); line(12f, 2.5f, 12f, 4.5f)
            }
            31 -> { // music note
                dot(8f, 18f, 3.2f)
                line(11f, 18f, 11f, 3.5f)
                poly(false, false, 11f, 3.5f, 19f, 5.5f, 19f, 9f, 11f, 7f)
            }
            32 -> star(12f, 12.8f, 10f, 4.2f, 5, true) // star
            33 -> poly(false, false, 4f, 12.5f, 9.5f, 18f, 20f, 6.5f) // check
            34 -> { line(5f, 5f, 19f, 19f); line(19f, 5f, 5f, 19f) } // close
            else -> ring(12f, 12f, 8f)
        }
    }
}

/** Ready-made App UI layouts. */
object UiTemplates {

    private class El(
        val kind: Int, val x: Float, val y: Float, val size: Float, val h: Float, val color: Long,
        val icon: Int = 0, val follow: Int = 0, val freq: Float = 50f, val pulse: Float = 0f,
        val beat: Float = 0f, val corner: Float = 30f, val text: String? = null, val bold: Boolean = false,
    )

    /**
     * The Samsung Notes toolbar, measured from the user's 1848 x 158 px screenshot.
     * Positions and sizes are given in screenshot pixels and converted to % of the frame here.
     */
    fun samsungNotes(): Settings {
        val refW = 1848f
        val refH = 158f
        val toolbarIcons = listOf(
            Triple(IconLib.KEYBOARD, 249.5f, 0xFF464646), Triple(IconLib.PEN, 325.5f, 0xFF000000),
            Triple(IconLib.HIGHLIGHTER, 401.5f, 0xFF464644), Triple(IconLib.ERASER, 477.5f, 0xFF454545),
            Triple(IconLib.LASSO, 553.5f, 0xFF474749), Triple(IconLib.SPARKLE, 629.5f, 0xFF464646),
        )
        val rightIcons = listOf(
            Triple(IconLib.PAGE_LOCK, 1288.5f, 0xFF474747), Triple(IconLib.HANDWRITING, 1363f, 0xFF474747),
            Triple(IconLib.TAPE_PEN, 1438f, 0xFF474747), Triple(IconLib.RAINBOW_PEN, 1514.5f, 0xFF42503A),
        )
        val els = ArrayList<El>()
        // Still background pieces: the thin divider under the top bar and the toolbar's bottom shadow.
        els += El(2, 924f, 76.5f, 1848f, 2f, 0xFFF2F2F4, corner = 0f)
        els += El(2, 924f, 153.5f, 1848f, 9f, 0xFFE5E5E7, corner = 0f)
        // Top bar
        els += El(0, 61f, 26f, 34f, 0f, 0xFF202020, IconLib.BACK, follow = 1, pulse = 0.15f)
        els += El(4, 135f, 27f, 0f, 36f, 0xFF858585, follow = 1, pulse = 0.1f, text = "제목", bold = true)
        listOf(
            IconLib.BOOK to 1487f, IconLib.PLUS to 1563f, IconLib.PAGE_EDIT to 1642f,
            IconLib.FULLSCREEN to 1718f, IconLib.DOTS to 1783.5f
        ).forEachIndexed { i, (icon, x) ->
            els += El(0, x, 25.5f, 34f, 0f, 0xFF212121, icon, follow = 5, freq = 60f + i * 8f, pulse = 0.25f)
        }
        // The grey "selected tool" bubble behind the lasso breathes with the bass.
        els += El(1, 553.5f, 112.5f, 56f, 56f, 0xFFE9E9EB, follow = 2, pulse = 0.25f)

        // Toolbar row: every reacting item gets its own frequency, bass on the left to treble on the right.
        val row = ArrayList<El>()
        toolbarIcons.forEach { (icon, x, c) -> row += El(0, x, 112f, 36f, 0f, c, icon, pulse = 0.35f, beat = 0.15f) }
        listOf(728f to 0xFF000000, 787.5f to 0xFF680102, 848f to 0xFFF1CFD0, 908f to 0xFF3AAB39).forEach { (x, c) ->
            row += El(1, x, 111.5f, 35f, 35f, c, pulse = 0.45f, beat = 0.15f)
        }
        row += El(3, 988f, 112f, 42f, 5f, 0xFF4C4C4C, pulse = 0.5f)
        row += El(3, 1048f, 112f, 42f, 7f, 0xFF4C4C4C, pulse = 0.5f)
        row += El(0, 1128.5f, 112f, 34f, 0f, 0xFF454545, IconLib.UNDO, pulse = 0.35f, beat = 0.15f)
        row += El(0, 1208f, 112f, 34f, 0f, 0xFFB1B1B3, IconLib.REDO, pulse = 0.35f, beat = 0.15f)
        rightIcons.forEach { (icon, x, c) -> row += El(0, x, 113f, 36f, 0f, c, icon, pulse = 0.35f, beat = 0.15f) }
        row += El(0, 1605f, 112.5f, 32f, 0f, 0xFF454547, IconLib.MORE_GRID, pulse = 0.35f, beat = 0.15f)
        row.forEachIndexed { i, e ->
            els += El(
                e.kind, e.x, e.y, e.size, e.h, e.color, e.icon, follow = 5,
                freq = 3f + 92f * i / (row.size - 1), pulse = e.pulse, beat = e.beat, corner = e.corner
            )
        }
        // Separators stay still.
        els += El(2, 678f, 112.5f, 2f, 32f, 0xFFDDDDDF, corner = 50f)
        els += El(2, 1563f, 112.5f, 2f, 31f, 0xFFDDDDDF, corner = 50f)

        val nums = HashMap<String, Float>()
        val colors = HashMap<String, Int>()
        val texts = HashMap<String, String>()
        nums["ui.x"] = 50f
        nums["ui.y"] = 10f
        nums["ui.width"] = 100f
        nums["ui.aspect"] = refH / refW * 100f
        nums["ui.bgOn"] = 1f
        colors["ui.bgColor"] = 0xFFFCFCFC.toInt()
        nums["ui.attack"] = 20f
        nums["ui.release"] = 200f
        nums["ui.count"] = els.size.toFloat()
        els.forEachIndexed { i, e ->
            fun k(name: String) = BarLayout.key(name, i)
            nums[k("el.kind")] = e.kind.toFloat()
            nums[k("el.icon")] = e.icon.toFloat()
            nums[k("el.x")] = e.x / refW * 100f
            nums[k("el.y")] = e.y / refH * 100f
            nums[k("el.size")] = e.size / refW * 100f
            nums[k("el.h")] = e.h / refW * 100f
            nums[k("el.corner")] = e.corner
            nums[k("el.follow")] = e.follow.toFloat()
            nums[k("el.freq")] = e.freq
            nums[k("el.pulse")] = e.pulse
            nums[k("el.beat")] = e.beat
            colors[k("el.color")] = e.color.toInt()
            if (e.text != null) texts[k("el.text")] = e.text
            if (e.bold) nums[k("el.bold")] = 1f
        }
        return Settings(Mode.UI, nums, colors, emptyMap(), texts)
    }
}
