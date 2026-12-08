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

/**
 * "Pastel dawn": a 20-second demo that uses every motion engine once, in the minimal pastel lyric-video style.
 *  0-7 s   sky, sun rising behind clouds (Light rays), lyric words with a jumping highlight box (Text)
 *  4-12 s  eight shapes pop in on a ring (Springs, Stagger, Path spacing) and morph into a wave row (Morph scenes),
 *          beats launch ripples through them (Wave engine)
 *  8-13 s  camera dolly + turn through cloud layers (3D), wireframe needle, typewriter caption
 *  12-17 s Clifford attractor (Chaos), rain with wind (Particles), bouncing balls thrown by the beat (Physics)
 *  15-20 s line-art emblem draws itself (Path spacing > draw-on) with glow, bars along an arc, warm grade, letterbox
 * Designed at 1080 units tall; width follows the screen.
 */
class DemoScene(override val toggles: MotionToggles = MotionToggles()) : MotionScene {
    override val title = "Pastel dawn"
    override val durationSec = 20.0

    private val H = 1080f

    // ---- Shared pieces ----
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskBlack = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
    }
    private val sky = Paint()
    private val rect = RectF()
    private val tmp3 = FloatArray(3)
    private val push = FloatArray(2)

    /** A soft round puff (white centre fading out), drawn scaled for clouds and glows: much faster than blurring. */
    private val puff: Bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        val g = Paint(Paint.ANTI_ALIAS_FLAG)
        g.shader = RadialGradient(64f, 64f, 64f, intArrayOf(Color.WHITE, Color.argb(200, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(64f, 64f, 64f, g)
    }

    private val cam = Camera3D()
    private val rays = LightRays()
    private val film = FilmFinish()
    private val ripples = Ripples(speed = 650f, wavelength = 90f)
    private val bursts = Bursts(life = 1.3f, gravity = 700f)
    private val splashes = Bursts(life = 0.6f, gravity = 2200f, drag = 4f)
    private val springs = Array(8) { Spring(1f, 260f, 9f) }
    private val bodies = Bodies(14, 22f)
    private var bodiesLive = false
    private val attractor = Attractor()
    private val needle = Camera3D.needle()
    private val cube = Camera3D.cube()

    private val sparkles = Emitter(seed = 11, rate = 14f, life = 2.6f, x0 = 0f, x1 = 1f, y0 = 60f, y1 = 1000f,
        vy = -18f, vSpread = 14f, size0 = 6f, size1 = 16f, spin = 40f, shape = ParticleShape.SPARKLE)
    private val rain = Emitter(seed = 23, rate = 120f, life = 1.1f, x0 = -200f, x1 = 1f, y0 = -80f, y1 = -20f,
        vx = 160f, vy = 1050f, vSpread = 60f, wind = 240f, size0 = 14f, size1 = 26f, shape = ParticleShape.DROP)

    private val lyrics = WordLine(listOf("every", "light", "finds", "its", "way", "home"),
        listOf(1.0, 1.6, 2.2, 2.8, 3.4, 4.0), 58f)
    private val caption = Typewriter("now playing — pastel dawn", 14f, 34f)

    private val pastel = intArrayOf(
        0xFFF7B8D0.toInt(), 0xFFB9C6FF.toInt(), 0xFFFFD9A8.toInt(), 0xFFBDEBD9.toInt(),
        0xFFE2C4FF.toInt(), 0xFFFFC2B3.toInt(), 0xFFAEE3FF.toInt(), 0xFFFFF0A8.toInt(),
    )

    // Keyframed values (Keyframe engine > Track).
    private val sunY = Track.of(0.0 to 980f, 5.0 to 330f, 12.0 to 300f, 16.0 to 420f, 20.0 to 380f)
    private val sunX = Track.of(0.0 to 0.62f, 20.0 to 0.55f)
    private val camZ = Track.of(7.5 to 0f, 13.0 to 420f, 16.0 to 260f, 20.0 to 0f)
    private val camYaw = Track.of(7.5 to 0f, 10.5 to -7f, 13.5 to 6f, 16.0 to 0f)
    private val gradeMix = Track.of(14.0 to 0f, 18.5 to 1f)
    private val letterbox = Track.of(16.5 to 0f, 17.8 to 1f, ease = Ease::out)

    override fun reset() {
        ripples.clear(); bursts.clear(); splashes.clear()
        springs.forEach { it.reset(1f) }
        bodiesLive = false
    }

    // ---------------- Simulation (only the parts that need memory) ----------------

    override fun step(t: Double, dt: Float, audio: MotionAudio) {
        val W = widthUnits
        if (audio.beatHit) {
            val seed = (t * 1000).toInt()
            if (t in 4.5..11.5 && toggles.waves) ripples.launch(t, W / 2, H / 2 + 40f, 26f + 30f * audio.bass)
            if (t in 4.0..11.5 && toggles.physics) springs.forEachIndexed { i, s -> s.kick(4f + 3f * audio.bass * Rnd.f(seed, i)) }
            if (t in 12.2..17.0 && toggles.particles) {
                repeat(3) { k -> splashes.add(t, Rnd.range(seed, k, 80f, W - 80f), H - 120f, 10, 260f, seed + k, upOnly = true) }
            }
            if (t >= 16.0 && toggles.particles) bursts.add(t, W / 2, H / 2 + 20f, 26, 520f + 300f * audio.bass, seed)
            if (bodiesLive && toggles.physics && t < 17.0) bodies.launchAll(700f + 900f * audio.bass, seed)
        }
        ripples.prune(t); bursts.prune(t); splashes.prune(t)
        for (s in springs) s.step(dt)

        if (t >= 12.5 && !bodiesLive) {
            for (i in 0 until bodies.count) bodies.place(i, W * (0.2f + 0.6f * Rnd.f(77, i)), -60f - i * 50f, Rnd.range(78, i, -120f, 120f))
            bodiesLive = true
        }
        if (bodiesLive) {
            val n = max(1, (dt / 0.004f).toInt())
            repeat(n) { bodies.step(dt / n, 0f, W, H - 120f) }
            if (t >= 17.0) bodies.gravity = -600f else bodies.gravity = 1800f // they float away at the end
        }
    }

    private var widthUnits = 1920f

    // ---------------- Drawing ----------------

    override fun draw(c: Canvas, w: Int, h: Int, t: Double, audio: MotionAudio, timer: EngineTimer?) {
        val s = h / H
        val W = w / s
        widthUnits = W
        val tg = toggles

        // Gentle camera shake on strong beats (Random engine > Wiggle).
        val shakeX = Rnd.wiggle(t, 7f, 9f * audio.beat, 3)
        val shakeY = Rnd.wiggle(t, 7f, 6f * audio.beat, 4)

        val grade = Grade.DREAMY.to(Grade.WARM, gradeMix.at(t))
        if (tg.grade) film.beginGrade(c, w, h, grade)
        c.save()
        c.scale(s, s)
        c.translate(shakeX, shakeY)

        cam.cx = W / 2; cam.cy = H / 2
        if (tg.camera3d) { cam.camZ = camZ.at(t); cam.yaw = camYaw.at(t); cam.camX = Rnd.wiggle(t, 0.3f, 30f, 8) }
        else { cam.camZ = 0f; cam.yaw = 0f; cam.camX = 0f }

        // Sky: vertical gradient that slowly shifts colour through the piece.
        val k = (t / durationSec).toFloat()
        val top = lerpColor(0xFFB8B5F0.toInt(), 0xFFE7B6E6.toInt(), k)
        val bottom = lerpColor(0xFFFFD6CC.toInt(), 0xFFFFE2B8.toInt(), k)
        sky.shader = LinearGradient(0f, 0f, 0f, H, top, bottom, Shader.TileMode.CLAMP)
        c.drawRect(-40f, -40f, W + 40f, H + 40f, sky)

        // Sun, far away (z = 1600) so it barely moves with the camera.
        val sunWorldX = W * sunX.at(t) - W / 2
        val sunWorldY = sunY.at(t) - H / 2
        cam.project(sunWorldX, sunWorldY, 1600f, tmp3)
        val sx = tmp3[0]; val sy = tmp3[1]
        val sunR = 70f * tmp3[2] * 2.3f * (1f + 0.12f * audio.bass)
        drawPuff(c, sx, sy, sunR * 4.5f, Color.argb(150, 255, 236, 200))
        p.color = Color.rgb(255, 248, 230); c.drawCircle(sx, sy, sunR, p)

        timer.time("Renderer > Clouds") { drawClouds(c, t, W, null) }

        // Light rays: sun is the light, clouds (and other solid things) block it.
        if (tg.lightRays) timer.time("Effects engine > Light rays") {
            val mc = rays.begin(w, h)
            mc.scale(s, s)
            p.color = Color.WHITE; mc.drawCircle(sx, sy, sunR * 1.25f, p)
            drawPuff(mc, sx, sy, sunR * 3f, Color.argb(160, 255, 255, 255))
            drawClouds(mc, t, W, maskBlack)
            drawShapes(mc, t, W, audio, maskOnly = true)
            val strength = (0.9f + 1.4f * audio.bass) * (0.55f + 0.45f * presence(t, 0.0, 20.0, 0.1, 1.0))
            c.save(); c.scale(1f / s, 1f / s)
            rays.render(c, w, h, sx * s, sy * s, Color.rgb(255, 236, 205), 0.55f, strength)
            c.restore()
        }

        if (tg.waves) timer.time("Wave engine > Ripple rings") {
            line.strokeWidth = 2.5f; line.maskFilter = null
            ripples.forEachRing(t) { x, y, r, a ->
                line.color = Color.WHITE; line.alpha = (a * 160).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, r, line)
            }
        }

        timer.time("Morph scenes + Springs") { drawShapes(c, t, W, audio, maskOnly = false) }
        if (tg.camera3d) timer.time("3D > Wireframe") { drawWireframes(c, t, W, audio) }
        if (tg.chaos) timer.time("Chaos > Attractor") { drawAttractor(c, t, W, audio) }
        timer.time("Particle engine") { drawParticles(c, t, W, audio) }
        if (tg.physics) timer.time("Physics engine > Bodies") { drawBodies(c, t) }
        timer.time("Path spacing > Draw-on + Bars") { drawFinale(c, t, W, audio) }
        if (tg.text) timer.time("Text animators") {
            lyrics.draw(c, t, W * 0.16f, W * 0.84f, 150f, Color.rgb(70, 60, 95), Color.argb(200, 255, 176, 208), presence(t, 0.6, 7.5, 0.4, 0.8))
            caption.draw(c, t, 8.6, 90f, H - 110f, presence(t, 8.4, 13.2, 0.3, 0.5), Color.rgb(60, 55, 80), Color.WHITE)
        }

        // Fade in from white at the start and out to white at the end.
        val fade = max(1f - progress(t, 0.0, 0.8), progress(t, 19.2, 20.0))
        if (fade > 0f) { p.color = Color.WHITE; p.alpha = (fade * 255).toInt(); c.drawRect(-40f, -40f, W + 40f, H + 40f, p) }
        c.restore()
        if (tg.grade) film.endGrade(c)

        if (tg.film) timer.time("Effects engine > Film finish") {
            film.draw(c, w, h, t, grain = 0.10f, vignetteAmt = 0.28f, letterbox = letterbox.at(t), leakAmt = 0.6f + 0.4f * audio.loud)
        }
    }

    private val tints = HashMap<Int, PorterDuffColorFilter>()

    private fun drawPuff(c: Canvas, x: Float, y: Float, r: Float, color: Int, paint: Paint? = null) {
        rect.set(x - r, y - r, x + r, y + r)
        val pp = paint ?: bmpPaint.also {
            val opaque = color or 0xFF000000.toInt()
            it.colorFilter = tints.getOrPut(opaque) { PorterDuffColorFilter(opaque, PorterDuff.Mode.MULTIPLY) }
            it.alpha = Color.alpha(color)
        }
        c.drawBitmap(puff, null, rect, pp)
    }

    /** Clouds in three depth layers (3D parallax): each cloud = a few soft puffs, drifting with wind noise. */
    private fun drawClouds(c: Canvas, t: Double, W: Float, mask: Paint?) {
        val layers = floatArrayOf(900f, 450f, 60f)
        for ((li, z) in layers.withIndex()) {
            val count = 5 + li
            for (ci in 0 until count) {
                val seed = li * 100 + ci
                val span = W * 1.9f
                var x = Rnd.f(seed, 0) * span + t.toFloat() * (10f + li * 14f) + Rnd.wiggle(t, 0.2f, 20f, seed)
                x = ((x % span) + span) % span - span * 0.2f
                val y = Rnd.range(seed, 1, 180f, 640f) + li * 70f
                cam.project(x - W / 2, y - H / 2, z, tmp3)
                val sc = tmp3[2]
                val baseR = Rnd.range(seed, 2, 70f, 130f) * (0.8f + li * 0.25f)
                val col = lerpColor(Color.WHITE, 0xFFF3D6F0.toInt(), li / 2f)
                for (pi in 0 until 6) {
                    val ox = (pi - 2.5f) * baseR * 0.55f
                    val oy = -sin(pi / 5f * PI.toFloat()) * baseR * 0.45f + Rnd.range(seed, 10 + pi, -10f, 10f)
                    val r = baseR * Rnd.range(seed, 20 + pi, 0.6f, 1.05f) * sc
                    drawPuff(c, tmp3[0] + ox * sc, tmp3[1] + oy * sc, r * 1.25f, col and 0x00FFFFFF or (0xE6 shl 24), mask)
                }
            }
        }
    }

    // ---------------- Morph scenes + springs + ripples ----------------

    private val ringPath = Path()
    private val wavePath = Path()
    private var pathW = -1f
    private var ring: PathSpacing? = null
    private var wave: PathSpacing? = null

    private fun ensurePaths(W: Float) {
        if (pathW == W) return
        pathW = W
        ringPath.reset(); ringPath.addCircle(W / 2, H / 2 + 40f, 210f, Path.Direction.CW)
        wavePath.reset(); wavePath.moveTo(W * 0.12f, H / 2 + 60f)
        val n = 40
        for (i in 1..n) { val x = W * 0.12f + W * 0.76f * i / n; wavePath.lineTo(x, H / 2 + 60f + 90f * sin(i / n.toFloat() * 2f * PI.toFloat())) }
        ring = PathSpacing(ringPath, true); wave = PathSpacing(wavePath)
    }

    private fun drawShapes(c: Canvas, t: Double, W: Float, audio: MotionAudio, maskOnly: Boolean) {
        val alphaAll = presence(t, 4.0, 11.8, 0.2, 0.8)
        if (alphaAll <= 0f) return
        ensurePaths(W)
        val n = 8
        val a = arrayOfNulls<MorphState>(n); val b = arrayOfNulls<MorphState>(n)
        ring!!.place(n, shift = (t * 0.04).toFloat(), closed = true) { i, x, y, ang -> a[i] = MorphState(x, y, 46f, ang, 1f, pastel[i]) }
        wave!!.place(n) { i, x, y, ang -> b[i] = MorphState(x, y, 40f, ang + 45f, 0.25f, pastel[(i + 3) % n]) }
        val morph = progress(t, 6.5, 8.2, Ease::inOut)
        for (i in 0 until n) {
            val pop = stagger(t, 4.0, 0.7, i, n, 0.8, Ease::back)
            if (pop <= 0f) continue
            val st = a[i]!!.to(b[i]!!, stagger(t, 6.5, 1.2, i, n, 0.5, Ease::inOut).coerceAtMost(morph + 0.3f))
            var x = st.x; var y = st.y
            if (toggles.waves) { ripples.push(x, y, t, push); x += push[0]; y += push[1] }
            val scale = pop * (if (toggles.physics) springs[i].value else 1f)
            val size = st.size * scale
            c.save(); c.translate(x, y); c.rotate(st.rot)
            // Morph: a rounded square whose corner radius goes from full circle (1) to soft square (0.25).
            rect.set(-size, -size, size, size)
            val corner = size * st.round
            if (maskOnly) { p.color = Color.BLACK; p.alpha = (alphaAll * 255).toInt(); c.drawRoundRect(rect, corner, corner, p) }
            else {
                p.color = st.color; p.alpha = (alphaAll * 255).toInt()
                if (toggles.glow) Glow.draw(p, 26f, 0.7f) { c.drawRoundRect(rect, corner, corner, p) } else c.drawRoundRect(rect, corner, corner, p)
                line.color = Color.WHITE; line.alpha = (alphaAll * 200).toInt(); line.strokeWidth = 3f; line.maskFilter = null
                rect.inset(10f, 10f); c.drawRoundRect(rect, corner * 0.8f, corner * 0.8f, line)
            }
            c.restore()
        }
    }

    // ---------------- 3D wireframes ----------------

    private fun drawWireframes(c: Canvas, t: Double, W: Float, audio: MotionAudio) {
        val a = presence(t, 8.0, 13.5, 0.6, 0.8)
        if (a <= 0f) return
        line.color = Color.WHITE; line.alpha = (a * 230).toInt(); line.strokeWidth = 2.5f
        val spin = (t * 70).toFloat() + 40f * audio.bass
        if (toggles.glow) {
            line.maskFilter = Glow.filter(10f)
            cam.drawMesh(c, needle, W * 0.28f, -40f, 250f, 20f, spin, 25f, 230f, line)
            line.maskFilter = null
        }
        cam.drawMesh(c, needle, W * 0.28f, -40f, 250f, 20f, spin, 25f, 230f, line)
        line.color = 0xFFB9A8FF.toInt(); line.alpha = (a * 200).toInt(); line.strokeWidth = 2f
        cam.drawMesh(c, cube, -W * 0.3f, 60f, 500f, spin * 0.6f, spin * 0.4f, 10f, 80f * (1f + 0.25f * audio.beat), line)
    }

    // ---------------- Chaos ----------------

    private val chaosPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND }

    private fun drawAttractor(c: Canvas, t: Double, W: Float, audio: MotionAudio) {
        val a = presence(t, 12.0, 16.8, 0.8, 0.8)
        if (a <= 0f) return
        val tt = t.toFloat()
        chaosPaint.color = Color.rgb(120, 90, 170); chaosPaint.alpha = (a * 70).toInt()
        attractor.draw(c, W / 2, H / 2 - 20f, 190f,
            -1.4f + 0.2f * sin(tt * 0.5f) + 0.15f * audio.mid, 1.6f + 0.1f * audio.high,
            1.0f + 0.1f * sin(tt * 0.3f), 0.7f + 0.12f * audio.bass, chaosPaint)
    }

    // ---------------- Particles ----------------

    private fun drawParticles(c: Canvas, t: Double, W: Float, audio: MotionAudio) {
        if (!toggles.particles) return
        sparkles.x1 = W
        p.color = Color.WHITE
        val glow = toggles.glow
        sparkles.forEach(t) { x, y, size, age, rot, r ->
            val tw = 0.5f + 0.5f * sin(age * 12f + r * 20f) * (0.6f + 0.4f * audio.high)
            p.alpha = (255 * sin(age * PI.toFloat()) * tw).toInt().coerceIn(0, 255)
            if (glow) Glow.draw(p, 8f, 0.8f) { ParticleDraw.draw(c, p, ParticleShape.SPARKLE, x, y, size, rot) }
            else ParticleDraw.draw(c, p, ParticleShape.SPARKLE, x, y, size, rot)
        }
        val ra = presence(t, 12.0, 17.0, 0.8, 0.8)
        if (ra > 0f) {
            rain.x1 = W
            p.color = Color.rgb(140, 150, 210)
            rain.forEach(t) { x, y, size, _, _, _ ->
                if (y < H - 120f) { p.alpha = (ra * 150).toInt(); ParticleDraw.draw(c, p, ParticleShape.DROP, x, y, size, -8f) }
            }
            p.color = Color.rgb(170, 180, 235)
            splashes.forEach(t) { x, y, age, _ -> p.alpha = (ra * 200 * (1f - age)).toInt(); c.drawCircle(x, min(y, H - 118f), 3.5f, p) }
            line.color = Color.WHITE; line.alpha = (ra * 120).toInt(); line.strokeWidth = 2f; line.maskFilter = null
            c.drawLine(0f, H - 118f, W, H - 118f, line)
        }
        p.color = Color.rgb(255, 230, 245)
        bursts.forEach(t) { x, y, age, r ->
            p.alpha = (255 * (1f - age)).toInt()
            ParticleDraw.draw(c, p, ParticleShape.SPARKLE, x, y, 7f + 9f * r, r * 360f)
        }
    }

    private fun drawBodies(c: Canvas, t: Double) {
        if (!bodiesLive) return
        val a = presence(t, 12.5, 19.5, 0.3, 1.5)
        for (i in 0 until bodies.count) {
            p.color = pastel[i % pastel.size]; p.alpha = (a * 255).toInt()
            c.drawCircle(bodies.x[i], bodies.y[i], bodies.radius, p)
            line.color = Color.WHITE; line.alpha = (a * 180).toInt(); line.strokeWidth = 2f
            c.drawCircle(bodies.x[i] - 6f, bodies.y[i] - 6f, bodies.radius * 0.35f, line)
        }
    }

    // ---------------- Finale: draw-on emblem, bars along an arc, staggered lines ----------------

    private val emblem = Path()
    private var emblemW = -1f
    private var emblemPS: PathSpacing? = null
    private var arcPS: PathSpacing? = null

    private fun drawFinale(c: Canvas, t: Double, W: Float, audio: MotionAudio) {
        val a = presence(t, 15.0, 20.0, 0.4, 0.6)
        if (a <= 0f) return
        if (emblemW != W) {
            emblemW = W
            val cx = W / 2; val cy = H / 2 + 20f
            emblem.reset()
            // A heart outline with a circle around it: simple line art.
            emblem.moveTo(cx, cy + 120f)
            emblem.cubicTo(cx - 260f, cy - 40f, cx - 120f, cy - 220f, cx, cy - 90f)
            emblem.cubicTo(cx + 120f, cy - 220f, cx + 260f, cy - 40f, cx, cy + 120f)
            emblem.addCircle(cx, cy - 20f, 250f, Path.Direction.CW)
            emblemPS = PathSpacing(emblem, false)
            val arc = Path(); arc.addArc(RectF(cx - 360f, cy - 380f, cx + 360f, cy + 340f), 200f, 140f)
            arcPS = PathSpacing(arc)
        }
        // Draw-on with glow.
        val drawn = progress(t, 15.2, 17.6, Ease::inOut)
        line.color = Color.WHITE; line.alpha = (a * 255).toInt(); line.strokeWidth = 4f
        if (toggles.glow) { line.maskFilter = Glow.filter(14f + 10f * audio.bass); emblemPS!!.drawPart(c, 0f, drawn, line); line.maskFilter = null }
        emblemPS!!.drawPart(c, 0f, drawn, line)

        // Bars along an arc (reuses the Audio engine's bars).
        val bars = 36
        p.color = Color.WHITE
        arcPS!!.place(bars) { i, x, y, ang ->
            val grow = stagger(t, 16.0, 0.5, i, bars, 1.0, Ease::back)
            val v = audio.bars[(i * audio.bars.size / bars / 2).coerceIn(0, audio.bars.size - 1)]
            val len = (14f + 110f * v) * grow
            c.save(); c.translate(x, y); c.rotate(ang - 90f)
            p.alpha = (a * 220).toInt()
            rect.set(-4f, 0f, 4f, len); c.drawRoundRect(rect, 4f, 4f, p)
            c.restore()
        }

        // Thin vertical lines with a sideways travelling wave (Wave engine > Side wave + Stagger).
        line.strokeWidth = 2f; line.color = Color.WHITE
        val nLines = 28
        for (i in 0 until nLines) {
            val x = W * 0.06f + W * 0.88f * i / (nLines - 1)
            val grow = stagger(t, 16.4, 0.6, i, nLines, 0.9)
            val hgt = (60f + travellingWave(t, x, 600f, 0.6f, 40f) + 60f * audio.bars[(i * 2).coerceAtMost(audio.bars.size - 1)]) * grow
            line.alpha = (a * 150).toInt()
            c.drawLine(x, H - 60f, x, H - 60f - hgt, line)
        }
    }
}
