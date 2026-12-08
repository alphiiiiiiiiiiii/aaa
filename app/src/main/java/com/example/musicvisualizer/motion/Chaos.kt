package com.example.musicvisualizer.motion

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.cos
import kotlin.math.sin

/**
 * Chaos visuals > Attractor (Clifford): a few numbers, iterated thousands of times, trace a delicate shape.
 * Nudging a..d with the music makes the shape breathe and fold. Drawn as many faint points.
 */
class Attractor(private val points: Int = 24000) {
    private val pts = FloatArray(points * 2)

    fun draw(c: Canvas, cx: Float, cy: Float, scale: Float, a: Float, b: Float, cc: Float, d: Float, p: Paint) {
        var x = 0.1f; var y = 0.1f
        for (i in 0 until points) {
            val nx = sin(a * y) + cc * cos(a * x)
            val ny = sin(b * x) + d * cos(b * y)
            x = nx; y = ny
            pts[i * 2] = cx + x * scale; pts[i * 2 + 1] = cy + y * scale
        }
        c.drawPoints(pts, p)
    }
}
