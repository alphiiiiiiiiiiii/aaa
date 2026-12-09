package com.example.musicvisualizer.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.example.musicvisualizer.motion.Glow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Loads and keeps pictures (and later video frames) used by layers. Shared by preview and export. */
class MediaCache {
    private val bitmaps = HashMap<String, Bitmap?>()
    private val typefaces = HashMap<String, Typeface>()
    val video = VideoFrames()

    fun bitmap(path: String): Bitmap? = bitmaps.getOrPut(path) {
        try { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }) } catch (_: Throwable) { null }
    }

    /** A system family name ("sans-serif-black", "serif"…) or an imported .ttf/.otf file path. */
    fun typeface(font: String): Typeface = typefaces.getOrPut(font) {
        try {
            if (font.startsWith("/")) Typeface.createFromFile(font) else Typeface.create(font, Typeface.NORMAL)
        } catch (_: Throwable) { Typeface.DEFAULT }
    }

    fun release() { bitmaps.clear(); video.release() }
}

/** Layer > Draw: how each layer type paints itself in its own local space (centre = 0,0). */
object LayerDraw {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    fun shapePath(l: Layer, frame: Double, out: Path) {
        val w = l.p("w", 400f).at(frame); val h = l.p("h", 400f).at(frame)
        out.reset()
        when (l.s("shape", "rect")) {
            "ellipse" -> out.addOval(RectF(-w / 2, -h / 2, w / 2, h / 2), Path.Direction.CW)
            "star", "polygon" -> {
                val n = l.p("points", 5f).at(frame).toInt().coerceIn(3, 24)
                val star = l.s("shape") == "star"
                val inner = l.p("inner", 0.45f).at(frame)
                val steps = if (star) n * 2 else n
                for (i in 0 until steps) {
                    val ang = -PI / 2 + i * 2 * PI / steps
                    val rr = if (star && i % 2 == 1) inner else 1f
                    val x = (w / 2 * rr * cos(ang)).toFloat(); val y = (h / 2 * rr * sin(ang)).toFloat()
                    if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
                }
                out.close()
            }
            "line" -> { out.moveTo(-w / 2, 0f); out.lineTo(w / 2, 0f) }
            else -> { val r = l.p("corner").at(frame).coerceAtMost(minOf(w, h) / 2); out.addRoundRect(RectF(-w / 2, -h / 2, w / 2, h / 2), r, r, Path.Direction.CW) }
        }
    }

    fun draw(c: Canvas, ctx: DrawCtx, l: Layer, op: Float, media: MediaCache) {
        val f = ctx.frame
        val glow = if (l.musicTarget == com.example.musicvisualizer.editor.MusicTarget.GLOW) ctx.r.music(l, ctx.audio) * 40f else 0f
        val glowProp = l.p("glow").at(f) + glow
        when (l.type) {
            LayerType.SHAPE -> {
                shapePath(l, f, path)
                val sw = l.p("stroke").at(f)
                val reveal = l.p("reveal", 1f).at(f)
                val p = if (sw > 0f || l.s("shape") == "line") stroke.also { it.strokeWidth = sw.coerceAtLeast(2f) } else fill
                p.color = l.color; p.alpha = (op * (l.color ushr 24)).toInt().coerceIn(0, 255)
                if (reveal < 0.999f && p === stroke) {
                    val pm = android.graphics.PathMeasure(path, false); val seg = Path()
                    pm.getSegment(0f, pm.length * reveal, seg, true)
                    Glow.draw(p, glowProp, 0.8f) { c.drawPath(seg, p) }
                } else Glow.draw(p, glowProp, 0.8f) { c.drawPath(path, p) }
            }
            LayerType.TEXT -> TextLayer.draw(c, ctx, l, op, media, text, glowProp)
            LayerType.LYRICS -> TextLayer.drawLyrics(c, ctx, l, op, media, text, glowProp)
            LayerType.IMAGE -> {
                val b = media.bitmap(l.s("path")) ?: return
                val bb = bounds(l, f, media) ?: return
                bmpPaint.alpha = (op * 255).toInt()
                c.drawBitmap(b, null, bb, bmpPaint)
            }
            LayerType.VIDEO -> {
                val bb = bounds(l, f, media) ?: return
                val srcT = (ctx.t - l.startFrame / ctx.p.fps.toDouble()) * l.p("speed", 1f).at(f) + l.p("trimIn").at(f)
                val b = media.video.frameAt(l.s("path"), srcT, l.s("loop", "1") == "1") ?: return
                bmpPaint.alpha = (op * 255).toInt()
                c.drawBitmap(b, null, bb, bmpPaint)
            }
            LayerType.SEQUENCE -> {
                val files = l.s("files").split('\n').filter { it.isNotBlank() }
                if (files.isEmpty()) return
                val fpsSeq = l.p("seqFps", 12f).at(f).coerceAtLeast(1f)
                var idx = ((ctx.t - l.startFrame / ctx.p.fps.toDouble()) * fpsSeq).toInt()
                if (l.musicAmount > 0f) idx += (ctx.r.music(l, ctx.audio) * 2).toInt()
                idx = when (l.s("loopMode", "loop")) {
                    "once" -> idx.coerceIn(0, files.size - 1)
                    "bounce" -> { val per = (files.size - 1).coerceAtLeast(1) * 2; val k = ((idx % per) + per) % per; if (k < files.size) k else per - k }
                    else -> ((idx % files.size) + files.size) % files.size
                }
                val b = media.bitmap(files[idx]) ?: return
                val bb = bounds(l, f, media) ?: return
                bmpPaint.alpha = (op * 255).toInt()
                c.drawBitmap(b, null, bb, bmpPaint)
            }
            LayerType.DRAWING -> Drawing.draw(c, l, f, op, stroke, glowProp)
            else -> {}
        }
    }

    /** Local-space bounds (for selection and hit tests), or null if the layer has no box. */
    fun bounds(l: Layer, frame: Double, media: MediaCache): RectF? {
        return when (l.type) {
            LayerType.SHAPE -> { val w = l.p("w", 400f).at(frame); val h = l.p("h", 400f).at(frame); RectF(-w / 2, -h / 2, w / 2, h / 2).also { if (h < 20f) it.inset(0f, -20f) } }
            LayerType.TEXT, LayerType.LYRICS -> TextLayer.bounds(l, frame, media, text)
            LayerType.IMAGE, LayerType.VIDEO, LayerType.SEQUENCE -> {
                val w = l.p("w", 800f).at(frame); val h = l.p("h", 450f).at(frame)
                RectF(-w / 2, -h / 2, w / 2, h / 2)
            }
            LayerType.DRAWING -> Drawing.bounds(l)
            else -> null
        }
    }
}
