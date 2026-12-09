package com.example.musicvisualizer.editor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import com.example.musicvisualizer.motion.Glow

/**
 * Drawing layer (S Pen): strokes kept as editable point lists in the layer (str "strokes": one stroke per line,
 * "w,color;x,y;x,y…"). Draw-on with the "reveal" property (0..1 over all strokes in order).
 */
object Drawing {
    class Stroke(val width: Float, val color: Int, val pts: FloatArray)

    private val cache = HashMap<String, List<Stroke>>()

    fun strokes(l: Layer): List<Stroke> {
        val raw = l.s("strokes")
        return cache.getOrPut(raw) {
            raw.split('\n').filter { it.isNotBlank() }.mapNotNull { line ->
                val parts = line.split(';')
                val head = parts[0].split(',')
                val pts = parts.drop(1).flatMap { it.split(',').mapNotNull { v -> v.toFloatOrNull() } }.toFloatArray()
                if (pts.size < 4) null else Stroke(head.getOrNull(0)?.toFloatOrNull() ?: 6f, head.getOrNull(1)?.toLongOrNull()?.toInt() ?: -1, pts)
            }
        }.also { if (cache.size > 64) cache.clear() }
    }

    fun encode(width: Float, color: Int, pts: List<Float>): String = buildString {
        append(width).append(',').append(color.toLong() and 0xFFFFFFFFL)
        var i = 0
        while (i + 1 < pts.size) { append(';').append(pts[i].toInt()).append(',').append(pts[i + 1].toInt()); i += 2 }
    }

    private fun path(s: Stroke): Path = Path().apply {
        moveTo(s.pts[0], s.pts[1])
        var i = 2
        while (i + 3 < s.pts.size) {
            val mx = (s.pts[i] + s.pts[i + 2]) / 2; val my = (s.pts[i + 1] + s.pts[i + 3]) / 2
            quadTo(s.pts[i], s.pts[i + 1], mx, my); i += 2
        }
        lineTo(s.pts[s.pts.size - 2], s.pts[s.pts.size - 1])
    }

    fun draw(c: Canvas, l: Layer, frame: Double, op: Float, p: Paint, glow: Float) {
        val list = strokes(l)
        if (list.isEmpty()) return
        val paths = list.map { path(it) }
        val lens = paths.map { PathMeasure(it, false).length }
        val total = lens.sum().coerceAtLeast(1f)
        var budget = l.p("reveal", 1f).at(frame).coerceIn(0f, 1f) * total
        val wMul = l.p("width", 1f).at(frame)
        for ((i, s) in list.withIndex()) {
            if (budget <= 0f) break
            p.strokeWidth = s.width * wMul
            p.color = if (l.s("useLayerColor", "0") == "1") l.color else s.color
            p.alpha = (op * 255).toInt()
            val part = if (budget >= lens[i]) paths[i] else Path().also { PathMeasure(paths[i], false).getSegment(0f, budget, it, true) }
            Glow.draw(p, glow, 0.8f) { c.drawPath(part, p) }
            budget -= lens[i]
        }
    }

    fun bounds(l: Layer): RectF? {
        val list = strokes(l)
        if (list.isEmpty()) return RectF(-100f, -100f, 100f, 100f)
        val r = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (s in list) { var i = 0; while (i + 1 < s.pts.size) { r.union(s.pts[i], s.pts[i + 1]); i += 2 } }
        r.inset(-20f, -20f)
        return r
    }
}
