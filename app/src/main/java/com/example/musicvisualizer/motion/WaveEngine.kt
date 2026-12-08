package com.example.musicvisualizer.motion

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Wave engine > Ripple: rings that spread from a point (a tap, a beat) and push things outward as they pass.
 * Each ripple is just (start time, centre, strength), so its effect at any time is a pure function: seek-safe.
 */
class Ripples(val speed: Float = 700f, private val wavelength: Float = 120f, val lifeSec: Float = 2.2f) {
    data class Ripple(val t0: Double, val x: Float, val y: Float, val strength: Float)

    val list = ArrayList<Ripple>()

    fun launch(t: Double, x: Float, y: Float, strength: Float) { list.add(Ripple(t, x, y, strength)) }

    fun clear() = list.clear()

    /** Forget ripples that have died out, and any "from the future" after a seek backwards. */
    fun prune(t: Double) { list.removeAll { t - it.t0 > lifeSec || it.t0 > t } }

    /** How far the waves push a point at (x, y), in pixels, along the direction away from each centre. */
    fun push(x: Float, y: Float, t: Double, out: FloatArray) {
        out[0] = 0f; out[1] = 0f
        for (r in list) {
            val age = (t - r.t0).toFloat()
            if (age < 0f) continue
            val dx = x - r.x; val dy = y - r.y
            val d = hypot(dx, dy).coerceAtLeast(1f)
            val front = age * speed
            val off = d - front
            if (off > wavelength || off < -wavelength * 3f) continue
            val env = exp(-(off / wavelength) * (off / wavelength)) * (1f - age / lifeSec).coerceAtLeast(0f)
            val a = r.strength * env * sin(off / wavelength * PI.toFloat())
            out[0] += dx / d * a; out[1] += dy / d * a
        }
    }

    /** Ring radii + fade of live ripples, for drawing the rings themselves. */
    inline fun forEachRing(t: Double, f: (x: Float, y: Float, radius: Float, alpha: Float) -> Unit) {
        for (r in list) {
            val age = (t - r.t0).toFloat()
            if (age >= 0f) f(r.x, r.y, age * speed, (1f - age / lifeSec).coerceIn(0f, 1f) * r.strength / 40f)
        }
    }
}

/** Wave engine > Side wave: a wave travelling sideways through a row of objects (delayed offsets). */
fun travellingWave(t: Double, x: Float, wavelength: Float, speed: Float, amp: Float): Float =
    amp * sin((x / wavelength - t.toFloat() * speed) * 2f * PI.toFloat())
