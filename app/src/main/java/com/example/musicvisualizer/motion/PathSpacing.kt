package com.example.musicvisualizer.motion

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import kotlin.math.atan2

/**
 * Path spacing: place things evenly along any line, curve or arc, each one turned to face along the path.
 * Also does "draw-on" (a stroke that draws itself), used for line art and outlines.
 */
class PathSpacing(path: Path, closed: Boolean = false) {
    private val measure = PathMeasure(path, closed)
    val length: Float = measure.length
    private val pos = FloatArray(2)
    private val tan = FloatArray(2)
    private val seg = Path()

    /** Calls [f] for [n] evenly spaced points; [shift] (0..1) slides them all along the path (wraps if closed). */
    inline fun place(n: Int, shift: Float = 0f, closed: Boolean = false, f: (i: Int, x: Float, y: Float, angleDeg: Float) -> Unit) {
        for (i in 0 until n) {
            var u = if (closed) i / n.toFloat() else if (n == 1) 0.5f else i / (n - 1f)
            u += shift
            u = if (closed) u - kotlin.math.floor(u) else u.coerceIn(0f, 1f)
            val p = at(u)
            f(i, p[0], p[1], p[2])
        }
    }

    private val out = FloatArray(3)

    /** Position (x, y) and facing angle in degrees at fraction [u] (0..1) of the length. */
    fun at(u: Float): FloatArray {
        measure.getPosTan(u * length, pos, tan)
        out[0] = pos[0]; out[1] = pos[1]
        out[2] = Math.toDegrees(atan2(tan[1], tan[0]).toDouble()).toFloat()
        return out
    }

    /** Draw-on: strokes the part of the path from [from] to [to] (fractions 0..1). */
    fun drawPart(c: Canvas, from: Float, to: Float, paint: Paint) {
        if (to <= from) return
        seg.reset()
        measure.getSegment(from * length, to * length, seg, true)
        c.drawPath(seg, paint)
    }
}
