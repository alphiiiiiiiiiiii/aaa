package com.example.musicvisualizer.editor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import com.example.musicvisualizer.motion.LightRays
import com.example.musicvisualizer.motion.MotionAudio
import com.example.musicvisualizer.motion.Rnd

/**
 * Renderer for editor projects: draws a [Project] at any (fractional) frame. The same code draws the editor
 * preview and the export, so what you see is what you get. Layers draw back to front (list order).
 */
class ProjectRenderer {
    private val gens = HashMap<Int, Generator>()
    private val media = MediaCache()
    private val rays = LightRays(maskWidth = 320)
    private val m = Matrix()
    private val silhouette = Paint().apply { colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN) }
    private val alphaPaint = Paint()
    val effects = EffectsPass()

    /** Forget everything that simulates (after a seek or edit). */
    fun reset() { gens.values.forEach { it.reset() }; effects.reset() }

    fun release() { media.release() }
    fun media() = media

    private fun gen(l: Layer): Generator {
        val key = l.s("gen", "sparkles")
        val g = gens[l.id]
        if (g != null && g.kind == key) return g
        return Generator.create(key).also { gens[l.id] = it }
    }

    /** Advances simulated parts (physics, beat-launched bursts) for frame time [t] seconds. */
    fun step(p: Project, frame: Double, dt: Float, audio: MotionAudio) {
        val t = frame / p.fps
        for (l in p.layers) if (l.type == LayerType.GENERATOR && l.visible && l.active(frame)) gen(l).step(t, dt, audio)
    }

    /** Music reaction value for [l] right now (0 when the layer doesn't react). */
    fun music(l: Layer, a: MotionAudio): Float {
        if (l.musicAmount == 0f) return 0f
        val v = when (l.musicSource) { MusicSource.BEAT -> a.beat; MusicSource.BASS -> a.bass; MusicSource.MID -> a.mid; MusicSource.HIGH -> a.high; MusicSource.LOUD -> a.loud }
        return v * l.musicAmount
    }

    /** Layer > Transform: position, scale, rotation (+ parents, + music reaction) as a Matrix. */
    fun layerMatrix(p: Project, l: Layer, frame: Double, a: MotionAudio, out: Matrix) {
        out.reset()
        var cur: Layer? = l
        var guard = 0
        while (cur != null && guard++ < 16) {
            val mr = music(cur, a)
            var sc = cur.p("scale", 1f).at(frame)
            var rot = cur.p("rotation").at(frame)
            var x = cur.p("x", p.width / 2f).at(frame)
            var y = cur.p("y", p.height / 2f).at(frame)
            when (cur.musicTarget) {
                MusicTarget.SCALE -> sc *= 1f + mr * 0.5f
                MusicTarget.ROTATION -> rot += mr * 30f
                MusicTarget.Y -> y -= mr * 80f
                MusicTarget.X -> x += Rnd.wiggle(frame / p.fps, 9f, mr * 40f, cur.id)
                else -> {}
            }
            out.postScale(sc, sc); out.postRotate(rot); out.postTranslate(x, y)
            cur = if (cur.parent != 0) p.layer(cur.parent) else null
        }
    }

    /** Opacity including parents and music reaction. */
    fun opacity(p: Project, l: Layer, frame: Double, a: MotionAudio): Float {
        var o = 1f; var cur: Layer? = l; var guard = 0
        while (cur != null && guard++ < 16) {
            o *= cur.p("opacity", 1f).at(frame).coerceIn(0f, 1f)
            if (cur.musicTarget == MusicTarget.OPACITY) o *= (0.3f + music(cur, a)).coerceIn(0f, 1f).let { if (cur!!.musicAmount == 0f) 1f else it }
            if (!cur.visible) return 0f
            cur = if (cur.parent != 0) p.layer(cur.parent) else null
        }
        return o
    }

    /**
     * Draws the whole project at [frame] into [c] (already in project pixel coordinates).
     * [soloId] draws only that layer (and its parents' transforms); [hidden] layers are skipped.
     */
    fun draw(c: Canvas, p: Project, frame: Double, a: MotionAudio, soloId: Int = 0) {
        val ctx = DrawCtx(p, frame, a, this)
        c.drawColor(p.background)
        for (l in p.layers) {
            if (soloId != 0 && l.id != soloId) continue
            if (!l.visible || !l.active(frame) || l.type == LayerType.GROUP || l.type == LayerType.CUTS) continue
            if (l.s("isMatte") == "1" || cutHidden(p, l, frame)) continue
            if (l.type == LayerType.ADJUST) { effects.adjust(c, ctx, l); continue }
            val op = opacity(p, l, frame, a)
            if (op <= 0.001f) continue
            drawLayer(c, ctx, l, op)
        }
    }

    /**
     * Renders one frame into [target] (a software bitmap, project size x [scale]). Preview and export both use
     * this, so every effect looks the same in both. [effects] needs the bitmap for whole-frame adjustments.
     */
    fun renderFrame(target: android.graphics.Bitmap, p: Project, frame: Double, a: MotionAudio, scale: Float, soloId: Int = 0) {
        val c = Canvas(target)
        c.scale(scale, scale)
        effects.frame = target; effects.scale = scale
        draw(c, p, frame, a, soloId)
    }

    private fun drawLayer(target: Canvas, ctx: DrawCtx, l: Layer, op: Float) {
        val frame = ctx.frame
        // Layer effects (blur, invert, RGB split, matte) draw the layer into its own buffer first.
        val c = effects.beginLayer(target, ctx, l) ?: target
        if (l.type == LayerType.GENERATOR) {
            if (l.s("gen") == "rays") drawRays(c, ctx, l, op)
            else {
                val needLayer = op < 0.99f
                if (needLayer) { alphaPaint.alpha = (op * 255).toInt(); c.saveLayer(null, alphaPaint) }
                gen(l).draw(c, ctx, l)
                if (needLayer) c.restore()
            }
        } else {
            c.save()
            layerMatrix(ctx.p, l, frame, ctx.audio, m)
            c.concat(m)
            LayerDraw.draw(c, ctx, l, op, media)
            c.restore()
        }
        if (c !== target) effects.endLayer(target, ctx, l, this::drawMatte)
    }

    /** Draws layer [id] (used as a matte / mask shape) into [c] in its own transform. */
    private fun drawMatte(c: Canvas, ctx: DrawCtx, id: Int) {
        val l = ctx.p.layer(id) ?: return
        if (!l.active(ctx.frame)) return
        c.save(); layerMatrix(ctx.p, l, ctx.frame, ctx.audio, m); c.concat(m)
        LayerDraw.draw(c, ctx, l, 1f, media)
        c.restore()
    }

    /** Is [l] hidden right now because it belongs to a Cut list and another shot is showing? */
    private fun cutHidden(p: Project, l: Layer, frame: Double): Boolean {
        val parent = if (l.parent != 0) p.layer(l.parent) else null
        if (parent == null || parent.type != LayerType.CUTS) return false
        val shots = p.layers.filter { it.parent == parent.id }
        if (shots.size <= 1) return false
        val idx = Cuts.shotIndex(p, parent, frame, shots.size)
        return shots.getOrNull(idx)?.id != l.id
    }

    /** Silhouette of every light-blocking layer (for light rays). */
    private fun drawBlockers(c: Canvas, ctx: DrawCtx) {
        for (l in ctx.p.layers) {
            if (!l.blocksLight || !l.visible || !l.active(ctx.frame) || l.type == LayerType.GENERATOR) continue
            c.saveLayer(null, silhouette)
            c.save(); layerMatrix(ctx.p, l, ctx.frame, ctx.audio, m); c.concat(m)
            LayerDraw.draw(c, ctx, l, 1f, media)
            c.restore(); c.restore()
        }
    }

    /** Generator "Light rays": a light at the layer's position; layers marked "Blocks light" cast beams. */
    private fun drawRays(c: Canvas, ctx: DrawCtx, l: Layer, op: Float) {
        val f = ctx.frame; val p = ctx.p
        val x = l.p("x", p.width / 2f).at(f); val y = l.p("y", p.height * 0.4f).at(f)
        val r = l.p("size", 90f).at(f) * (1f + 0.2f * music(l, ctx.audio))
        val mc = rays.begin(p.width, p.height)
        val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        mc.drawCircle(x, y, r * 1.2f, pt)
        drawBlockers(mc, ctx)
        pt.color = l.color; pt.alpha = (op * 255).toInt()
        if (l.s("disk", "1") == "1") c.drawCircle(x, y, r, pt)
        rays.render(c, p.width, p.height, x, y, l.color2, l.p("length", 0.6f).at(f), l.p("strength", 1.2f).at(f) * op)
    }

    /** Hit test: topmost visible, unlocked layer under (x, y) in project pixels, or null. */
    fun hit(p: Project, frame: Double, a: MotionAudio, x: Float, y: Float): Layer? {
        val inv = Matrix(); val pt = FloatArray(2)
        for (l in p.layers.asReversed()) {
            if (!l.visible || l.locked || !l.active(frame) || l.type == LayerType.GROUP || l.type == LayerType.ADJUST || l.type == LayerType.CUTS) continue
            if (cutHidden(p, l, frame)) continue
            val b = LayerDraw.bounds(l, frame, media) ?: continue
            layerMatrix(p, l, frame, a, m)
            if (!m.invert(inv)) continue
            pt[0] = x; pt[1] = y; inv.mapPoints(pt)
            if (b.contains(pt[0], pt[1])) return l
        }
        return null
    }

    /** Screen-space corners of a layer's bounds (for the selection box). */
    fun outline(p: Project, l: Layer, frame: Double, a: MotionAudio): FloatArray? {
        val b = LayerDraw.bounds(l, frame, media) ?: return null
        layerMatrix(p, l, frame, a, m)
        val pts = floatArrayOf(b.left, b.top, b.right, b.top, b.right, b.bottom, b.left, b.bottom)
        m.mapPoints(pts)
        return pts
    }

    fun mediaSize(l: Layer): RectF? = LayerDraw.bounds(l, 0.0, media)
}

/** Everything a layer needs while drawing one frame. */
class DrawCtx(val p: Project, val frame: Double, val audio: MotionAudio, val r: ProjectRenderer) {
    val t: Double get() = frame / p.fps
}
