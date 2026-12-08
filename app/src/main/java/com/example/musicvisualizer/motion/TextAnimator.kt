package com.example.musicvisualizer.motion

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface

/**
 * Text animators for lyric-video style type: word-by-word reveal with a highlight box that jumps to the
 * current word, and a typewriter with a blinking cursor. Timings are plain seconds (later: .lrc / tap sync).
 */
class WordLine(val words: List<String>, val times: List<Double>, size: Float, typeface: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.typeface = typeface; letterSpacing = 0.25f; textAlign = Paint.Align.LEFT
    }
    private val widths = words.map { paint.measureText(it) }
    private val box = RectF()
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Index of the word being sung at [t] (-1 before the first). */
    fun current(t: Double): Int = times.indexOfLast { it <= t }

    /**
     * Words spread evenly across [x0]..[x1] at baseline [y]. Each word fades/slides in at its time;
     * a [boxColor] box glides to the current word with a little overshoot.
     */
    fun draw(c: Canvas, t: Double, x0: Float, x1: Float, y: Float, color: Int, boxColor: Int, alpha: Float) {
        if (alpha <= 0f) return
        val gap = (x1 - x0 - widths.sum()) / (words.size - 1).coerceAtLeast(1)
        val xs = FloatArray(words.size)
        var x = x0
        for (i in words.indices) { xs[i] = x; x += widths[i] + gap }

        val cur = current(t)
        if (cur >= 0) {
            // Box position: eased move from the previous word to the current one over 0.25 s.
            val prev = (cur - 1).coerceAtLeast(0)
            val k = progress(t, times[cur], times[cur] + 0.25, Ease::back)
            val pad = paint.textSize * 0.25f
            val l = lerp(xs[prev], xs[cur], k) - pad
            val r = lerp(xs[prev] + widths[prev], xs[cur] + widths[cur], k) + pad
            box.set(l, y - paint.textSize * 0.95f, r, y + paint.textSize * 0.3f)
            boxPaint.color = boxColor; boxPaint.alpha = (alpha * 255 * (boxColor ushr 24) / 255f).toInt()
            c.drawRoundRect(box, pad * 0.6f, pad * 0.6f, boxPaint)
        }
        for (i in words.indices) {
            val k = progress(t, times[i] - 0.05, times[i] + 0.35, Ease::out)
            if (k <= 0f) continue
            paint.color = color; paint.alpha = (alpha * k * 255).toInt()
            c.drawText(words[i], xs[i], y + (1f - k) * paint.textSize * 0.5f, paint)
        }
    }
}

/** Typewriter: [text] typed at [cps] characters per second from [start], in a white rounded box, cursor blinking. */
class Typewriter(val text: String, val cps: Float, size: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = Typeface.MONOSPACE; letterSpacing = 0.05f }
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    fun draw(c: Canvas, t: Double, start: Double, x: Float, y: Float, alpha: Float, ink: Int, boxColor: Int) {
        if (alpha <= 0f) return
        val n = ((t - start) * cps).toInt().coerceIn(0, text.length)
        val shown = text.substring(0, n)
        val full = paint.measureText(text)
        val pad = paint.textSize * 0.6f
        rect.set(x - pad, y - paint.textSize - pad * 0.6f, x + full + pad * 1.6f, y + pad * 0.8f)
        boxPaint.color = boxColor; boxPaint.alpha = (alpha * 235).toInt()
        c.drawRoundRect(rect, pad * 0.5f, pad * 0.5f, boxPaint)
        paint.color = ink; paint.alpha = (alpha * 255).toInt()
        c.drawText(shown, x, y, paint)
        val blinkOn = n < text.length || ((t * 2.0).toInt() % 2 == 0)
        if (blinkOn) {
            val cx = x + paint.measureText(shown) + paint.textSize * 0.08f
            c.drawRect(cx, y - paint.textSize * 0.85f, cx + paint.textSize * 0.08f, y + paint.textSize * 0.12f, paint)
        }
    }
}
