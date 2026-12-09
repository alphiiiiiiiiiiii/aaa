package com.example.musicvisualizer.motion

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.min

/*
 * Effects engine: glow, light rays (god rays blocked by layers), color grading and film finish.
 * All of it draws through a plain android.graphics.Canvas, so the screen preview and video export share it.
 */

/** Effects engine > Glow: draws [block] twice, once blurred (the halo) and once sharp on top. */
object Glow {
    private val cache = java.util.concurrent.ConcurrentHashMap<Int, BlurMaskFilter>()

    fun filter(radius: Float): BlurMaskFilter? {
        if (radius < 0.5f) return null
        val key = radius.toInt().coerceAtLeast(1)
        return cache.getOrPut(key) { BlurMaskFilter(key.toFloat(), BlurMaskFilter.Blur.NORMAL) }
    }

    inline fun draw(p: Paint, radius: Float, strength: Float, block: () -> Unit) {
        if (radius >= 1f && strength > 0f) {
            val a = p.alpha
            p.maskFilter = filter(radius)
            p.alpha = (a * strength).toInt().coerceIn(0, 255)
            block()
            p.maskFilter = null
            p.alpha = a
        }
        block()
    }
}

/**
 * Effects engine > Light rays (god rays). Draw the light (bright) and anything that should block it (opaque,
 * any colour) into [mask] via [maskCanvas], then [render] smears that mask towards the light's centre, so
 * gaps between blockers become visible beams. Works on a small mask (about [maskWidth] pixels wide) to stay fast.
 */
class LightRays(private val maskWidth: Int = 320, private val samples: Int = 28) {
    var mask: Bitmap? = null; private set
    var maskCanvas: Canvas? = null; private set
    private var out: Bitmap? = null
    private var src = IntArray(0)
    private var dst = IntArray(0)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.PLUS }
    private val rect = RectF()

    /** Prepares a clear mask for a [w]x[h] frame; the mask canvas is pre-scaled, so draw in frame coordinates. */
    fun begin(w: Int, h: Int): Canvas {
        val mw = min(w, maskWidth).coerceAtLeast(8); val mh = (h.toLong() * mw / w).toInt().coerceAtLeast(8)
        if (mask?.width != mw || mask?.height != mh) {
            mask = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            out = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            maskCanvas = Canvas(mask!!)
            src = IntArray(mw * mh); dst = IntArray(mw * mh)
        }
        val c = maskCanvas!!
        c.setMatrix(null)
        mask!!.eraseColor(Color.TRANSPARENT)
        c.scale(mw / w.toFloat(), mh / h.toFloat())
        return c
    }

    /**
     * Radial blur of the mask's brightness towards (lx, ly) and added onto [c] tinted [color].
     * [length] 0..1 = how far the beams reach, [strength] = brightness.
     */
    fun render(c: Canvas, w: Int, h: Int, lx: Float, ly: Float, color: Int, length: Float, strength: Float) {
        val m = mask ?: return; val o = out ?: return
        val mw = m.width; val mh = m.height
        m.getPixels(src, 0, mw, 0, 0, mw, mh)
        // Only bright, un-blocked pixels emit: luminance x alpha (blockers are dark).
        for (i in src.indices) {
            val p = src[i]
            val a = p ushr 24
            val lum = (((p shr 16) and 255) * 3 + ((p shr 8) and 255) * 5 + (p and 255) * 2) / 10
            src[i] = lum * a / 255
        }
        val cx = lx / w * mw; val cy = ly / h * mh
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        val n = samples
        val step = length / n
        val decay = 0.94f
        for (y in 0 until mh) for (x in 0 until mw) {
            val dx = (cx - x) * step; val dy = (cy - y) * step
            var sx = x.toFloat(); var sy = y.toFloat()
            var sum = 0f; var weight = 1f
            for (s in 0 until n) {
                val ix = sx.toInt(); val iy = sy.toInt()
                if (ix in 0 until mw && iy in 0 until mh) sum += src[iy * mw + ix] * weight
                weight *= decay
                sx += dx; sy += dy
            }
            val v = min(255f, sum / n * strength * 2.2f).toInt()
            dst[y * mw + x] = (v shl 24) or (r shl 16) or (g shl 8) or b
        }
        o.setPixels(dst, 0, mw, 0, 0, mw, mh)
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        c.drawBitmap(o, null, rect, paint)
    }
}

/** Effects engine > Color grade: exposure, contrast, saturation, and shadow (lift) / highlight (gain) tint. */
data class Grade(
    val exposure: Float = 1f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    /** Added to dark areas, per channel, -0.2..0.2 (e.g. teal shadows). */
    val liftR: Float = 0f, val liftG: Float = 0f, val liftB: Float = 0f,
    /** Multiplies bright areas per channel, ~0.8..1.2 (e.g. warm highlights). */
    val gainR: Float = 1f, val gainG: Float = 1f, val gainB: Float = 1f,
) {
    fun to(b: Grade, k: Float) = Grade(
        lerp(exposure, b.exposure, k), lerp(contrast, b.contrast, k), lerp(saturation, b.saturation, k),
        lerp(liftR, b.liftR, k), lerp(liftG, b.liftG, k), lerp(liftB, b.liftB, k),
        lerp(gainR, b.gainR, k), lerp(gainG, b.gainG, k), lerp(gainB, b.gainB, k),
    )

    fun matrix(): ColorMatrix {
        val m = ColorMatrix(); m.setSaturation(saturation)
        val c = contrast; val off = (1f - c) * 127.5f
        val scale = ColorMatrix(floatArrayOf(
            c * exposure * gainR, 0f, 0f, 0f, off + liftR * 255f,
            0f, c * exposure * gainG, 0f, 0f, off + liftG * 255f,
            0f, 0f, c * exposure * gainB, 0f, off + liftB * 255f,
            0f, 0f, 0f, 1f, 0f,
        ))
        m.postConcat(scale)
        return m
    }

    companion object {
        val NEUTRAL = Grade()
        val DREAMY = Grade(1.04f, 0.92f, 0.85f, 0.03f, 0.01f, 0.06f, 1.02f, 0.98f, 1.04f)
        val WARM = Grade(1.06f, 1.08f, 1.1f, 0.0f, 0.02f, 0.05f, 1.08f, 1.0f, 0.9f)
        /** Crisp poster look: punchy contrast, deep blue shadows. */
        val BOLD = Grade(1.0f, 1.12f, 1.08f, 0.0f, 0.01f, 0.05f, 1.02f, 1.0f, 1.0f)
        /** The drop: hotter reds and whites, still blue in the shadows. */
        val BOLD_HOT = Grade(1.08f, 1.2f, 1.18f, 0.0f, 0.0f, 0.06f, 1.08f, 0.98f, 0.98f)
    }
}

/** Effects engine > Film finish: vignette, grain, letterbox bars, light leak. */
class FilmFinish {
    private val grainBmp: Bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).also { b ->
        val px = IntArray(192 * 192) { i ->
            val v = (Rnd.f(42, i) * 255).toInt()
            Color.argb(255, v, v, v)
        }
        b.setPixels(px, 0, 192, 0, 0, 192, 192)
    }
    private val grainPaint = Paint().apply {
        shader = BitmapShader(grainBmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        blendMode = BlendMode.OVERLAY
    }
    private val grainMatrix = Matrix()
    private val vignette = Paint()
    private var vigW = 0; private var vigH = 0
    private val bar = Paint().apply { color = Color.BLACK }
    private val leak = Paint().apply { blendMode = BlendMode.SCREEN }
    private val gradePaint = Paint()

    /** Starts a graded layer: everything drawn until [endGrade] gets [g] applied. */
    fun beginGrade(c: Canvas, w: Int, h: Int, g: Grade) {
        gradePaint.colorFilter = ColorMatrixColorFilter(g.matrix())
        c.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), gradePaint)
    }

    fun endGrade(c: Canvas) = c.restore()

    fun draw(c: Canvas, w: Int, h: Int, t: Double, grain: Float, vignetteAmt: Float, letterbox: Float, leakAmt: Float,
             leakColor: Int = Color.rgb(255, 170, 120)) {
        if (leakAmt > 0f) {
            val lx = w * (0.15f + 0.7f * (0.5f + 0.5f * Rnd.noise(t.toFloat() * 0.25f, 9)))
            leak.shader = RadialGradient(lx, h * 0.1f, w * 0.55f,
                intArrayOf((leakColor and 0x00FFFFFF) or ((110 * leakAmt).toInt().coerceIn(0, 255) shl 24), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), leak)
        }
        if (vignetteAmt > 0f) {
            if (vigW != w || vigH != h) {
                vigW = w; vigH = h
                vignette.shader = RadialGradient(w / 2f, h / 2f, max(w, h) * 0.75f,
                    intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.BLACK), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            }
            vignette.alpha = (vignetteAmt * 255).toInt().coerceIn(0, 255)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vignette)
        }
        if (grain > 0f) {
            grainMatrix.setTranslate(Rnd.f(5, (t * 24).toInt()) * 192f, Rnd.f(6, (t * 24).toInt()) * 192f)
            grainPaint.shader.setLocalMatrix(grainMatrix)
            grainPaint.alpha = (grain * 255).toInt().coerceIn(0, 255)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), grainPaint)
        }
        if (letterbox > 0f) {
            val bh = h * 0.11f * letterbox
            c.drawRect(0f, 0f, w.toFloat(), bh, bar)
            c.drawRect(0f, h - bh, w.toFloat(), h.toFloat(), bar)
        }
    }
}

