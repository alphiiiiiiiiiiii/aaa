package com.example.musicvisualizer.editor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.example.musicvisualizer.motion.ArcBarsClip
import com.example.musicvisualizer.motion.AttractorClip
import com.example.musicvisualizer.motion.BallsClip
import com.example.musicvisualizer.motion.BeatBurstsClip
import com.example.musicvisualizer.motion.Bursts
import com.example.musicvisualizer.motion.Clip
import com.example.musicvisualizer.motion.CloudsClip
import com.example.musicvisualizer.motion.Emitter
import com.example.musicvisualizer.motion.EmitterClip
import com.example.musicvisualizer.motion.Frame
import com.example.musicvisualizer.motion.GridFloorClip
import com.example.musicvisualizer.motion.LineWaveClip
import com.example.musicvisualizer.motion.MotionAudio
import com.example.musicvisualizer.motion.ParticleShape
import com.example.musicvisualizer.motion.RainClip
import com.example.musicvisualizer.motion.Rnd
import com.example.musicvisualizer.motion.Stage
import com.example.musicvisualizer.motion.StripeWipeClip
import com.example.musicvisualizer.motion.WireframeClip
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Generator layers: procedural visuals. Most reuse the Motion lab clips unchanged (drawn on a 1920x1080 stage that
 * is scaled to cover the project); scribbles, glyphs, splatter and glitch blocks are new (collage style).
 */
abstract class Generator(val kind: String) {
    open fun reset() {}
    open fun step(t: Double, dt: Float, audio: MotionAudio) {}
    abstract fun draw(c: Canvas, ctx: DrawCtx, l: Layer)

    companion object {
        /** Kind id to label, in menu order. */
        val kinds = listOf(
            "sparkles" to "Sparkles", "embers" to "Rising embers", "rain" to "Rain + splashes", "clouds" to "Clouds",
            "rays" to "Light rays (+ light)", "grid" to "3D grid floor", "wireframe" to "Wireframe needle + cube",
            "attractor" to "Chaos attractor", "balls" to "Bouncing balls (physics)", "bursts" to "Beat bursts",
            "linewave" to "Thin line wave", "arcbars" to "Audio bars on an arc", "stripes" to "Stripe wipe",
            "scribble" to "Scribble lines", "glyphs" to "Glyph scatter", "splatter" to "Ink splatter", "glitch" to "Glitch blocks",
        )

        fun create(kind: String): Generator = when (kind) {
            "scribble" -> Scribble()
            "glyphs" -> Glyphs()
            "splatter" -> Splatter()
            "glitch" -> GlitchBlocks()
            else -> ClipGen(kind)
        }
    }
}

/** Wraps a Motion lab clip as a generator (always "on"; the layer's start/end decide when it shows). */
class ClipGen(kind: String) : Generator(kind) {
    private val frame = Frame()
    private var clip: Clip? = null
    private var builtFor = 0

    private fun build(l: Layer): Clip {
        val sig = l.color * 31 + l.color2
        clip?.let { if (builtFor == sig) return it }
        val a = -1e9; val b = 1e9
        val c = when (kind) {
            "embers" -> EmitterClip("Embers", Emitter(seed = 31, rate = 40f, life = 3.2f, x0 = 0f, x1 = Stage.W, y0 = Stage.H + 20f, y1 = Stage.H + 60f,
                vy = -330f, vSpread = 60f, wind = 160f, size0 = 3f, size1 = 7f, shape = ParticleShape.DOT), l.color, a, b, glow = 10f)
            "sparkles" -> EmitterClip("Sparkles", Emitter(seed = 11, rate = 14f, life = 2.6f, x0 = 0f, x1 = Stage.W, y0 = 60f, y1 = 1000f,
                vy = -18f, vSpread = 14f, size0 = 6f, size1 = 16f, spin = 40f, shape = ParticleShape.SPARKLE), l.color, a, b)
            "rain" -> RainClip(a, b)
            "clouds" -> CloudsClip(a, b)
            "grid" -> GridFloorClip(a, b, beatSec = 0.5, color = l.color)
            "wireframe" -> WireframeClip(a, b, l.color, l.color2)
            "attractor" -> AttractorClip(a, b, l.color, 90)
            "balls" -> BallsClip(a, b, floatAt = b, colors = intArrayOf(l.color, l.color2, Color.WHITE))
            "bursts" -> BeatBurstsClip(a, b, color = l.color)
            "linewave" -> LineWaveClip(a, b, l.color)
            "arcbars" -> ArcBarsClip(a, b, l.color)
            "stripes" -> StripeWipeClip(listOf(0.0), intArrayOf(l.color, Color.WHITE, l.color2), 0.9, a, b)
            else -> EmitterClip("?", Emitter(1, 0f, 1f, 0f, 1f, 0f, 1f), l.color, a, b)
        }
        clip = c; builtFor = sig
        return c
    }

    override fun reset() { clip?.reset() }
    override fun step(t: Double, dt: Float, audio: MotionAudio) { clip?.step(t, dt, audio) }

    override fun draw(c: Canvas, ctx: DrawCtx, l: Layer) {
        val clip = build(l)
        val p = ctx.p
        // Stripe wipes run from the layer's start; everything else uses absolute time.
        val t = if (kind == "stripes") ctx.t - l.startFrame / p.fps.toDouble() else ctx.t
        val s = max(p.width / Stage.W, p.height / Stage.H)
        c.save()
        c.translate((p.width - Stage.W * s) / 2f, (p.height - Stage.H * s) / 2f)
        c.scale(s, s)
        frame.c = c; frame.t = t; frame.audio = ctx.audio
        clip.prepare(frame)
        clip.draw(frame)
        c.restore()
    }
}

/** Collage > Scribble lines: chaotic hand-drawn loops that draw themselves on and grow (seeded, so repeatable). */
class Scribble : Generator("scribble") {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    override fun draw(c: Canvas, ctx: DrawCtx, l: Layer) {
        val f = ctx.frame; val pr = ctx.p
        val count = l.p("count", 6f).at(f).toInt().coerceIn(1, 40)
        val grow = l.p("grow", 1f).at(f).coerceAtLeast(0.01f) // seconds to fully draw
        val local = (ctx.t - l.startFrame / pr.fps.toDouble()).toFloat()
        val reveal = (local / grow).coerceIn(0f, 1f)
        val spread = l.p("spread", 0.5f).at(f)
        val cx = l.p("x", pr.width / 2f).at(f); val cy = l.p("y", pr.height / 2f).at(f)
        p.color = l.color; p.strokeWidth = l.p("width", 9f).at(f)
        p.alpha = (ctx.r.opacity(pr, l, f, ctx.audio) * 255).toInt()
        val seed = l.p("seed", 1f).at(f).toInt() + l.id * 17
        for (k in 0 until count) {
            val path = Path()
            val pts = 26
            var x = cx; var y = cy
            path.moveTo(x, y)
            val radius = pr.width * spread * Rnd.range(seed, k, 0.4f, 1f)
            for (i in 1..pts) {
                val ang = Rnd.range(seed + k * 7, i, 0f, 2f * PI.toFloat())
                val r = radius * Rnd.range(seed + k * 13, i, 0.2f, 1f)
                val nx = cx + cos(ang) * r; val ny = cy + sin(ang) * r * 0.7f
                path.quadTo(x + (nx - x) * 1.6f, y + (ny - y) * 0.2f, (x + nx) / 2, (y + ny) / 2)
                x = nx; y = ny
            }
            val pm = android.graphics.PathMeasure(path, false)
            val seg = Path()
            val start = k / count.toFloat() * 0.5f
            val kk = ((reveal - start) / (1f - start)).coerceIn(0f, 1f)
            pm.getSegment(0f, pm.length * kk, seg, true)
            c.drawPath(seg, p)
        }
    }
}

/** Collage > Glyph scatter: tiny hand-drawn marks scattered over the page, drifting and flickering. */
class Glyphs : Generator("glyphs") {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.5f }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas, ctx: DrawCtx, l: Layer) {
        val f = ctx.frame; val pr = ctx.p; val t = ctx.t
        val n = l.p("count", 40f).at(f).toInt().coerceIn(1, 300)
        val size = l.p("size", 22f).at(f)
        val op = ctx.r.opacity(pr, l, f, ctx.audio)
        p.color = l.color; dot.color = l.color2
        val seed = l.id * 101
        for (i in 0 until n) {
            val x = Rnd.f(seed, i * 3) * pr.width + Rnd.wiggle(t, 0.4f, 14f, seed + i)
            val y = Rnd.f(seed, i * 3 + 1) * pr.height + Rnd.wiggle(t, 0.4f, 14f, seed + i + 999)
            val flick = if (Rnd.f(seed + (t * 8).toInt(), i) > 0.08f) 1f else 0.2f
            p.alpha = (op * 255 * flick).toInt(); dot.alpha = p.alpha
            val path = Path(); path.moveTo(x, y)
            for (k in 1..4) path.lineTo(x + Rnd.range(seed + i, k * 2, -size, size), y + Rnd.range(seed + i, k * 2 + 1, -size, size))
            c.drawPath(path, p)
            if (Rnd.f(seed + 5, i) > 0.5f) c.drawCircle(x + size * 0.3f, y, size * 0.18f, dot)
        }
    }
}

/** Collage > Ink splatter: on each beat (or every N frames) an ink burst of dots and streaks. */
class Splatter : Generator("splatter") {
    private val bursts = Bursts(life = 0.9f, gravity = 300f, drag = 5f)
    private var lastSpawn = -1.0
    private var pendingT = -1.0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun reset() { bursts.clear(); lastSpawn = -1.0 }
    override fun step(t: Double, dt: Float, audio: MotionAudio) {
        if (audio.beatHit) pendingT = t
        bursts.prune(t)
    }
    override fun draw(c: Canvas, ctx: DrawCtx, l: Layer) {
        val pr = ctx.p; val t = ctx.t
        val every = l.p("every", 0f).at(ctx.frame) // frames; 0 = on beats
        val spawn = if (every > 0f) ((ctx.frame - l.startFrame) % every.toDouble()) < 1.0 else pendingT >= 0
        if (spawn && t - lastSpawn > 0.05) {
            val seed = (t * 1000).toInt()
            val n = l.p("count", 3f).at(ctx.frame).toInt().coerceIn(1, 10)
            repeat(n) { k -> bursts.add(t, Rnd.range(seed, k, 0.1f, 0.9f) * pr.width, Rnd.range(seed, k + 50, 0.3f, 0.8f) * pr.height, 40, l.p("power", 900f).at(ctx.frame), seed + k) }
            lastSpawn = t; pendingT = -1.0
        }
        p.color = l.color
        val op = ctx.r.opacity(pr, l, ctx.frame, ctx.audio)
        bursts.forEach(t) { x, y, age, r ->
            p.alpha = (op * 255 * (1f - age)).toInt().coerceIn(0, 255)
            c.drawCircle(x, y, 2f + 7f * r * (1f - age), p)
        }
    }
}

/** Collage > Glitch blocks: dark rectangles that pop in and out every few frames with white slashes. */
class GlitchBlocks : Generator("glitch") {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND }
    override fun draw(c: Canvas, ctx: DrawCtx, l: Layer) {
        val pr = ctx.p
        val hold = l.p("hold", 3f).at(ctx.frame).coerceAtLeast(1f)
        val step = (ctx.frame / hold).toInt() + (if (ctx.audio.beatHit && l.musicAmount > 0f) 7 else 0)
        val n = l.p("count", 10f).at(ctx.frame).toInt().coerceIn(1, 60)
        val op = ctx.r.opacity(pr, l, ctx.frame, ctx.audio)
        p.color = l.color; line.color = l.color2
        for (i in 0 until n) {
            val sd = step * 131 + i
            if (Rnd.f(sd, 0) < 0.25f) continue
            val w = Rnd.range(sd, 1, 0.02f, 0.12f) * pr.width
            val h = Rnd.range(sd, 2, 0.05f, 0.5f) * pr.height
            val x = Rnd.f(sd, 3) * (pr.width - w); val y = Rnd.f(sd, 4) * (pr.height - h)
            p.alpha = (op * 225).toInt(); c.drawRect(x, y, x + w, y + h, p)
            line.alpha = (op * 255).toInt()
            if (Rnd.f(sd, 5) > 0.4f) c.drawLine(x, y + h * Rnd.f(sd, 6), x + w, y + h * Rnd.f(sd, 7), line)
        }
    }
}
