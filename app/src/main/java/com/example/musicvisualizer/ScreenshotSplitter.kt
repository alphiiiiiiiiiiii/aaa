package com.example.musicvisualizer

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the separate things (icons, dots, words...) in a screenshot of an app's UI, so each can become a
 * reacting "Piece of screenshot". Plain Kotlin on an ARGB pixel array, no Android code, so it can be tested anywhere.
 *
 * How: every row's most common color is taken as that row's background (UI bars are mostly flat colors).
 * Pixels clearly different from it are "ink". Ink pixels close to each other are joined (so the parts of one icon
 * stay together), then each joined group becomes one piece with a little margin around it.
 */
object ScreenshotSplitter {

    /** One found piece: edges in % of the screenshot, the background color under it, and its centre. */
    class Piece(val left: Float, val top: Float, val right: Float, val bottom: Float, val coverArgb: Int) {
        val centerX get() = (left + right) / 2f
        val centerY get() = (top + bottom) / 2f
    }

    /**
     * [detail] 0..100: higher finds fainter things. [join] 0..100: higher joins parts that are further apart.
     * Returns at most [maxPieces] pieces, ordered top-to-bottom in rows, left-to-right within a row.
     */
    fun split(px: IntArray, w: Int, h: Int, detail: Float = 50f, join: Float = 20f, maxPieces: Int = 80): List<Piece> {
        if (w < 4 || h < 4 || px.size < w * h) return emptyList()

        // 1. Background color of every row: the most common (slightly rounded) color.
        val rowBg = IntArray(h)
        val counts = IntArray(1 shl 15)
        val firstColor = IntArray(1 shl 15)
        val touched = IntArray(w)
        for (y in 0 until h) {
            var nTouched = 0
            var bestKey = 0
            var bestCount = 0
            for (x in 0 until w) {
                val c = px[y * w + x]
                val key = ((c shr 19) and 0x1F shl 10) or ((c shr 11) and 0x1F shl 5) or ((c shr 3) and 0x1F)
                if (counts[key] == 0) { firstColor[key] = c; touched[nTouched++] = key }
                val n = ++counts[key]
                if (n > bestCount) { bestCount = n; bestKey = key }
            }
            rowBg[y] = firstColor[bestKey]
            for (i in 0 until nTouched) counts[touched[i]] = 0
        }

        // 2. Ink: pixels that differ clearly from their row's background (transparent pixels never count).
        val threshold = (110f - detail.coerceIn(0f, 100f)).coerceAtLeast(8f)
        val ink = BooleanArray(w * h)
        var anyInk = false
        for (y in 0 until h) {
            val bg = rowBg[y]
            val br = (bg shr 16) and 0xFF
            val bgG = (bg shr 8) and 0xFF
            val bb = bg and 0xFF
            for (x in 0 until w) {
                val c = px[y * w + x]
                if ((c ushr 24) < 128) continue
                val d = abs(((c shr 16) and 0xFF) - br) + abs(((c shr 8) and 0xFF) - bgG) + abs((c and 0xFF) - bb)
                if (d > threshold) { ink[y * w + x] = true; anyInk = true }
            }
        }
        if (!anyInk) return emptyList()

        // 3. Join nearby ink: grow every ink pixel by a radius (a "max filter"), horizontally then vertically.
        val radius = max(1, (w * join.coerceIn(0f, 100f) / 100f * 0.02f).roundToInt())
        val grown = growMask(ink, w, h, radius)

        // 4. Group touching grown pixels; measure each group's box using the real (ungrown) ink only.
        val label = IntArray(w * h) { -1 }
        val boxes = ArrayList<IntArray>() // minX, minY, maxX, maxY, inkCount
        val stack = IntArray(w * h)
        for (start in 0 until w * h) {
            if (!grown[start] || label[start] >= 0) continue
            val id = boxes.size
            val box = intArrayOf(Int.MAX_VALUE, Int.MAX_VALUE, -1, -1, 0)
            boxes.add(box)
            var sp = 0
            stack[sp++] = start
            label[start] = id
            while (sp > 0) {
                val p = stack[--sp]
                val x = p % w
                val y = p / w
                if (ink[p]) {
                    if (x < box[0]) box[0] = x
                    if (y < box[1]) box[1] = y
                    if (x > box[2]) box[2] = x
                    if (y > box[3]) box[3] = y
                    box[4]++
                }
                if (x > 0 && grown[p - 1] && label[p - 1] < 0) { label[p - 1] = id; stack[sp++] = p - 1 }
                if (x < w - 1 && grown[p + 1] && label[p + 1] < 0) { label[p + 1] = id; stack[sp++] = p + 1 }
                if (y > 0 && grown[p - w] && label[p - w] < 0) { label[p - w] = id; stack[sp++] = p - w }
                if (y < h - 1 && grown[p + w] && label[p + w] < 0) { label[p + w] = id; stack[sp++] = p + w }
            }
        }

        // 5. Keep sensible pieces: not specks, not thin separator lines, not whole bars or the whole screen.
        val minSide = max(3, (min(w, h) * 0.012f).roundToInt())
        val kept = boxes.filter { b ->
            val bw = b[2] - b[0] + 1
            val bh = b[3] - b[1] + 1
            b[4] > 0 && min(bw, bh) >= minSide && bw <= w * 0.6f && bh <= h * 0.85f
        }.sortedByDescending { it[4] }.take(maxPieces)

        // 6. Order: rows top to bottom (pieces whose centres are close in height share a row), then left to right.
        val rowTolerance = max(4f, h * 0.04f)
        val ordered = kept.sortedBy { (it[1] + it[3]) / 2f }.let { byY ->
            val rows = ArrayList<MutableList<IntArray>>()
            for (b in byY) {
                val cy = (b[1] + b[3]) / 2f
                val row = rows.lastOrNull()
                if (row != null && abs((row[0][1] + row[0][3]) / 2f - cy) <= rowTolerance) row.add(b)
                else rows.add(mutableListOf(b))
            }
            rows.flatMap { r -> r.sortedBy { it[0] } }
        }

        return ordered.map { b ->
            val bw = b[2] - b[0] + 1
            val bh = b[3] - b[1] + 1
            val pad = max(2f, max(bw, bh) * 0.12f)
            val l = max(0f, b[0] - pad)
            val t = max(0f, b[1] - pad)
            val r = min(w.toFloat(), b[2] + 1 + pad)
            val btm = min(h.toFloat(), b[3] + 1 + pad)
            Piece(l / w * 100f, t / h * 100f, r / w * 100f, btm / h * 100f, averageColor(rowBg, t.toInt(), btm.toInt()))
        }
    }

    private fun growMask(src: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val tmp = BooleanArray(w * h)
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            var count = 0
            // window [x - r, x + r]
            for (x in 0 until min(w, r)) if (src[y * w + x]) count++
            for (x in 0 until w) {
                val addX = x + r
                if (addX < w && src[y * w + addX]) count++
                val remX = x - r - 1
                if (remX >= 0 && src[y * w + remX]) count--
                tmp[y * w + x] = count > 0
            }
        }
        for (x in 0 until w) {
            var count = 0
            for (y in 0 until min(h, r)) if (tmp[y * w + x]) count++
            for (y in 0 until h) {
                val addY = y + r
                if (addY < h && tmp[addY * w + x]) count++
                val remY = y - r - 1
                if (remY >= 0 && tmp[remY * w + x]) count--
                out[y * w + x] = count > 0
            }
        }
        return out
    }

    private fun averageColor(rowBg: IntArray, from: Int, to: Int): Int {
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        for (y in max(0, from) until min(rowBg.size, max(from + 1, to))) {
            val c = rowBg[y]
            r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
        }
        if (n == 0) return 0xFFFFFFFF.toInt()
        return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }
}
