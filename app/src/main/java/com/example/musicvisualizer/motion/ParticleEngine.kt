package com.example.musicvisualizer.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** How one particle looks (Particle engine > Shapes). BITMAP uses [Emitter.bitmap], e.g. a user's PNG. */
enum class ParticleShape { DOT, SPARKLE, DROP, BITMAP }

/** Particle engine > Draw one particle. Shared by emitters and bursts. */
object ParticleDraw {
    // Per-thread scratch objects: preview and export may draw particles at the same time.
    private val paths = ThreadLocal.withInitial { Path() }
    private val rects = ThreadLocal.withInitial { RectF() }

    fun draw(c: Canvas, p: Paint, shape: ParticleShape, x: Float, y: Float, size: Float, rot: Float, bmp: Bitmap? = null) {
        val path = paths.get()!!; val rect = rects.get()!!
        when (shape) {
            ParticleShape.DOT -> c.drawCircle(x, y, size, p)
            ParticleShape.SPARKLE -> {
                // A four-point star with curved sides: the classic "twinkle".
                val s = size; val k = s * 0.18f
                c.save(); c.translate(x, y); c.rotate(rot)
                path.reset()
                path.moveTo(0f, -s); path.quadTo(k, -k, s, 0f); path.quadTo(k, k, 0f, s)
                path.quadTo(-k, k, -s, 0f); path.quadTo(-k, -k, 0f, -s); path.close()
                c.drawPath(path, p); c.restore()
            }
            ParticleShape.DROP -> {
                // A rain streak, stretched along its fall direction (rot = degrees from vertical).
                c.save(); c.translate(x, y); c.rotate(rot)
                rect.set(-size * 0.12f, -size, size * 0.12f, size)
                c.drawRoundRect(rect, size * 0.12f, size * 0.12f, p); c.restore()
            }
            ParticleShape.BITMAP -> if (bmp != null) {
                c.save(); c.translate(x, y); c.rotate(rot)
                rect.set(-size, -size, size, size)
                c.drawBitmap(bmp, null, rect, p); c.restore()
            } else c.drawCircle(x, y, size, p)
        }
    }
}

/**
 * Particle engine > Emitter: a continuous stream of particles that is a pure function of time.
 * Particle k is born at k / rate seconds with seeded random settings, so any moment can be drawn directly
 * (no simulation to replay): seek, scrub and export always match.
 */
class Emitter(
    val seed: Int,
    var rate: Float,            // particles per second
    var life: Float,            // seconds each one lives
    /** Spawn area: x0..x1, y0..y1 (pixels). */
    var x0: Float, var x1: Float, var y0: Float, var y1: Float,
    var vx: Float = 0f, var vy: Float = 0f, var vSpread: Float = 0f,
    var gravity: Float = 0f,
    /** Wind: sideways push from smooth noise (Random engine > Noise), pixels/second. */
    var wind: Float = 0f,
    var size0: Float = 6f, var size1: Float = 12f,
    var spin: Float = 0f,
    var shape: ParticleShape = ParticleShape.DOT,
    var bitmap: Bitmap? = null,
) {
    /** Calls [f] for each living particle: position, size, 0..1 age fraction, rotation, and a 0..1 personal random. */
    inline fun forEach(t: Double, f: (x: Float, y: Float, size: Float, ageFrac: Float, rot: Float, r: Float) -> Unit) {
        if (rate <= 0f) return
        val first = floor((t - life) * rate).toInt().coerceAtLeast(0)
        val last = floor(t * rate).toInt()
        for (k in first..last) {
            val born = k / rate.toDouble()
            val age = (t - born).toFloat()
            if (age < 0f || age > life) continue
            val sx = Rnd.range(seed, k * 4, x0, x1)
            val sy = Rnd.range(seed, k * 4 + 1, y0, y1)
            val ang = Rnd.range(seed, k * 4 + 2, 0f, 2f * PI.toFloat())
            val sp = Rnd.f(seed, k * 4 + 3) * vSpread
            val pvx = vx + cos(ang) * sp
            val pvy = vy + sin(ang) * sp
            val w = if (wind != 0f) wind * Rnd.noise(born.toFloat() * 0.3f + age * 0.5f, seed + 17) * age else 0f
            val x = sx + pvx * age + w
            val y = sy + pvy * age + 0.5f * gravity * age * age
            val r = Rnd.f(seed + 3, k)
            f(x, y, size0 + (size1 - size0) * r, age / life, spin * age * (r - 0.5f) * 2f + r * 360f, r)
        }
    }
}

/**
 * Particle engine > Bursts: one-shot explosions (beats, splashes). Each burst is (time, place, count, power),
 * and every particle's path is computed from its age, so bursts stay exact after seeks too.
 */
class Bursts(val life: Float = 1.4f, val gravity: Float = 900f, val drag: Float = 2.2f) {
    data class Burst(val t0: Double, val x: Float, val y: Float, val count: Int, val power: Float, val seed: Int, val upOnly: Boolean)

    val list = ArrayList<Burst>()

    fun add(t: Double, x: Float, y: Float, count: Int, power: Float, seed: Int, upOnly: Boolean = false) {
        list.add(Burst(t, x, y, count, power, seed, upOnly))
    }

    fun prune(t: Double) { list.removeAll { t - it.t0 > life || it.t0 > t } }
    fun clear() = list.clear()

    inline fun forEach(t: Double, f: (x: Float, y: Float, ageFrac: Float, r: Float) -> Unit) {
        for (b in list) {
            val age = (t - b.t0).toFloat()
            if (age < 0f || age > life) continue
            // Velocity decays with drag: distance = v * (1 - e^(-drag*age)) / drag.
            val travel = (1f - exp(-drag * age)) / drag
            for (i in 0 until b.count) {
                val ang = if (b.upOnly) Rnd.range(b.seed, i, PI.toFloat() * 1.1f, PI.toFloat() * 1.9f)
                          else Rnd.range(b.seed, i, 0f, 2f * PI.toFloat())
                val sp = b.power * Rnd.range(b.seed + 1, i, 0.4f, 1f)
                f(b.x + cos(ang) * sp * travel, b.y + sin(ang) * sp * travel + 0.5f * gravity * age * age * 0.5f,
                  age / life, Rnd.f(b.seed + 2, i))
            }
        }
    }
}
