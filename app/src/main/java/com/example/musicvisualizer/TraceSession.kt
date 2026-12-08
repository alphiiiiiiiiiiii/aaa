package com.example.musicvisualizer

import android.graphics.Bitmap
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Trace tool: one picture being traced. Holds the picture's pixels, the current cut-out mask, the user's
 * Add / Remove brush marks, undo steps and the see-through overlay that shows the result on screen.
 * The edge finding itself is [OutlineSnapper].
 */
class TraceSession(val srcPath: String, val w: Int, val h: Int, val pixels: IntArray, photoBitmap: Bitmap) {
    val photo: ImageBitmap = photoBitmap.asImageBitmap()

    /** 0..255 per pixel: how much of the pixel belongs to the thing. Null until the first snap. */
    var mask: ByteArray? = null
        private set

    /** Brush marks (see [OutlineSnapper.FORCE_IN] / [OutlineSnapper.FORCE_OUT]); kept when snapping again. */
    val labels = ByteArray(w * h)

    /** The last hand-drawn trace, in picture pixels. */
    var traceX: FloatArray? = null
    var traceY: FloatArray? = null

    private val overlayBmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val overlayPx = IntArray(w * h)
    val overlay: ImageBitmap = overlayBmp.asImageBitmap()

    /** Changes whenever the overlay is redrawn, so the screen knows to repaint. */
    val version = mutableIntStateOf(0)

    private val undoSteps = ArrayDeque<Pair<ByteArray?, ByteArray>>()

    val canUndo: Boolean get() = undoSteps.isNotEmpty()

    /** Remembers the current state so the next change can be undone. */
    fun pushUndo() {
        undoSteps.addLast(mask?.copyOf() to labels.copyOf())
        while (undoSteps.size > 8) undoSteps.removeFirst()
    }

    fun undo() {
        val (m, l) = undoSteps.removeLastOrNull() ?: return
        mask = m
        System.arraycopy(l, 0, labels, 0, labels.size)
        refresh(0, 0, w, h)
    }

    fun setMask(m: ByteArray) {
        mask = m
        refresh(0, 0, w, h)
    }

    /** Paints a brush line from ([x0],[y0]) to ([x1],[y1]) (picture pixels, radius [r]): add or remove. */
    fun brushLine(x0: Float, y0: Float, x1: Float, y1: Float, r: Float, add: Boolean) {
        val m = mask ?: ByteArray(w * h).also { mask = it }
        val len = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
        val steps = max(1, (len / max(1f, r / 3f)).toInt())
        val value: Byte = if (add) 255.toByte() else 0
        val label = if (add) OutlineSnapper.FORCE_IN else OutlineSnapper.FORCE_OUT
        val r2 = r * r
        for (k in 0..steps) {
            val cx = x0 + (x1 - x0) * k / steps
            val cy = y0 + (y1 - y0) * k / steps
            val l = max(0, (cx - r).toInt()); val rr = min(w - 1, (cx + r).toInt())
            val t = max(0, (cy - r).toInt()); val b = min(h - 1, (cy + r).toInt())
            for (y in t..b) for (x in l..rr) {
                val dx = x + 0.5f - cx; val dy = y + 0.5f - cy
                if (dx * dx + dy * dy <= r2) { m[y * w + x] = value; labels[y * w + x] = label }
            }
        }
        val pad = r + 3f
        refresh(
            (min(x0, x1) - pad).toInt(), (min(y0, y1) - pad).toInt(),
            (max(x0, x1) + pad).toInt() + 1, (max(y0, y1) + pad).toInt() + 1
        )
    }

    /** Redraws the overlay inside the box [l],[t] .. [r],[b]: darkened outside, a bright line on the edge. */
    private fun refresh(l0: Int, t0: Int, r0: Int, b0: Int) {
        val l = l0.coerceIn(0, w); val r = r0.coerceIn(0, w)
        val t = t0.coerceIn(0, h); val b = b0.coerceIn(0, h)
        if (r <= l || b <= t) return
        val m = mask
        for (y in t until b) for (x in l until r) {
            val i = y * w + x
            overlayPx[i] = if (m == null) 0 else {
                val a = m[i].toInt() and 255
                val inside = a >= 128
                val edge = (x > 0 && ((m[i - 1].toInt() and 255) >= 128) != inside) ||
                    (x < w - 1 && ((m[i + 1].toInt() and 255) >= 128) != inside) ||
                    (y > 0 && ((m[i - w].toInt() and 255) >= 128) != inside) ||
                    (y < h - 1 && ((m[i + w].toInt() and 255) >= 128) != inside)
                when {
                    edge -> EDGE
                    else -> ((VEIL * (255 - a) / 255) shl 24)
                }
            }
        }
        overlayBmp.setPixels(overlayPx, t * w + l, w, l, t, r - l, b - t)
        version.intValue++
    }

    /** The thing as a transparent picture, cropped tight around it, or null if nothing is selected. */
    fun cutout(): Bitmap? {
        val m = mask ?: return null
        val box = OutlineSnapper.bounds(m, w, h) ?: return null
        val bw = box[2] - box[0]
        val bh = box[3] - box[1]
        val out = IntArray(bw * bh)
        for (y in 0 until bh) for (x in 0 until bw) {
            val i = (y + box[1]) * w + x + box[0]
            val p = pixels[i]
            val a = ((p ushr 24) * (m[i].toInt() and 255)) / 255
            out[y * bw + x] = (a shl 24) or (p and 0xFFFFFF)
        }
        return Bitmap.createBitmap(out, bw, bh, Bitmap.Config.ARGB_8888)
    }

    private companion object {
        const val EDGE = 0xFF00E5FF.toInt()
        const val VEIL = 170
    }
}
