package com.example.musicvisualizer.editor

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import com.example.musicvisualizer.motion.FilmFinish
import com.example.musicvisualizer.motion.Grade
import com.example.musicvisualizer.motion.Rnd

/** Effect kinds (Effects engine). Per layer: blur, invert, rgbsplit, matte, tint. On adjustment layers: also grade, film, flash. */
object Fx {
    const val BLUR = "blur"; const val INVERT = "invert"; const val RGB = "rgbsplit"; const val MATTE = "matte"
    const val TINT = "tint"; const val GRADE = "grade"; const val FILM = "film"; const val FLASH = "flash"; const val SHAKE = "shake"
    val layerKinds = listOf(BLUR, INVERT, RGB, TINT, MATTE)
    val adjustKinds = listOf(GRADE, FILM, INVERT, RGB, BLUR, FLASH, TINT)
    fun label(k: String) = when (k) {
        BLUR -> "Blur"; INVERT -> "Invert"; RGB -> "RGB split"; MATTE -> "Matte (mask by layer)"; TINT -> "Tint"
        GRADE -> "Color grade"; FILM -> "Film finish"; FLASH -> "Flash"; SHAKE -> "Shake"; else -> k
    }
}

/**
 * Effects pass: layer effects (drawn through a per-layer buffer) and adjustment layers (applied to everything
 * already drawn in the frame). Software-only so preview and export match exactly.
 */
class EffectsPass {
    /** The frame being rendered (set by ProjectRenderer.renderFrame) and its scale (preview quality). */
    var frame: Bitmap? = null
    var scale = 1f
    private var layerBuf: Bitmap? = null
    private var tmp: Bitmap? = null
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val film = FilmFinish()

    fun reset() {}

    private fun buffer(old: Bitmap?, like: Bitmap): Bitmap =
        if (old != null && old.width == like.width && old.height == like.height && !old.isRecycled) old.also { it.eraseColor(Color.TRANSPARENT) }
        else Bitmap.createBitmap(like.width, like.height, Bitmap.Config.ARGB_8888)

    /**
     * Depth of field: blur radius for [l] from its "depth" and the project's "focus" depth and "dof" strength
     * (blur pixels per 100 depth units away from focus). Both are keyframeable, so focus can rack between layers.
     */
    fun depthBlur(ctx: DrawCtx, l: Layer): Float {
        val strength = ctx.p.props["dof"]?.at(ctx.frame) ?: return 0f
        if (strength <= 0f) return 0f
        val depth = l.props["depth"]?.at(ctx.frame) ?: 0f
        val focus = ctx.p.props["focus"]?.at(ctx.frame) ?: 0f
        return (kotlin.math.abs(depth - focus) / 100f * strength).coerceAtMost(120f)
    }

    private fun needsBuffer(ctx: DrawCtx, l: Layer) = l.effects.isNotEmpty() || depthBlur(ctx, l) * scale >= 1f

    /** Starts drawing [l] into its own buffer if it has effects or depth blur; returns that canvas (or null = draw directly). */
    fun beginLayer(target: Canvas, ctx: DrawCtx, l: Layer): Canvas? {
        val f = frame ?: return null
        if (!needsBuffer(ctx, l)) return null
        val b = buffer(layerBuf, f).also { layerBuf = it }
        return Canvas(b).also { it.scale(scale, scale) }
    }

    /** Applies [l]'s effects to its buffer and composites it onto [target]. */
    fun endLayer(target: Canvas, ctx: DrawCtx, l: Layer, drawMatte: (Canvas, DrawCtx, Int) -> Unit) {
        val buf = layerBuf ?: return
        for (e in l.effects) {
            val amt = e.amount.at(ctx.frame)
            when (e.kind) {
                Fx.MATTE -> {
                    val c = Canvas(buf); c.scale(scale, scale)
                    val mp = Paint().apply { blendMode = if (amt >= 0f) BlendMode.DST_IN else BlendMode.DST_OUT }
                    c.saveLayer(null, mp); drawMatte(c, ctx, e.color); c.restore()
                }
                Fx.BLUR -> Blur.apply(buf, (amt * scale).toInt())
                else -> {}
            }
        }
        val dof = (depthBlur(ctx, l) * scale).toInt()
        if (dof >= 1) Blur.apply(buf, dof)
        composite(target, buf, l.effects, ctx, l)
    }

    private fun composite(target: Canvas, buf: Bitmap, fx: List<LayerEffect>, ctx: DrawCtx, owner: Layer? = null) {
        target.save(); target.scale(1f / scale, 1f / scale)
        var filter: ColorMatrix? = null
        var split = 0f
        for (e in fx) {
            val amt = e.amount.at(ctx.frame)
            when (e.kind) {
                Fx.INVERT -> (filter ?: ColorMatrix().also { filter = it }).postConcat(invert(amt))
                Fx.TINT -> (filter ?: ColorMatrix().also { filter = it }).postConcat(tint(e.color, amt))
                Fx.GRADE -> if (owner != null) (filter ?: ColorMatrix().also { filter = it })
                    .postConcat(Grade.NEUTRAL.to(gradeFor(owner, ctx.frame), amt.coerceIn(0f, 2f)).matrix())
                Fx.RGB -> split = amt * scale * (1f + 0.6f * Rnd.noise(ctx.t.toFloat() * 9f, 5))
            }
        }
        p.alpha = 255; p.blendMode = null
        if (split != 0f) {
            // RGB split: red shifted left, blue right, green in place, added together on a clear layer.
            target.saveLayer(null, null)
            p.blendMode = BlendMode.PLUS
            p.colorFilter = ColorMatrixColorFilter(channel(0, filter)); target.drawBitmap(buf, -split, 0f, p)
            p.colorFilter = ColorMatrixColorFilter(channel(1, filter)); target.drawBitmap(buf, 0f, 0f, p)
            p.colorFilter = ColorMatrixColorFilter(channel(2, filter)); target.drawBitmap(buf, split, 0f, p)
            p.blendMode = null
            target.restore()
        } else {
            p.colorFilter = filter?.let { ColorMatrixColorFilter(it) }
            target.drawBitmap(buf, 0f, 0f, p)
        }
        p.colorFilter = null
        target.restore()
    }

    /** Adjustment layer: re-draws everything drawn so far through its effects (mixed by the layer's opacity). */
    fun adjust(c: Canvas, ctx: DrawCtx, l: Layer) {
        val f = frame ?: return
        val op = ctx.r.opacity(ctx.p, l, ctx.frame, ctx.audio)
        if (op <= 0.001f) return
        val needCopy = l.effects.any { it.kind == Fx.BLUR || it.kind == Fx.INVERT || it.kind == Fx.TINT || it.kind == Fx.RGB || it.kind == Fx.GRADE }
        if (needCopy) {
            val t = buffer(tmp, f).also { tmp = it }
            Canvas(t).drawBitmap(f, 0f, 0f, null)
            for (e in l.effects) if (e.kind == Fx.BLUR) Blur.apply(t, (e.amount.at(ctx.frame) * scale).toInt())
            c.saveLayerAlpha(null, (op * 255).toInt())
            composite(c, t, l.effects, ctx, l)
            c.restore()
        }
        for (e in l.effects) {
            val amt = e.amount.at(ctx.frame) * op
            when (e.kind) {
                Fx.FILM -> film.draw(c, ctx.p.width, ctx.p.height, ctx.t, grain = 0.12f * amt, vignetteAmt = 0.35f * amt,
                    letterbox = l.p("letterbox").at(ctx.frame), leakAmt = l.p("leak").at(ctx.frame), leakColor = l.color2)
                Fx.FLASH -> if (amt > 0f) {
                    val fp = Paint().apply { color = e.color or 0xFF000000.toInt(); alpha = (amt.coerceIn(0f, 1f) * 255).toInt() }
                    c.drawRect(0f, 0f, ctx.p.width.toFloat(), ctx.p.height.toFloat(), fp)
                }
            }
        }
    }

    private fun gradeFor(l: Layer, frame: Double) = Grade(
        l.p("exposure", 1f).at(frame), l.p("contrast", 1f).at(frame), l.p("saturation", 1f).at(frame),
        l.p("liftR").at(frame), l.p("liftG").at(frame), l.p("liftB").at(frame),
        l.p("gainR", 1f).at(frame), l.p("gainG", 1f).at(frame), l.p("gainB", 1f).at(frame))

    private fun invert(k: Float): ColorMatrix {
        val a = 1f - 2f * k.coerceIn(0f, 1f); val o = 255f * k.coerceIn(0f, 1f)
        return ColorMatrix(floatArrayOf(a, 0f, 0f, 0f, o, 0f, a, 0f, 0f, o, 0f, 0f, a, 0f, o, 0f, 0f, 0f, 1f, 0f))
    }

    private fun tint(color: Int, k: Float): ColorMatrix {
        val kk = k.coerceIn(0f, 1f)
        val r = Color.red(color) / 255f; val g = Color.green(color) / 255f; val b = Color.blue(color) / 255f
        // Mix towards (luminance x tint colour).
        fun row(c: Float) = floatArrayOf(0.3f * c * kk, 0.59f * c * kk, 0.11f * c * kk)
        val R = row(r); val G = row(g); val B = row(b)
        return ColorMatrix(floatArrayOf(
            1 - kk + R[0], R[1], R[2], 0f, 0f,
            G[0], 1 - kk + G[1], G[2], 0f, 0f,
            B[0], B[1], 1 - kk + B[2], 0f, 0f,
            0f, 0f, 0f, 1f, 0f))
    }

    private fun channel(ch: Int, base: ColorMatrix?): ColorMatrix {
        val keep = FloatArray(20)
        keep[ch * 5 + ch] = 1f; keep[18] = 1f
        return ColorMatrix(keep).also { m -> if (base != null) m.preConcat(base) }
    }
}

/** Effects engine > Blur: fast 3-pass box blur on a bitmap (approximates a Gaussian), done on a smaller copy. */
object Blur {
    fun apply(b: Bitmap, radius: Int) {
        if (radius < 1) return
        val down = (radius / 6).coerceIn(1, 8)
        val sw = (b.width / down).coerceAtLeast(1); val sh = (b.height / down).coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(b, sw, sh, true)
        val px = IntArray(sw * sh); small.getPixels(px, 0, sw, 0, 0, sw, sh)
        val r = (radius / down).coerceAtLeast(1)
        val tmp = IntArray(px.size)
        repeat(3) { box(px, tmp, sw, sh, r, true); box(tmp, px, sw, sh, r, false) }
        small.setPixels(px, 0, sw, 0, 0, sw, sh)
        val c = Canvas(b)
        b.eraseColor(Color.TRANSPARENT)
        c.drawBitmap(small, null, RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        small.recycle()
    }

    private fun box(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val len = if (horizontal) w else h
        val lines = if (horizontal) h else w
        val div = 2 * r + 1
        for (line in 0 until lines) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            fun idx(i: Int): Int { val k = i.coerceIn(0, len - 1); return if (horizontal) line * w + k else k * w + line }
            for (i in -r..r) { val c = src[idx(i)]; sa += c ushr 24; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
            for (i in 0 until len) {
                dst[idx(i)] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[idx(i - r)]; val inn = src[idx(i + r + 1)]
                sa += (inn ushr 24) - (out ushr 24); sr += ((inn shr 16) and 255) - ((out shr 16) and 255)
                sg += ((inn shr 8) and 255) - ((out shr 8) and 255); sb += (inn and 255) - (out and 255)
            }
        }
    }
}
