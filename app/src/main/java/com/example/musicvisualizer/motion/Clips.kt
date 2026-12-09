package com.example.musicvisualizer.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Reusable clips (timeline objects). Each one is a small recipe on top of the shared engines; scenes pick clips
 * and give them their own timings. All coordinates are Stage units (1920 x 1080).
 */

/** Soft round "puff" (white centre fading out), drawn scaled for clouds and glows: much cheaper than blur. */
object Puff {
    val bitmap: Bitmap by lazy {
        Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also { b ->
            val g = Paint(Paint.ANTI_ALIAS_FLAG)
            g.shader = RadialGradient(64f, 64f, 64f, intArrayOf(Color.WHITE, Color.argb(200, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            Canvas(b).drawCircle(64f, 64f, 64f, g)
        }
    }
    // Per-thread paint and rect: the preview (UI thread) and an export (background thread) can draw at the same time.
    private val paints = ThreadLocal.withInitial { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    private val rects = ThreadLocal.withInitial { RectF() }
    private val tints = java.util.concurrent.ConcurrentHashMap<Int, PorterDuffColorFilter>()
    /** Paints puffs solid black: used for light-ray blockers. */
    val black = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
    }

    fun draw(c: Canvas, x: Float, y: Float, r: Float, color: Int, override: Paint? = null) {
        val rect = rects.get()!!
        rect.set(x - r, y - r, x + r, y + r)
        val p = override ?: paints.get()!!.also {
            val opaque = color or 0xFF000000.toInt()
            it.colorFilter = tints.getOrPut(opaque) { PorterDuffColorFilter(opaque, PorterDuff.Mode.MULTIPLY) }
            it.alpha = Color.alpha(color)
        }
        c.drawBitmap(bitmap, null, rect, p)
    }
}

val PASTEL = intArrayOf(
    0xFFF7B8D0.toInt(), 0xFFB9C6FF.toInt(), 0xFFFFD9A8.toInt(), 0xFFBDEBD9.toInt(),
    0xFFE2C4FF.toInt(), 0xFFFFC2B3.toInt(), 0xFFAEE3FF.toInt(), 0xFFFFF0A8.toInt(),
)

private fun Paint.alphaOf(a: Float) { alpha = (a * 255).toInt().coerceIn(0, 255) }

// ---------------------------------------------------------------- Camera, sky, sun, clouds, rays

/** 3D camera: dolly ([z]), turn ([yaw]) and a slow sideways drift; plus camera shake on strong beats. */
class CameraClip(private val z: Track, private val yaw: Track, private val shake: Float = 9f, start: Double = 0.0, end: Double = 1e9) :
    Clip("3D camera", "3D > Camera", start, end) {
    override fun prepare(f: Frame) {
        f.cam.camZ = z.at(f.t); f.cam.yaw = yaw.at(f.t); f.cam.camX = Rnd.wiggle(f.t, 0.3f, 30f, 8)
        f.shakeX = Rnd.wiggle(f.t, 7f, shake * f.audio.beat, 3)
        f.shakeY = Rnd.wiggle(f.t, 7f, shake * 0.7f * f.audio.beat, 4)
    }
    fun rest(f: Frame) { f.cam.camZ = 0f; f.cam.yaw = 0f; f.cam.camX = 0f }
    override fun draw(f: Frame) {}
}

/** Sky: vertical gradient whose colours blend from (topA, bottomA) to (topB, bottomB) over [mix]. */
class SkyClip(private val topA: Int, private val botA: Int, private val topB: Int, private val botB: Int, private val mix: Track,
              start: Double, end: Double) : Clip("Sky", "Background", start, end) {
    private val p = Paint()
    override val fade = 0.0
    override fun draw(f: Frame) {
        val k = mix.at(f.t)
        p.shader = LinearGradient(0f, 0f, 0f, f.H, lerpColor(topA, topB, k), lerpColor(botA, botB, k), Shader.TileMode.CLAMP)
        f.c.drawRect(-60f, -60f, f.W + 60f, f.H + 60f, p)
    }
}

/** Sun: far away (barely moves with the camera), pulses with bass. Also the light source for [LightRaysClip]. */
class SunClip(private val x: Track, private val y: Track, start: Double, end: Double,
              private val core: Int = Color.rgb(255, 248, 230), private val halo: Int = Color.rgb(255, 236, 200),
              private val size: Float = 70f, private val z: Float = 1600f) : Clip("Sun", "Light", start, end) {
    var sx = 0f; var sy = 0f; var r = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmp = FloatArray(3)
    override fun prepare(f: Frame) {
        f.cam.project(f.W * x.at(f.t) - f.W / 2, y.at(f.t) - f.H / 2, z, tmp)
        sx = tmp[0]; sy = tmp[1]
        r = size * tmp[2] * 2.3f * (1f + 0.12f * f.audio.bass)
    }
    override fun draw(f: Frame) {
        val a = alpha(f.t)
        Puff.draw(f.c, sx, sy, r * 4.5f, (halo and 0x00FFFFFF) or ((150 * a).toInt() shl 24))
        p.color = core; p.alphaOf(a)
        f.c.drawCircle(sx, sy, r, p)
    }
}

/** Clouds in three depth layers (parallax with the 3D camera), drifting with wind noise. They block light. */
class CloudsClip(start: Double, end: Double, private val seed: Int = 0) : Clip("Clouds", "3D layers + Random", start, end) {
    override val blocksLight = true
    private val tmp = FloatArray(3)

    private fun paint(f: Frame, c: Canvas, mask: Boolean) {
        val a = alpha(f.t)
        val layers = floatArrayOf(900f, 450f, 60f)
        for ((li, z) in layers.withIndex()) for (ci in 0 until 5 + li) {
            val sd = seed + li * 100 + ci
            val span = f.W * 1.9f
            var x = Rnd.f(sd, 0) * span + f.t.toFloat() * (10f + li * 14f) + Rnd.wiggle(f.t, 0.2f, 20f, sd)
            x = ((x % span) + span) % span - span * 0.2f
            val y = Rnd.range(sd, 1, 180f, 640f) + li * 70f
            f.cam.project(x - f.W / 2, y - f.H / 2, z, tmp)
            val sc = tmp[2]
            val baseR = Rnd.range(sd, 2, 70f, 130f) * (0.8f + li * 0.25f)
            val col = (lerpColor(Color.WHITE, 0xFFF3D6F0.toInt(), li / 2f) and 0x00FFFFFF) or ((0xE6 * a).toInt() shl 24)
            for (pi in 0 until 6) {
                val ox = (pi - 2.5f) * baseR * 0.55f
                val oy = -sin(pi / 5f * PI.toFloat()) * baseR * 0.45f + Rnd.range(sd, 10 + pi, -10f, 10f)
                val r = baseR * Rnd.range(sd, 20 + pi, 0.6f, 1.05f) * sc
                Puff.draw(c, tmp[0] + ox * sc, tmp[1] + oy * sc, r * 1.25f, col, if (mask) Puff.black else null)
            }
        }
    }
    override fun draw(f: Frame) = paint(f, f.c, false)
    override fun drawMask(f: Frame, c: Canvas) { if (alpha(f.t) > 0.3f) paint(f, c, true) }
}

/** Light rays from [sun], blocked by every clip that [Clip.blocksLight]. Strength follows [strength] x bass. */
class LightRaysClip(private val sun: SunClip, private val strength: Track, start: Double, end: Double,
                    private val color: Int = Color.rgb(255, 236, 205), private val length: Float = 0.55f) :
    Clip("Light rays", "Effects engine > Light rays", start, end) {
    lateinit var scene: ClipScene
    private val rays = LightRays(maskWidth = 320)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(f: Frame) {
        val w = Stage.W.toInt(); val h = Stage.H.toInt()
        val mc = rays.begin(w, h)
        p.color = Color.WHITE
        mc.drawCircle(sun.sx, sun.sy, sun.r * 1.25f, p)
        Puff.draw(mc, sun.sx, sun.sy, sun.r * 3f, Color.argb(160, 255, 255, 255))
        if (scene.solo == null) scene.drawBlockers(f, mc)
        val s = strength.at(f.t) * (0.9f + 1.4f * f.audio.bass) * alpha(f.t)
        rays.render(f.c, w, h, sun.sx, sun.sy, color, length, s)
    }
}

// ---------------------------------------------------------------- Shapes: springs, stagger, morph, ripples

/**
 * Eight shapes pop in on a ring (Stagger + Springs), then morph into a row along a wave (Morph scenes, Path spacing)
 * at [morphAt]. Beats launch ripples through them (Wave engine) and kick their springs (Physics engine).
 */
class ShapesClip(start: Double, end: Double, private val morphAt: Double, private val morphBack: Double? = null,
                 private val colorsA: IntArray = PASTEL, private val colorsB: IntArray = PASTEL,
                 private val roundA: Float = 1f, private val roundB: Float = 0.25f, private val outline: Int = Color.WHITE) :
    Clip("Shapes (ring → wave)", "Morph + Springs + Ripples", start, end) {
    override val blocksLight = true
    private val ripples = Ripples(speed = 650f, wavelength = 90f)
    private val springs = Array(8) { Spring(1f, 260f, 9f) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val push = FloatArray(2)
    private val cx = Stage.W / 2; private val cy = Stage.H / 2 + 40f
    private val ring = PathSpacing(Path().apply { addCircle(cx, cy, 210f, Path.Direction.CW) }, true)
    private val wave = PathSpacing(Path().apply {
        moveTo(Stage.W * 0.12f, cy + 20f)
        for (i in 1..40) lineTo(Stage.W * 0.12f + Stage.W * 0.76f * i / 40f, cy + 20f + 90f * sin(i / 40f * 2f * PI.toFloat()))
    })
    private val a = arrayOfNulls<MorphState>(8); private val b = arrayOfNulls<MorphState>(8)

    override fun reset() { ripples.clear(); springs.forEach { it.reset(1f) } }

    override fun step(t: Double, dt: Float, audio: MotionAudio) {
        if (audio.beatHit && active(t)) {
            ripples.launch(t, cx, cy, 26f + 30f * audio.bass)
            springs.forEachIndexed { i, s -> s.kick(4f + 3f * audio.bass * Rnd.f((t * 1000).toInt(), i)) }
        }
        ripples.prune(t)
        springs.forEach { it.step(dt) }
    }

    private fun morphAmount(t: Double): Float {
        val fwd = progress(t, morphAt, morphAt + 1.7, Ease::inOut)
        val back = morphBack?.let { progress(t, it, it + 1.7, Ease::inOut) } ?: 0f
        return fwd - back
    }

    private fun shapes(f: Frame, c: Canvas, mask: Boolean) {
        val t = f.t; val al = alpha(t)
        ring.place(8, shift = (t * 0.04).toFloat(), closed = true) { i, x, y, ang -> a[i] = MorphState(x, y, 46f, ang, roundA, colorsA[i % colorsA.size]) }
        wave.place(8) { i, x, y, ang -> b[i] = MorphState(x, y, 40f, ang + 45f, roundB, colorsB[(i + 3) % colorsB.size]) }
        val m = morphAmount(t)
        for (i in 0 until 8) {
            val pop = stagger(t, start, 0.7, i, 8, 0.8, Ease::back)
            if (pop <= 0f) continue
            val st = a[i]!!.to(b[i]!!, m)
            ripples.push(st.x, st.y, t, push)
            val size = st.size * pop * springs[i].value
            c.save(); c.translate(st.x + push[0], st.y + push[1]); c.rotate(st.rot)
            rect.set(-size, -size, size, size)
            val corner = size * st.round
            if (mask) { p.color = Color.BLACK; c.drawRoundRect(rect, corner, corner, p) }
            else {
                p.color = st.color; p.alphaOf(al)
                Glow.draw(p, 26f, 0.7f) { c.drawRoundRect(rect, corner, corner, p) }
                line.color = outline; line.alphaOf(al * 0.8f); line.strokeWidth = 3f
                rect.inset(10f, 10f); c.drawRoundRect(rect, corner * 0.8f, corner * 0.8f, line)
            }
            c.restore()
        }
    }

    override fun draw(f: Frame) {
        line.strokeWidth = 2.5f; line.color = Color.WHITE
        ripples.forEachRing(f.t) { x, y, r, a -> line.alphaOf(a * 0.6f * alpha(f.t)); f.c.drawCircle(x, y, r, line) }
        shapes(f, f.c, false)
    }
    override fun drawMask(f: Frame, c: Canvas) = shapes(f, c, true)
}

// ---------------------------------------------------------------- 3D wireframes, chaos

/** Wireframe needle and cube in 3D space, spinning faster with bass. */
class WireframeClip(start: Double, end: Double, private val needleColor: Int = Color.WHITE, private val cubeColor: Int = 0xFFB9A8FF.toInt()) : Clip("Wireframe needle + cube", "3D > Wireframe", start, end) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val needle = Camera3D.needle(); private val cube = Camera3D.cube()
    override fun draw(f: Frame) {
        val a = alpha(f.t)
        val spin = (f.t * 70).toFloat() + 40f * f.audio.bass
        line.color = needleColor; line.alphaOf(a * 0.9f); line.strokeWidth = 2.5f
        line.maskFilter = Glow.filter(10f)
        f.cam.drawMesh(f.c, needle, f.W * 0.28f, -40f, 250f, 20f, spin, 25f, 230f, line)
        line.maskFilter = null
        f.cam.drawMesh(f.c, needle, f.W * 0.28f, -40f, 250f, 20f, spin, 25f, 230f, line)
        line.color = cubeColor; line.alphaOf(a * 0.8f); line.strokeWidth = 2f
        f.cam.drawMesh(f.c, cube, -f.W * 0.3f, 60f, 500f, spin * 0.6f, spin * 0.4f, 10f, 80f * (1f + 0.25f * f.audio.beat), line)
    }
}

/** Clifford attractor whose shape folds with mid/high/bass. */
class AttractorClip(start: Double, end: Double, private val color: Int = Color.rgb(120, 90, 170), private val opacity: Int = 70) :
    Clip("Chaos attractor", "Chaos > Attractor", start, end) {
    override val fade = 0.8
    private val attractor = Attractor()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND }
    override fun draw(f: Frame) {
        val tt = f.t.toFloat(); val au = f.audio
        p.color = color; p.alpha = (alpha(f.t) * opacity).toInt()
        attractor.draw(f.c, f.W / 2, f.H / 2 - 20f, 190f,
            -1.4f + 0.2f * sin(tt * 0.5f) + 0.15f * au.mid, 1.6f + 0.1f * au.high,
            1.0f + 0.1f * sin(tt * 0.3f), 0.7f + 0.12f * au.bass, p)
    }
}

// ---------------------------------------------------------------- Particles, physics

/** Twinkling sparkles drifting up (Particle engine > Emitter), twinkle follows the highs. */
class SparklesClip(start: Double, end: Double, rate: Float = 14f, seed: Int = 11) : Clip("Sparkles", "Particle engine", start, end) {
    private val em = Emitter(seed = seed, rate = rate, life = 2.6f, x0 = 0f, x1 = Stage.W, y0 = 60f, y1 = 1000f,
        vy = -18f, vSpread = 14f, size0 = 6f, size1 = 16f, spin = 40f, shape = ParticleShape.SPARKLE)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    override fun draw(f: Frame) {
        val a = alpha(f.t); val hi = f.audio.high
        em.forEach(f.t) { x, y, size, age, rot, r ->
            val tw = 0.5f + 0.5f * sin(age * 12f + r * 20f) * (0.6f + 0.4f * hi)
            p.alphaOf(a * sin(age * PI.toFloat()) * tw)
            Glow.draw(p, 8f, 0.8f) { ParticleDraw.draw(f.c, p, ParticleShape.SPARKLE, x, y, size, rot) }
        }
    }
}

/** Rain with wind (Emitter + Noise), splashes on the beat (Bursts), and a floor line. */
class RainClip(start: Double, end: Double, rate: Float = 120f) : Clip("Rain + splashes", "Particle engine", start, end) {
    override val fade = 0.8
    private val floorY = Stage.H - 120f
    private val rain = Emitter(seed = 23, rate = rate, life = 1.1f, x0 = -200f, x1 = Stage.W, y0 = -80f, y1 = -20f,
        vx = 160f, vy = 1050f, vSpread = 60f, wind = 240f, size0 = 14f, size1 = 26f, shape = ParticleShape.DROP)
    private val splashes = Bursts(life = 0.6f, gravity = 2200f, drag = 4f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; color = Color.WHITE }
    override fun reset() = splashes.clear()
    override fun step(t: Double, dt: Float, audio: MotionAudio) {
        if (audio.beatHit && active(t)) {
            val seed = (t * 1000).toInt()
            repeat(3) { k -> splashes.add(t, Rnd.range(seed, k, 80f, Stage.W - 80f), floorY, 10, 260f, seed + k, upOnly = true) }
        }
        splashes.prune(t)
    }
    override fun draw(f: Frame) {
        val a = alpha(f.t)
        p.color = Color.rgb(140, 150, 210)
        rain.forEach(f.t) { x, y, size, _, _, _ ->
            if (y < floorY) { p.alphaOf(a * 0.6f); ParticleDraw.draw(f.c, p, ParticleShape.DROP, x, y, size, -8f) }
        }
        p.color = Color.rgb(170, 180, 235)
        splashes.forEach(f.t) { x, y, age, _ -> p.alphaOf(a * 0.8f * (1f - age)); f.c.drawCircle(x, min(y, floorY + 2f), 3.5f, p) }
        line.alphaOf(a * 0.5f)
        f.c.drawLine(0f, floorY + 2f, f.W, floorY + 2f, line)
    }
}

/** Balls that fall, bounce and collide (Physics engine > Bodies); every beat throws them up. Float away at [floatAt]. */
class BallsClip(start: Double, end: Double, private val floatAt: Double, private val count: Int = 14, private val colors: IntArray = PASTEL) :
    Clip("Bouncing balls", "Physics engine", start, end) {
    override val blocksLight = true
    override val fade = 0.3
    private val bodies = Bodies(count, 22f)
    private var live = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.WHITE }
    override fun reset() { live = false }
    override fun step(t: Double, dt: Float, audio: MotionAudio) {
        if (!active(t)) { live = false; return }
        if (!live) {
            for (i in 0 until count) bodies.place(i, Stage.W * (0.2f + 0.6f * Rnd.f(77, i)), -60f - i * 50f, Rnd.range(78, i, -120f, 120f))
            live = true
        }
        if (audio.beatHit && t < floatAt) bodies.launchAll(700f + 900f * audio.bass, (t * 1000).toInt())
        bodies.gravity = if (t >= floatAt) -600f else 1800f
        val n = max(1, (dt / 0.004f).toInt())
        repeat(n) { bodies.step(dt / n, 0f, Stage.W, Stage.H - 120f) }
    }
    private fun balls(c: Canvas, a: Float, mask: Boolean) {
        if (!live) return
        for (i in 0 until count) {
            p.color = if (mask) Color.BLACK else colors[i % colors.size]; p.alphaOf(a)
            c.drawCircle(bodies.x[i], bodies.y[i], bodies.radius, p)
            if (!mask) { line.alphaOf(a * 0.7f); c.drawCircle(bodies.x[i] - 6f, bodies.y[i] - 6f, bodies.radius * 0.35f, line) }
        }
    }
    override fun draw(f: Frame) = balls(f.c, alpha(f.t), false)
    override fun drawMask(f: Frame, c: Canvas) = balls(c, 1f, true)
}

/** Sparkle explosions from a point on every beat (Particle engine > Bursts). */
class BeatBurstsClip(start: Double, end: Double, private val x: Float = Stage.W / 2, private val y: Float = Stage.H / 2 + 20f,
                     private val count: Int = 26, name: String = "Beat bursts", color: Int = Color.rgb(255, 230, 245)) :
    Clip(name, "Particle engine > Bursts", start, end) {
    private val bursts = Bursts(life = 1.3f, gravity = 700f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    override fun reset() = bursts.clear()
    override fun step(t: Double, dt: Float, audio: MotionAudio) {
        if (audio.beatHit && active(t)) bursts.add(t, x, y, count, 520f + 300f * audio.bass, (t * 1000).toInt())
        bursts.prune(t)
    }
    override fun draw(f: Frame) {
        bursts.forEach(f.t) { bx, by, age, r ->
            p.alphaOf(1f - age)
            ParticleDraw.draw(f.c, p, ParticleShape.SPARKLE, bx, by, 7f + 9f * r, r * 360f)
        }
    }
}

// ---------------------------------------------------------------- Line art, bars, lines

/** Heart + circle line art that draws itself between [drawFrom] and [drawTo], glow pulsing with bass. */
class EmblemClip(start: Double, end: Double, private val drawFrom: Double, private val drawTo: Double,
                 shape: Path? = null, name: String = "Heart emblem (draw-on)",
                 private val color: Int = Color.WHITE, private val glowColor: Int = Color.WHITE) :
    Clip(name, "Path spacing > Draw-on", start, end) {
    override val blocksLight = true
    private val cx = Stage.W / 2; private val cy = Stage.H / 2 + 20f
    private val path = PathSpacing(shape ?: Path().apply {
        moveTo(cx, cy + 120f)
        cubicTo(cx - 260f, cy - 40f, cx - 120f, cy - 220f, cx, cy - 90f)
        cubicTo(cx + 120f, cy - 220f, cx + 260f, cy - 40f, cx, cy + 120f)
        addCircle(cx, cy - 20f, 250f, Path.Direction.CW)
    })
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private fun paint(f: Frame, c: Canvas, mask: Boolean) {
        val k = progress(f.t, drawFrom, drawTo, Ease::inOut)
        line.strokeWidth = if (mask) 10f else 4f
        if (!mask) {
            line.color = glowColor; line.alphaOf(alpha(f.t))
            line.maskFilter = Glow.filter(14f + 10f * f.audio.bass); path.drawPart(c, 0f, k, line); line.maskFilter = null
        }
        line.color = if (mask) Color.BLACK else color; line.alphaOf(alpha(f.t))
        path.drawPart(c, 0f, k, line)
    }
    override fun draw(f: Frame) = paint(f, f.c, false)
    override fun drawMask(f: Frame, c: Canvas) = paint(f, c, true)
}

/** The Audio engine's bars, placed along an arc (Path spacing), growing in with a stagger. */
class ArcBarsClip(start: Double, end: Double, color: Int = Color.WHITE) : Clip("Bars along an arc", "Path spacing + Audio bars", start, end) {
    private val cx = Stage.W / 2; private val cy = Stage.H / 2 + 20f
    private val arc = PathSpacing(Path().apply { addArc(RectF(cx - 360f, cy - 380f, cx + 360f, cy + 340f), 200f, 140f) })
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val rect = RectF()
    override fun draw(f: Frame) {
        val a = alpha(f.t); val n = 36; val bars = f.audio.bars
        arc.place(n) { i, x, y, ang ->
            val grow = stagger(f.t, start, 0.5, i, n, 1.0, Ease::back)
            val v = bars[(i * bars.size / n / 2).coerceIn(0, bars.size - 1)]
            val len = (14f + 110f * v) * grow
            f.c.save(); f.c.translate(x, y); f.c.rotate(ang - 90f)
            p.alphaOf(a * 0.85f); rect.set(-4f, 0f, 4f, len); f.c.drawRoundRect(rect, 4f, 4f, p)
            f.c.restore()
        }
    }
}

/** A row of thin vertical lines with a sideways travelling wave (Wave engine > Side wave + Stagger). */
class LineWaveClip(start: Double, end: Double, color: Int = Color.WHITE) : Clip("Thin line wave", "Wave engine > Side wave", start, end) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; this.color = color }
    override fun draw(f: Frame) {
        val a = alpha(f.t); val n = 28; val bars = f.audio.bars
        for (i in 0 until n) {
            val x = f.W * 0.06f + f.W * 0.88f * i / (n - 1)
            val grow = stagger(f.t, start, 0.6, i, n, 0.9)
            val h = (60f + travellingWave(f.t, x, 600f, 0.6f, 40f) + 60f * bars[(i * 2).coerceAtMost(bars.size - 1)]) * grow
            line.alphaOf(a * 0.6f)
            f.c.drawLine(x, f.H - 60f, x, f.H - 60f - h, line)
        }
    }
}

// ---------------------------------------------------------------- Text

/** Word-by-word line with a highlight box that jumps to the current word (Text animators > WordLine). */
class WordsClip(name: String, words: List<String>, times: List<Double>, private val y: Float, size: Float,
                private val color: Int, private val box: Int, start: Double, end: Double,
                private val x0: Float = Stage.W * 0.16f, private val x1: Float = Stage.W * 0.84f,
                typeface: android.graphics.Typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)) :
    Clip(name, "Text animators", start, end) {
    private val line = WordLine(words, times, size, typeface)
    override fun draw(f: Frame) = line.draw(f.c, f.t, x0, x1, y, color, box, alpha(f.t))
}

/** Typewriter caption in a white box with a blinking cursor. */
class TypewriterClip(text: String, private val x: Float, private val y: Float, start: Double, end: Double,
                     private val ink: Int = Color.rgb(60, 55, 80), private val box: Int = Color.WHITE) :
    Clip("Typewriter caption", "Text animators", start, end) {
    override val fade = 0.4
    private val tw = Typewriter(text, 14f, 34f)
    override fun draw(f: Frame) = tw.draw(f.c, f.t, start + 0.2, x, y, alpha(f.t), ink, box)
}

// ---------------------------------------------------------------- Finishing

/** Full-screen colour wash whose opacity follows [amount] (fade from/to white, flash on a drop). */
class WashClip(name: String, private val color: Int, private val amount: Track, start: Double, end: Double) :
    Clip(name, "Effects engine > Wash", start, end) {
    override val fade = 0.0
    private val p = Paint()
    override fun draw(f: Frame) {
        val a = amount.at(f.t); if (a <= 0f) return
        p.color = color; p.alphaOf(a)
        f.c.drawRect(-60f, -60f, f.W + 60f, f.H + 60f, p)
    }
}

/** Colour grade over the whole picture, blending from [a] to [b] by [mix]. */
class GradeClip(private val a: Grade, private val b: Grade, private val mix: Track, start: Double, end: Double) :
    Clip("Color grade", "Effects engine > Color grade", start, end) {
    private val film = FilmFinish()
    fun begin(f: Frame) = film.beginGrade(f.c, f.W.toInt(), f.H.toInt(), a.to(b, mix.at(f.t)))
    fun endGrade(f: Frame) = film.endGrade(f.c)
    override fun draw(f: Frame) {}
}

/** Film finish over the graded picture: grain, vignette, warm light leak, letterbox bars ([letterbox] 0..1). */
class FilmClip(private val letterbox: Track, start: Double, end: Double, private val grain: Float = 0.10f,
               private val vignette: Float = 0.28f, private val leak: Float = 0.6f, private val leakColor: Int = Color.rgb(255, 170, 120)) :
    Clip("Film finish", "Effects engine > Film finish", start, end) {
    private val film = FilmFinish()
    override fun draw(f: Frame) =
        film.draw(f.c, f.W.toInt(), f.H.toInt(), f.t, grain, vignette, letterbox.at(f.t), leak * (0.6f + 0.4f * f.audio.loud), leakColor)
}

// ---------------------------------------------------------------- Graphic / poster pieces

/** Any [Emitter] as a clip (embers, snow, confetti…): fades each particle over its life, optional glow. */
class EmitterClip(name: String, private val em: Emitter, private val color: Int, start: Double, end: Double,
                  private val glow: Float = 8f, private val opacity: Float = 1f) : Clip(name, "Particle engine", start, end) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    override fun draw(f: Frame) {
        val a = alpha(f.t) * opacity
        val boost = 0.7f + 0.3f * f.audio.high
        em.forEach(f.t) { x, y, size, age, rot, _ ->
            p.alphaOf(a * sin(age * PI.toFloat()) * boost)
            Glow.draw(p, glow, 0.8f) { ParticleDraw.draw(f.c, p, em.shape, x, y, size, rot, em.bitmap) }
        }
    }
}

/**
 * Perspective grid floor (3D > Grid floor): lines on a ground plane that scroll towards the camera, one cell per
 * [beatSec] so it moves in time with the music. Brightens with bass.
 */
class GridFloorClip(start: Double, end: Double, private val beatSec: Double, private val color: Int = Color.WHITE,
                    private val floorY: Float = 260f, private val cell: Float = 220f) : Clip("Grid floor", "3D > Grid floor", start, end) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; this.color = color }
    private val a3 = FloatArray(3); private val b3 = FloatArray(3)
    override fun draw(f: Frame) {
        val a = alpha(f.t) * (0.55f + 0.45f * f.audio.bass)
        val scroll = ((f.t / beatSec) % 1.0).toFloat() * cell
        val far = 4200f; val half = 3000f
        // Lines across (they come towards you).
        var z = cell - scroll
        while (z < far) {
            if (f.cam.project(-half, floorY, z + f.cam.camZ, a3) && f.cam.project(half, floorY, z + f.cam.camZ, b3)) {
                line.alphaOf(a * (1f - z / far) * 0.6f)
                f.c.drawLine(a3[0], a3[1], b3[0], b3[1], line)
            }
            z += cell
        }
        // Lines going away (towards the horizon).
        var x = -half
        while (x <= half) {
            if (f.cam.project(x, floorY, 20f + f.cam.camZ, a3) && f.cam.project(x, floorY, far + f.cam.camZ, b3)) {
                line.alphaOf(a * 0.35f)
                f.c.drawLine(a3[0], a3[1], b3[0], b3[1], line)
            }
            x += cell
        }
    }
}

/**
 * Blinds: horizontal slats across a band of the screen. They block the light, so the rays come through as
 * stripes. [open] (0..1) shrinks the slats; slats drift slowly up.
 */
class BlindsClip(start: Double, end: Double, private val top: Float, private val bottom: Float, private val count: Int,
                 private val open: Track, private val color: Int, private val edge: Int = Color.WHITE) :
    Clip("Light blinds", "Light > Blockers", start, end) {
    override val blocksLight = true
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun slats(f: Frame, c: Canvas, mask: Boolean) {
        val gap = (bottom - top) / count
        val thick = gap * (1f - open.at(f.t)).coerceIn(0.05f, 1f)
        val drift = ((f.t * 12.0) % gap).toFloat()
        val a = alpha(f.t)
        for (i in 0..count) {
            val y = top + i * gap - drift
            if (y + thick < top - gap || y > bottom) continue
            p.color = if (mask) Color.BLACK else color; p.alphaOf(if (mask) 1f else a)
            c.drawRect(-60f, y, f.W + 60f, y + thick, p)
            if (!mask) { p.color = edge; p.alphaOf(a * 0.5f); c.drawRect(-60f, y, f.W + 60f, y + 2f, p) }
        }
    }
    override fun draw(f: Frame) = slats(f, f.c, false)
    override fun drawMask(f: Frame, c: Canvas) { if (alpha(f.t) > 0.3f) slats(f, c, true) }
}

/** Diagonal stripes that sweep across the screen at each of [times] (a transition / accent). */
class StripeWipeClip(private val times: List<Double>, private val colors: IntArray, private val dur: Double = 0.9,
                     start: Double, end: Double) : Clip("Stripe wipes", "Keyframe engine > Transition", start, end) {
    override val fade = 0.0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    override fun draw(f: Frame) {
        for (tw in times) {
            if (f.t < tw || f.t > tw + dur + 0.4) continue
            for ((i, col) in colors.withIndex()) {
                val k = progress(f.t, tw + i * 0.07, tw + i * 0.07 + dur, Ease::inOut)
                val x = lerp(-f.W * 0.7f, f.W * 1.5f, k)
                val w = 220f - i * 40f
                val skew = f.H * 0.45f
                path.reset()
                path.moveTo(x, -10f); path.lineTo(x + w, -10f); path.lineTo(x + w - skew, f.H + 10f); path.lineTo(x - skew, f.H + 10f); path.close()
                p.color = col
                f.c.drawPath(path, p)
            }
        }
    }
}

/** Shapes for [EmblemClip]: a five-point star inside a double ring (a "crest"). */
object EmblemShapes {
    fun starCrest(cx: Float = Stage.W / 2, cy: Float = Stage.H / 2 + 10f, r: Float = 200f): Path = Path().apply {
        for (i in 0..10) {
            val ang = -PI / 2 + i * PI / 5
            val rr = if (i % 2 == 0) r else r * 0.42f
            val x = cx + (rr * kotlin.math.cos(ang)).toFloat(); val y = cy + (rr * kotlin.math.sin(ang)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        addCircle(cx, cy, r * 1.3f, Path.Direction.CW)
        addCircle(cx, cy, r * 1.42f, Path.Direction.CW)
    }
}
