package com.example.musicvisualizer

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlin.math.max
import kotlin.math.min

/**
 * Trace tool > AI snap: Google's on-device subject segmentation (ML Kit, the same kind of model gallery apps use)
 * finds which pixels belong to "a thing". Only the part of the picture around the trace is sent, made square and
 * at least 512 px, so even a small icon in a wide screenshot is seen big enough.
 */
object AiSegmenter {
    private const val MIN_SIDE = 512

    private val segmenter: SubjectSegmenter by lazy {
        SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
        )
    }

    /**
     * Runs on the picture ([pixels], [w] x [h]) inside the box [l],[t] .. [r],[b]. [onDone] gets, on the main thread,
     * a confidence (0..1) for every picture pixel (0 outside the box), or null and a reason.
     */
    fun segment(pixels: IntArray, w: Int, h: Int, l: Int, t: Int, r: Int, b: Int, onDone: (FloatArray?, String?) -> Unit) {
        val cw = r - l
        val ch = b - t
        if (cw < 4 || ch < 4) { onDone(null, "The trace is too small."); return }
        // The crop, centred on a square filled with the crop's average edge colour.
        val side = max(cw, ch)
        val square = IntArray(side * side)
        java.util.Arrays.fill(square, edgeColour(pixels, w, l, t, r, b))
        val ox = (side - cw) / 2
        val oy = (side - ch) / 2
        for (y in 0 until ch) System.arraycopy(pixels, (t + y) * w + l, square, (oy + y) * side + ox, cw)
        var bmp = Bitmap.createBitmap(square, side, side, Bitmap.Config.ARGB_8888)
        val out = if (side < MIN_SIDE) MIN_SIDE else min(side, 1024)
        if (out != side) bmp = Bitmap.createScaledBitmap(bmp, out, out, true)
        val k = out.toFloat() / side
        val input = InputImage.fromBitmap(bmp, 0)
        try {
            segmenter.process(input)
                .addOnSuccessListener { result ->
                    val buf = result.foregroundConfidenceMask
                    if (buf == null) { onDone(null, "The AI gave no result."); return@addOnSuccessListener }
                    buf.rewind()
                    val mask = FloatArray(out * out)
                    buf.get(mask, 0, min(mask.size, buf.remaining()))
                    val conf = FloatArray(w * h)
                    for (y in 0 until ch) for (x in 0 until cw) {
                        val mx = ((ox + x + 0.5f) * k).toInt().coerceIn(0, out - 1)
                        val my = ((oy + y + 0.5f) * k).toInt().coerceIn(0, out - 1)
                        conf[(t + y) * w + l + x] = mask[my * out + mx]
                    }
                    onDone(conf, null)
                }
                .addOnFailureListener { e ->
                    val msg = e.message ?: ""
                    onDone(
                        null,
                        if (msg.contains("download", ignoreCase = true)) "The AI model is still downloading; colour snap used for now." else "AI snap failed ($msg); colour snap used."
                    )
                }
        } catch (e: Throwable) {
            onDone(null, "AI snap isn't available on this device; colour snap used.")
        }
    }

    private fun edgeColour(px: IntArray, w: Int, l: Int, t: Int, r: Int, b: Int): Int {
        var sr = 0L; var sg = 0L; var sb = 0L; var n = 0L
        fun add(p: Int) { sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255; n++ }
        for (x in l until r) { add(px[t * w + x]); add(px[(b - 1) * w + x]) }
        for (y in t until b) { add(px[y * w + l]); add(px[y * w + r - 1]) }
        if (n == 0L) return -1
        return (0xFF shl 24) or ((sr / n).toInt() shl 16) or ((sg / n).toInt() shl 8) or (sb / n).toInt()
    }
}
