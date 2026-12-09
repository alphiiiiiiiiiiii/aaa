package com.example.musicvisualizer.editor

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.example.musicvisualizer.motion.Ease
import com.example.musicvisualizer.motion.Glow
import com.example.musicvisualizer.motion.PathSpacing
import com.example.musicvisualizer.motion.progress

/**
 * Text animators (Phase 2): text and lyric layers with in/out presets, applied per letter or per word with a
 * stagger. Presets are named so they can be picked from a list and saved in projects.
 */
object TextPresets {
    val names = listOf("none", "fade", "fadeUp", "blurIn", "pop", "cascade", "typewriter", "slideLeft", "drop", "tracking")
    fun label(n: String) = when (n) {
        "none" -> "None"; "fade" -> "Fade"; "fadeUp" -> "Fade up"; "blurIn" -> "Blur in"; "pop" -> "Pop"
        "cascade" -> "Letter cascade"; "typewriter" -> "Typewriter"; "slideLeft" -> "Slide"; "drop" -> "Drop in"
        "tracking" -> "Tracking in"; else -> n
    }

    /** Animation state of one unit (letter/word) for progress k (0 = hidden, 1 = settled). */
    class Unit(var alpha: Float = 1f, var dx: Float = 0f, var dy: Float = 0f, var scale: Float = 1f, var blur: Float = 0f, var visible: Boolean = true, var spacing: Float = 0f)

    fun apply(preset: String, k: Float, size: Float, u: Unit) {
        u.alpha = 1f; u.dx = 0f; u.dy = 0f; u.scale = 1f; u.blur = 0f; u.visible = true; u.spacing = 0f
        if (k >= 1f) return
        when (preset) {
            "fade" -> u.alpha = Ease.sine(k)
            "fadeUp", "cascade" -> { u.alpha = Ease.out(k); u.dy = (1f - Ease.out(k)) * size * 0.5f }
            "blurIn" -> { u.alpha = Ease.out(k); u.blur = (1f - k) * size * 0.25f }
            "pop" -> { u.alpha = (k * 3f).coerceAtMost(1f); u.scale = Ease.back(k) }
            "typewriter" -> u.visible = k > 0f
            "slideLeft" -> { u.alpha = Ease.out(k); u.dx = (1f - Ease.out(k)) * size }
            "drop" -> { u.alpha = (k * 2f).coerceAtMost(1f); u.dy = -(1f - Ease.back(k)) * size * 1.2f }
            "tracking" -> { u.alpha = Ease.out(k); u.spacing = (1f - Ease.out(k)) * 0.6f }
            else -> {}
        }
        if (k <= 0f && preset != "none") u.visible = false
    }
}

/**
 * Text on a path: each line of a text/lyrics layer can follow an arc, a full circle or a wave. Letters are placed
 * with Path spacing (even spacing by length, turned to face along the path). "pathShift" slides the text along it
 * (keyframe it to make text run around a circle).
 */
object TextPath {
    val kinds = listOf("none" to "Straight", "arc" to "Arc", "circle" to "Circle", "wave" to "Wave")

    /** Path for one line whose baseline is at [y] and whose width is [lineW]; null = straight text. */
    fun build(l: Layer, frame: Double, y: Float, lineW: Float, size: Float): PathSpacing? {
        val kind = l.s("path", "none")
        if (kind == "none") return null
        val shift = kotlin.math.abs(l.p("pathShift", 0f).at(frame))
        val path = android.graphics.Path()
        val n = 160
        when (kind) {
            "arc", "circle" -> {
                var r = l.p("pathBend", 600f).at(frame)
                if (kotlin.math.abs(r) < 10f) r = if (r < 0) -10f else 10f
                val half = if (kind == "circle") (Math.PI * kotlin.math.abs(r)).toFloat() else minOf(lineW / 2 + shift + size, (Math.PI * kotlin.math.abs(r)).toFloat() * 0.98f)
                for (i in 0..n) {
                    val s = -half + 2 * half * i / n
                    val th = s / r
                    val x = r * kotlin.math.sin(th); val py = y - r * (1f - kotlin.math.cos(th))
                    if (i == 0) path.moveTo(x, py) else path.lineTo(x, py)
                }
                if (kind == "circle") path.close()
            }
            "wave" -> {
                val amp = l.p("pathAmp", 60f).at(frame); val len = l.p("pathLen", 600f).at(frame).coerceAtLeast(20f)
                val half = lineW / 2 + shift + size
                for (i in 0..n) {
                    val x = -half + 2 * half * i / n
                    val py = y + amp * kotlin.math.sin(2 * Math.PI * x / len).toFloat()
                    if (i == 0) path.moveTo(x, py) else path.lineTo(x, py)
                }
            }
            else -> return null
        }
        return PathSpacing(path, kind == "circle")
    }

    /** Fraction along the path for a letter centred [x] from the line's middle (arc length), wrapping on a circle. */
    fun fraction(l: Layer, sp: PathSpacing, frame: Double, x: Float): Float {
        val u = 0.5f + (x + l.p("pathShift", 0f).at(frame)) / sp.length.coerceAtLeast(1f)
        return if (l.s("path", "none") == "circle") u - kotlin.math.floor(u) else u.coerceIn(0f, 1f)
    }
}

object TextLayer {
    private val u = TextPresets.Unit()
    private val box = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private fun setup(l: Layer, frame: Double, media: MediaCache, p: Paint) {
        p.typeface = media.typeface(l.s("font", "sans-serif-black"))
        p.textSize = l.p("size", 120f).at(frame)
        p.letterSpacing = l.p("tracking", 0.05f).at(frame)
        p.textAlign = Paint.Align.LEFT
    }

    fun bounds(l: Layer, frame: Double, media: MediaCache, p: Paint): RectF {
        setup(l, frame, media, p)
        val lines = (if (l.type == LayerType.LYRICS) "Lyrics line" else l.s("text", "TEXT")).split('\n')
        val w = lines.maxOf { p.measureText(it) }
        val h = p.textSize * 1.2f * lines.size
        return RectF(-w / 2, -h / 2, w / 2, h / 2)
    }

    /**
     * Draws text centred on (0,0). Units (letters or words) animate in from the layer's start with preset "in" and
     * out before its end with preset "out", each [stagger] frames after the previous.
     */
    fun draw(c: Canvas, ctx: DrawCtx, l: Layer, op: Float, media: MediaCache, p: Paint, glow: Float) {
        val f = ctx.frame
        setup(l, f, media, p)
        val text = l.s("text", "TEXT")
        drawAnimated(c, ctx, l, op, p, glow, text.split('\n'), l.startFrame.toDouble(), l.endFrame.toDouble(), null)
    }

    /** Shared by text and lyrics: [unitStart] (optional) gives each word its own start frame. */
    private fun drawAnimated(c: Canvas, ctx: DrawCtx, l: Layer, op: Float, p: Paint, glow: Float, lines: List<String>,
                             start: Double, end: Double, unitStart: ((line: Int, word: Int) -> Double?)?) {
        val f = ctx.frame
        val byWord = l.s("unit", "letter") == "word" || unitStart != null
        val inP = l.s("in", "fadeUp"); val outP = l.s("out", "fade")
        val inDur = l.p("inDur", 12f).at(f).coerceAtLeast(1f).toDouble()
        val outDur = l.p("outDur", 8f).at(f).coerceAtLeast(1f).toDouble()
        val stagger = l.p("stagger", 2f).at(f).toDouble()
        val lineH = p.textSize * 1.2f
        val boxOn = l.s("box", "0") == "1"
        var unitIndex = 0
        val totalH = lineH * lines.size
        for ((li, line) in lines.withIndex()) {
            val units: List<String> = if (byWord) line.split(' ').filter { it.isNotEmpty() } else line.map { it.toString() }
            val sep = if (byWord) p.measureText(" ") else 0f
            val widths = units.map { p.measureText(it) }
            val lineW = widths.sum() + sep * (units.size - 1).coerceAtLeast(0)
            var x = -lineW / 2
            val y = -totalH / 2 + lineH * li + p.textSize * 0.95f
            val onPath = TextPath.build(l, f, y, lineW, p.textSize)
            for ((ui, s) in units.withIndex()) {
                val st = unitStart?.invoke(li, ui) ?: (start + unitIndex * stagger)
                val kin = if (inP == "none") 1f else progress(f, st, st + inDur)
                val kout = if (outP == "none") 1f else 1f - progress(f, end - outDur, end)
                val k = minOf(kin, kout)
                val preset = if (kin < 1f) inP else outP
                TextPresets.apply(preset, k, p.textSize, u)
                if (u.visible && u.alpha > 0f && f >= st - 0.0001) {
                    val cx = x + widths[ui] / 2
                    c.save()
                    if (onPath != null) {
                        val pt = onPath.at(TextPath.fraction(l, onPath, f, cx))
                        c.translate(pt[0], pt[1]); c.rotate(pt[2])
                        c.translate(u.dx, u.dy - p.textSize * 0.35f)
                    } else c.translate(cx + u.dx, y + u.dy - p.textSize * 0.35f)
                    c.scale(u.scale, u.scale)
                    if (boxOn && unitStart != null && isCurrent(ctx, l, li, ui, unitStart)) {
                        box.color = l.color2
                        rect.set(-widths[ui] / 2 - p.textSize * 0.15f, -p.textSize * 0.62f, widths[ui] / 2 + p.textSize * 0.15f, p.textSize * 0.35f)
                        c.drawRoundRect(rect, p.textSize * 0.1f, p.textSize * 0.1f, box)
                    }
                    p.color = l.color
                    p.alpha = (op * u.alpha * 255).toInt().coerceIn(0, 255)
                    p.maskFilter = if (u.blur > 0.5f) BlurMaskFilter(u.blur, BlurMaskFilter.Blur.NORMAL) else null
                    Glow.draw(p, glow, 0.8f) { c.drawText(s, -widths[ui] / 2, p.textSize * 0.35f, p) }
                    p.maskFilter = null
                    c.restore()
                }
                x += widths[ui] + sep + u.spacing * p.textSize
                unitIndex++
            }
        }
    }

    private fun isCurrent(ctx: DrawCtx, l: Layer, li: Int, ui: Int, unitStart: (Int, Int) -> Double?): Boolean {
        val st = unitStart(li, ui) ?: return false
        val next = unitStart(li, ui + 1)
        return ctx.frame >= st && (next == null || ctx.frame < next)
    }

    /**
     * Lyrics layer: shows the synced lyric LINE that is current at this frame (from the project's lyric words),
     * each word appearing on its own frame with the layer's "in" preset; optional highlight box on the sung word.
     */
    fun drawLyrics(c: Canvas, ctx: DrawCtx, l: Layer, op: Float, media: MediaCache, p: Paint, glow: Float) {
        val words = ctx.p.lyricWords
        if (words.isEmpty()) return
        val f = ctx.frame
        setup(l, f, media, p)
        val cur = words.indexOfLast { it.frame <= f }
        if (cur < 0) return
        val line = words[cur].line
        val lineWords = words.filter { it.line == line }
        val nextLineStart = words.firstOrNull { it.line > line }?.frame?.toDouble() ?: (lineWords.last().frame + ctx.p.fps * 3.0)
        val hold = l.p("hold", 0f).at(f) // extra frames to keep the line after the next one starts
        val end = nextLineStart + hold
        if (f > end) return
        drawAnimated(c, ctx, l, op, p, glow, listOf(lineWords.joinToString(" ") { it.text }),
            lineWords.first().frame.toDouble(), end) { _, wi -> lineWords.getOrNull(wi)?.frame?.toDouble() }
    }

}
