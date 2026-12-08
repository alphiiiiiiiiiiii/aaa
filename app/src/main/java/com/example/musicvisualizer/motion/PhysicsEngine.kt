package com.example.musicvisualizer.motion

/*
 * Physics engine: small, stable building blocks. Music is just another force pushing on them.
 * These are simulations (they have memory), so scenes reset them on seek and step them at a fixed rate.
 */

/** Physics engine > Spring: a value that chases a target with overshoot and wobble. */
class Spring(var value: Float = 0f, var stiffness: Float = 180f, var damping: Float = 12f) {
    var velocity = 0f
    var target = value

    fun step(dt: Float): Float {
        val a = stiffness * (target - value) - damping * velocity
        velocity += a * dt
        value += velocity * dt
        return value
    }

    /** Give it a kick (e.g. on a beat). */
    fun kick(v: Float) { velocity += v }

    fun reset(v: Float) { value = v; target = v; velocity = 0f }
}

/** Physics engine > Bodies: balls with gravity that bounce off a floor and walls and push each other apart. */
class Bodies(val count: Int, val radius: Float) {
    val x = FloatArray(count); val y = FloatArray(count)
    val vx = FloatArray(count); val vy = FloatArray(count)
    var gravity = 1800f
    var bounce = 0.72f

    fun place(i: Int, px: Float, py: Float, pvx: Float = 0f, pvy: Float = 0f) { x[i] = px; y[i] = py; vx[i] = pvx; vy[i] = pvy }

    fun step(dt: Float, left: Float, right: Float, floor: Float) {
        for (i in 0 until count) {
            vy[i] += gravity * dt
            x[i] += vx[i] * dt; y[i] += vy[i] * dt
            if (y[i] > floor - radius) { y[i] = floor - radius; vy[i] = -vy[i] * bounce; vx[i] *= 0.98f }
            if (x[i] < left + radius) { x[i] = left + radius; vx[i] = -vx[i] * bounce }
            if (x[i] > right - radius) { x[i] = right - radius; vx[i] = -vx[i] * bounce }
        }
        // Simple pairwise separation (fine for a few dozen bodies).
        val minD = radius * 2f
        for (i in 0 until count) for (j in i + 1 until count) {
            val dx = x[j] - x[i]; val dy = y[j] - y[i]
            val d2 = dx * dx + dy * dy
            if (d2 < minD * minD && d2 > 0.01f) {
                val d = kotlin.math.sqrt(d2); val push = (minD - d) / 2f
                val nx = dx / d; val ny = dy / d
                x[i] -= nx * push; y[i] -= ny * push; x[j] += nx * push; y[j] += ny * push
                val rel = (vx[j] - vx[i]) * nx + (vy[j] - vy[i]) * ny
                if (rel < 0f) { val imp = -rel * 0.9f; vx[i] -= nx * imp / 2; vy[i] -= ny * imp / 2; vx[j] += nx * imp / 2; vy[j] += ny * imp / 2 }
            }
        }
    }

    /** Music as a force: throw every body upward (scaled by [power]), with a little seeded sideways spread. */
    fun launchAll(power: Float, seed: Int) {
        for (i in 0 until count) { vy[i] -= power * Rnd.range(seed, i, 0.7f, 1.2f); vx[i] += Rnd.range(seed + 1, i, -0.3f, 0.3f) * power }
    }
}
