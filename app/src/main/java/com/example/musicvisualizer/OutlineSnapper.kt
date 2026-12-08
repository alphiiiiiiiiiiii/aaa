package com.example.musicvisualizer

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Trace tool > Snap: turns a rough hand-drawn trace around a "thing" in a picture into the thing's exact outline.
 *
 * Pure Kotlin (no Android), so it can be tested on a PC. The method is a small GrabCut:
 *  1. Everything far outside the trace is surely background. Near the trace line and inside it is unknown.
 *  2. Colour models (Gaussian mixtures) are learned for "thing" and "background".
 *  3. A graph cut picks, for every unknown pixel, thing or background, preferring cuts along colour edges.
 *  4. Steps 2-3 repeat a few times; then tiny specks are removed and small holes filled.
 * Pixels the user painted with the Add / Remove brushes are fixed as thing / background.
 */
object OutlineSnapper {

    /** Hard labels painted by the user. */
    const val FREE: Byte = 0
    const val FORCE_IN: Byte = 1
    const val FORCE_OUT: Byte = 2

    private const val WORK_SIDE = 420
    private const val K = 5
    private const val GAMMA = 50.0
    private const val ITERATIONS = 3

    /**
     * [argb] is the picture ([w] x [h]); [traceX]/[traceY] the trace in picture pixels (a closed loop is assumed);
     * [labels] (same size as the picture, may be null) the user's brush labels.
     * Returns a mask of the same size: 255 = thing, 0 = background (edges slightly soft).
     */
    fun snap(
        argb: IntArray, w: Int, h: Int, traceX: FloatArray, traceY: FloatArray, labels: ByteArray?, tolerance: Float = 30f
    ): ByteArray {
        // Things on a plain background (icons, pens on white, UI) are found best by flooding the background;
        // busy backgrounds (photos) fall back to the colour-model graph cut below.
        snapOnPlain(argb, w, h, traceX, traceY, labels, tolerance)?.let { return it }
        return snapGraphCut(argb, w, h, traceX, traceY, labels)
    }

    /**
     * Plain-background method. The background colours are learned from a thin ring just outside the trace; then
     * the background is flooded inwards through every pixel close to those colours (within [tolerance]).
     * Whatever the flood can't reach is the thing (holes inside it included). Returns null when the background
     * isn't plain enough for this to make sense.
     */
    fun snapOnPlain(
        argb: IntArray, w: Int, h: Int, traceX: FloatArray, traceY: FloatArray, labels: ByteArray?, tolerance: Float
    ): ByteArray? {
        val n = w * h
        val inside = fillPolygon(traceX, traceY, w, h)
        // Region of interest: inside the trace plus a small margin, in case the line cut through the thing.
        val margin = traceMargin(traceX, traceY, w, h)
        val ringOut = margin + max(3, margin / 2)
        val steps = grow(inside, w, h, ringOut) // steps from the inside area (0 = inside), -1 = farther
        val roi = BooleanArray(n) { steps[it] in 0..margin }
        // Background palette from the ring just outside the region.
        val ring = ArrayList<Int>()
        for (i in 0 until n) if (steps[i] > margin) ring.add(i)
        if (ring.size < 20) return null
        val pal = palette(argb, ring, 6)
        // Each background colour gets its own tolerance: tight for a clean flat colour (so faint white things
        // on white still stand out), loose for a noisy texture (so the texture stays background).
        val tol = 1f + tolerance * 0.2f
        val thr2 = FloatArray(pal.size / 4) { k -> val t = tol + min(2.5f * pal[k * 4 + 3], 10f); t * t }
        /** Distance to the nearest background colour, in units of that colour's tolerance (< 1 = background). */
        fun bgDist2(i: Int): Float {
            val p = argb[i]
            val r = ((p shr 16) and 255).toFloat(); val g = ((p shr 8) and 255).toFloat(); val b = (p and 255).toFloat()
            var best = Float.MAX_VALUE
            for (k in thr2.indices) {
                val a = r - pal[k * 4]; val c = g - pal[k * 4 + 1]; val e = b - pal[k * 4 + 2]
                val d = (a * a + c * c + e * e) / thr2[k]
                if (d < best) best = d
            }
            return best
        }
        val tol2 = 1f
        // How plain is the ring? If many ring pixels are far from every palette colour, the background is busy.
        var off = 0
        for (i in ring) if (bgDist2(i) > tol2) off++
        if (off > ring.size * 0.3f) return null

        val stepMax = 2f * tol + 4f
        val stepMax2 = stepMax * stepMax
        // Flood the background from the ring inwards.
        val bg = BooleanArray(n)
        val queue = IntArray(n)
        var qh = 0; var qt = 0
        for (i in 0 until n) {
            if (steps[i] > margin || steps[i] < 0) { bg[i] = true; if (steps[i] == margin + 1) queue[qt++] = i }
        }
        val forced = labels
        while (qh < qt) {
            val p = queue[qh++]
            val x = p % w; val y = p / w
            for (k in 0 until 4) {
                val q = when (k) { 0 -> if (x > 0) p - 1 else -1; 1 -> if (x < w - 1) p + 1 else -1; 2 -> if (y > 0) p - w else -1; else -> if (y < h - 1) p + w else -1 }
                if (q < 0 || bg[q] || !roi[q]) continue
                if (forced != null && forced[q] == FORCE_IN) continue
                if (bgDist2(q) > tol2) continue
                if (step2(argb[p], argb[q]) > stepMax2) continue // a sharp colour step is an edge: stop there
                bg[q] = true
                queue[qt++] = q
            }
        }
        val fg = BooleanArray(n) { roi[it] && !bg[it] }
        if (forced != null) for (i in 0 until n) { if (forced[i] == FORCE_IN) fg[i] = true else if (forced[i] == FORCE_OUT) fg[i] = false }

        // Keep the parts that are mostly inside the trace; drop specks.
        keepInside(fg, inside, w, h)
        var area = 0; var insideArea = 0
        for (i in 0 until n) { if (fg[i]) area++; if (inside[i]) insideArea++ }
        if (area == 0 || area > insideArea * 0.97f) return null // nothing found, or nothing was background

        // Soft, clean edge: pixels on the border get alpha from how different they are from the background.
        val out = ByteArray(n)
        val soft = 3f
        for (i in 0 until n) {
            if (!fg[i] && !roi[i]) continue
            val x = i % w; val y = i / w
            val border = (x > 0 && fg[i - 1] != fg[i]) || (x < w - 1 && fg[i + 1] != fg[i]) ||
                (y > 0 && fg[i - w] != fg[i]) || (y < h - 1 && fg[i + w] != fg[i])
            val a = if (!border) {
                if (fg[i]) 1f else 0f
            } else {
                val d = sqrt(bgDist2(i))
                if (fg[i]) (d / soft).coerceIn(0.35f, 1f) else (d / soft).coerceIn(0f, 0.6f)
            }
            out[i] = (a * 255f).roundToInt().toByte()
        }
        if (forced != null) for (i in 0 until n) { if (forced[i] == FORCE_IN) out[i] = 255.toByte() else if (forced[i] == FORCE_OUT) out[i] = 0 }
        return out
    }

    private fun step2(a: Int, b: Int): Float {
        val r = (((a shr 16) and 255) - ((b shr 16) and 255)).toFloat()
        val g = (((a shr 8) and 255) - ((b shr 8) and 255)).toFloat()
        val c = ((a and 255) - (b and 255)).toFloat()
        return r * r + g * g + c * c
    }

    /**
     * AI snap: [conf] is a 0..1 "belongs to a thing" value per pixel (from [AiSegmenter]). Keeps the things that lie
     * mostly inside the trace (plus a small margin, in case the line cut through one), with the user's brush marks.
     * Returns null when no thing was found there.
     */
    fun fromConfidence(conf: FloatArray, w: Int, h: Int, traceX: FloatArray, traceY: FloatArray, labels: ByteArray?): ByteArray? {
        val n = w * h
        val inside = fillPolygon(traceX, traceY, w, h)
        val margin = traceMargin(traceX, traceY, w, h)
        val steps = grow(inside, w, h, margin)
        val fg = BooleanArray(n) { steps[it] >= 0 && conf[it] >= 0.5f }
        if (labels != null) for (i in 0 until n) { if (labels[i] == FORCE_IN) fg[i] = true else if (labels[i] == FORCE_OUT) fg[i] = false }
        keepInside(fg, inside, w, h)
        if (fg.none { it }) return null
        val out = ByteArray(n)
        for (i in 0 until n) {
            val x = i % w; val y = i / w
            val nearFg = fg[i] || (x > 0 && fg[i - 1]) || (x < w - 1 && fg[i + 1]) || (y > 0 && fg[i - w]) || (y < h - 1 && fg[i + w])
            if (!nearFg) continue
            val soft = ((conf[i] - 0.3f) / 0.4f).coerceIn(0f, 1f)
            val a = if (fg[i]) max(soft, 0.5f) else min(soft, 0.5f)
            out[i] = (a * 255f).roundToInt().toByte()
        }
        if (labels != null) for (i in 0 until n) { if (labels[i] == FORCE_IN) out[i] = 255.toByte() else if (labels[i] == FORCE_OUT) out[i] = 0 }
        return out
    }

    /** The box around the trace plus its margin, clamped to the picture: left, top, right, bottom (exclusive). */
    fun traceBox(traceX: FloatArray, traceY: FloatArray, w: Int, h: Int): IntArray {
        val m = traceMargin(traceX, traceY, w, h) + 2
        var l = w; var t = h; var r = 0; var b = 0
        for (i in traceX.indices) {
            l = min(l, traceX[i].toInt()); r = max(r, traceX[i].toInt() + 1)
            t = min(t, traceY[i].toInt()); b = max(b, traceY[i].toInt() + 1)
        }
        // a bit of extra room gives the AI some background to compare with
        val extraX = (r - l) / 8 + m
        val extraY = (b - t) / 8 + m
        return intArrayOf((l - extraX).coerceIn(0, w), (t - extraY).coerceIn(0, h), (r + extraX).coerceIn(0, w), (b + extraY).coerceIn(0, h))
    }

    /** How far beyond the trace line a thing may still reach (the line may cut through it a little). */
    private fun traceMargin(traceX: FloatArray, traceY: FloatArray, w: Int, h: Int): Int {
        var minX = w.toFloat(); var maxX = 0f; var minY = h.toFloat(); var maxY = 0f
        for (i in traceX.indices) {
            minX = min(minX, traceX[i]); maxX = max(maxX, traceX[i]); minY = min(minY, traceY[i]); maxY = max(maxY, traceY[i])
        }
        val diag = sqrt((maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY))
        return max(3, min(max(w, h) / 100, (diag * 0.06f).toInt()))
    }

    /** Steps (4-connected) from the [seed] area, up to [limit]; 0 inside the area, -1 when farther. */
    private fun grow(seed: BooleanArray, w: Int, h: Int, limit: Int): IntArray {
        val n = w * h
        val d = IntArray(n) { -1 }
        val queue = IntArray(n)
        var qh = 0; var qt = 0
        for (i in 0 until n) if (seed[i]) { d[i] = 0; queue[qt++] = i }
        while (qh < qt) {
            val p = queue[qh++]
            if (d[p] >= limit) continue
            val x = p % w; val y = p / w
            if (x > 0 && d[p - 1] < 0) { d[p - 1] = d[p] + 1; queue[qt++] = p - 1 }
            if (x < w - 1 && d[p + 1] < 0) { d[p + 1] = d[p] + 1; queue[qt++] = p + 1 }
            if (y > 0 && d[p - w] < 0) { d[p - w] = d[p] + 1; queue[qt++] = p - w }
            if (y < h - 1 && d[p + w] < 0) { d[p + w] = d[p] + 1; queue[qt++] = p + w }
        }
        return d
    }

    /** A few typical colours (k-means) of the pixels [idx], as r,g,b,spread groups (spread = RMS distance). */
    private fun palette(argb: IntArray, idx: List<Int>, k: Int): FloatArray {
        val step = max(1, idx.size / 5000)
        val pts = idx.filterIndexed { j, _ -> j % step == 0 }
        val sorted = pts.sortedBy { val p = argb[it]; ((p shr 16) and 255) + ((p shr 8) and 255) + (p and 255) }
        val kk = min(k, sorted.size)
        val c = FloatArray(kk * 3)
        for (j in 0 until kk) {
            val p = argb[sorted[((j + 0.5f) * sorted.size / kk).toInt().coerceIn(0, sorted.size - 1)]]
            c[j * 3] = ((p shr 16) and 255).toFloat(); c[j * 3 + 1] = ((p shr 8) and 255).toFloat(); c[j * 3 + 2] = (p and 255).toFloat()
        }
        val acc = FloatArray(kk * 4)
        for (iter in 0 until 6) {
            java.util.Arrays.fill(acc, 0f)
            for (i in pts) {
                val p = argb[i]
                val r = ((p shr 16) and 255).toFloat(); val g = ((p shr 8) and 255).toFloat(); val b = (p and 255).toFloat()
                var best = 0; var bd = Float.MAX_VALUE
                for (j in 0 until kk) {
                    val a = r - c[j * 3]; val e = g - c[j * 3 + 1]; val f = b - c[j * 3 + 2]
                    val d = a * a + e * e + f * f
                    if (d < bd) { bd = d; best = j }
                }
                acc[best * 4] += r; acc[best * 4 + 1] += g; acc[best * 4 + 2] += b; acc[best * 4 + 3] += 1f
            }
            for (j in 0 until kk) if (acc[j * 4 + 3] > 0f) {
                c[j * 3] = acc[j * 4] / acc[j * 4 + 3]; c[j * 3 + 1] = acc[j * 4 + 1] / acc[j * 4 + 3]; c[j * 3 + 2] = acc[j * 4 + 2] / acc[j * 4 + 3]
            }
        }
        // spread of each colour group
        val out = FloatArray(kk * 4)
        val sq = FloatArray(kk)
        val cnt = IntArray(kk)
        for (i in pts) {
            val p = argb[i]
            val r = ((p shr 16) and 255).toFloat(); val g = ((p shr 8) and 255).toFloat(); val b = (p and 255).toFloat()
            var best = 0; var bd = Float.MAX_VALUE
            for (j in 0 until kk) {
                val a = r - c[j * 3]; val e = g - c[j * 3 + 1]; val f = b - c[j * 3 + 2]
                val d = a * a + e * e + f * f
                if (d < bd) { bd = d; best = j }
            }
            sq[best] += bd; cnt[best]++
        }
        for (j in 0 until kk) {
            out[j * 4] = c[j * 3]; out[j * 4 + 1] = c[j * 3 + 1]; out[j * 4 + 2] = c[j * 3 + 2]
            out[j * 4 + 3] = if (cnt[j] > 0) sqrt(sq[j] / cnt[j]) else 0f
        }
        return out
    }

    /** Keeps the connected parts of [fg] that lie mostly inside the trace and aren't tiny specks. */
    private fun keepInside(fg: BooleanArray, inside: BooleanArray, w: Int, h: Int) {
        val n = w * h
        val comp = IntArray(n) { -1 }
        val queue = IntArray(n)
        val sizes = ArrayList<Int>()
        val ins = ArrayList<Int>()
        var id = 0
        for (start in 0 until n) {
            if (!fg[start] || comp[start] >= 0) continue
            var qh = 0; var qt = 0
            queue[qt++] = start; comp[start] = id
            var size = 0; var inCount = 0
            while (qh < qt) {
                val p = queue[qh++]; size++; if (inside[p]) inCount++
                val x = p % w; val y = p / w
                if (x > 0 && fg[p - 1] && comp[p - 1] < 0) { comp[p - 1] = id; queue[qt++] = p - 1 }
                if (x < w - 1 && fg[p + 1] && comp[p + 1] < 0) { comp[p + 1] = id; queue[qt++] = p + 1 }
                if (y > 0 && fg[p - w] && comp[p - w] < 0) { comp[p - w] = id; queue[qt++] = p - w }
                if (y < h - 1 && fg[p + w] && comp[p + w] < 0) { comp[p + w] = id; queue[qt++] = p + w }
            }
            sizes.add(size); ins.add(inCount); id++
        }
        val biggest = sizes.maxOrNull() ?: return
        for (i in 0 until n) if (fg[i]) {
            val c = comp[i]
            if (sizes[c] < biggest * 0.01f || ins[c] < sizes[c] * 0.5f) fg[i] = false
        }
    }

    /** Busy-background method: a small GrabCut (see the class comment). */
    private fun snapGraphCut(argb: IntArray, w: Int, h: Int, traceX: FloatArray, traceY: FloatArray, labels: ByteArray?): ByteArray {
        // ---- work at a small size so it runs in about a second on a tablet
        val f = max(1, kotlin.math.ceil(max(w, h) / WORK_SIDE.toDouble()).toInt())
        val sw = (w + f - 1) / f
        val sh = (h + f - 1) / f
        val n = sw * sh
        val r = DoubleArray(n); val g = DoubleArray(n); val b = DoubleArray(n)
        val forced = ByteArray(n)
        for (y in 0 until sh) for (x in 0 until sw) {
            var sr = 0.0; var sg = 0.0; var sb = 0.0; var c = 0
            var fin = false; var fout = false
            for (yy in y * f until min(h, y * f + f)) for (xx in x * f until min(w, x * f + f)) {
                val p = argb[yy * w + xx]
                sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255; c++
                if (labels != null) {
                    val l = labels[yy * w + xx]
                    if (l == FORCE_IN) fin = true else if (l == FORCE_OUT) fout = true
                }
            }
            val i = y * sw + x
            r[i] = sr / c; g[i] = sg / c; b[i] = sb / c
            forced[i] = when { fout -> FORCE_OUT; fin -> FORCE_IN; else -> FREE }
        }
        val tx = FloatArray(traceX.size) { traceX[it] / f }
        val ty = FloatArray(traceY.size) { traceY[it] / f }

        // ---- trimap from the trace
        val inside = fillPolygon(tx, ty, sw, sh)
        val dist = distanceToPolyline(tx, ty, sw, sh)
        val band = max(3f, max(sw, sh) * 0.03f)
        // 0 = surely background, 1 = unknown
        val unknown = BooleanArray(n) { inside[it] || dist[it] <= band }
        for (i in 0 until n) if (forced[i] == FORCE_IN) unknown[i] = true
        var fg = BooleanArray(n)
        for (i in 0 until n) fg[i] = (inside[i] || forced[i] == FORCE_IN) && forced[i] != FORCE_OUT
        if (fg.none { it }) return ByteArray(w * h)

        // ---- smoothness weights between neighbours (8-connected; we store right, down, down-right, down-left)
        val dx = intArrayOf(1, 0, 1, -1)
        val dy = intArrayOf(0, 1, 1, 1)
        var sum = 0.0; var cnt = 0
        for (y in 0 until sh) for (x in 0 until sw) for (k in 0 until 4) {
            val x2 = x + dx[k]; val y2 = y + dy[k]
            if (x2 !in 0 until sw || y2 >= sh) continue
            sum += d2(r, g, b, y * sw + x, y2 * sw + x2); cnt++
        }
        val beta = if (sum > 0) 1.0 / (2.0 * sum / cnt) else 0.0
        val nw = Array(4) { DoubleArray(n) }
        for (y in 0 until sh) for (x in 0 until sw) for (k in 0 until 4) {
            val x2 = x + dx[k]; val y2 = y + dy[k]
            if (x2 !in 0 until sw || y2 >= sh) continue
            val i = y * sw + x
            val dd = if (k >= 2) sqrt(2.0) else 1.0
            nw[k][i] = GAMMA * exp(-beta * d2(r, g, b, i, y2 * sw + x2)) / dd
        }

        // ---- iterate: colour models -> graph cut
        for (iter in 0 until ITERATIONS) {
            val cur = fg
            val fgModel = Gmm.fit(r, g, b, BooleanArray(n) { cur[it] && unknown[it] })
            val bgModel = Gmm.fit(r, g, b, BooleanArray(n) { !cur[it] })
            if (fgModel == null || bgModel == null) break
            fg = cut(sw, sh, unknown, forced, inside, dist, band, r, g, b, fgModel, bgModel, nw, dx, dy)
        }
        cleanUp(fg, sw, sh)

        // ---- back to full size with a soft edge
        return upscale(fg, sw, sh, f, w, h, labels)
    }

    private fun d2(r: DoubleArray, g: DoubleArray, b: DoubleArray, i: Int, j: Int): Double {
        val a = r[i] - r[j]; val c = g[i] - g[j]; val e = b[i] - b[j]
        return a * a + c * c + e * e
    }

    private fun cut(
        sw: Int, sh: Int, unknown: BooleanArray, forced: ByteArray, inside: BooleanArray, dist: FloatArray, band: Float,
        r: DoubleArray, g: DoubleArray, b: DoubleArray, fgM: Gmm, bgM: Gmm,
        nw: Array<DoubleArray>, dx: IntArray, dy: IntArray
    ): BooleanArray {
        val n = sw * sh
        // Only unknown pixels become graph nodes; surely-background neighbours act as links to the sink.
        val node = IntArray(n) { -1 }
        var m = 0
        for (i in 0 until n) if (unknown[i] && forced[i] != FORCE_OUT) node[i] = m++
        val graph = FlowGraph(m + 2)
        val s = m
        val t = m + 1
        val inf = 1_000_000_000
        val toBg = DoubleArray(m) // extra cost of calling a pixel "thing" (links to surely-background neighbours)
        for (y in 0 until sh) for (x in 0 until sw) for (k in 0 until 4) {
            val x2 = x + dx[k]; val y2 = y + dy[k]
            if (x2 !in 0 until sw || y2 >= sh) continue
            val i = y * sw + x
            val j = y2 * sw + x2
            val a = node[i]; val c = node[j]
            val wgt = nw[k][i]
            if (a >= 0 && c >= 0) graph.addEdge(a, c, scale(wgt), scale(wgt))
            else if (a >= 0) toBg[a] += wgt
            else if (c >= 0) toBg[c] += wgt
        }
        for (i in 0 until n) {
            val a = node[i]
            if (a < 0) continue
            val costFg: Double
            val costBg: Double
            if (forced[i] == FORCE_IN) {
                costFg = 0.0; costBg = Double.MAX_VALUE
            } else {
                costFg = fgM.cost(r[i], g[i], b[i])
                // Deep inside the trace leans a little towards "thing", like a hand-drawn hint.
                val prior = if (inside[i] && dist[i] > band) 1.5 else 0.0
                costBg = bgM.cost(r[i], g[i], b[i]) + prior
            }
            val capS = if (costBg == Double.MAX_VALUE) inf else scale(costBg)
            graph.addEdge(s, a, capS, 0)
            graph.addEdge(a, t, scale(costFg + toBg[a]), 0)
        }
        graph.maxFlow(s, t)
        val reach = graph.reachableFrom(s)
        return BooleanArray(n) { node[it] >= 0 && reach[node[it]] }
    }

    private fun scale(v: Double): Int = (v * 100.0).roundToInt().coerceIn(0, 500_000_000)

    /** Removes specks and fills small holes. */
    private fun cleanUp(fg: BooleanArray, w: Int, h: Int) {
        val n = w * h
        val comp = IntArray(n) { -1 }
        val sizes = ArrayList<Int>()
        val queue = IntArray(n)
        fun label(value: Boolean): Int {
            sizes.clear()
            java.util.Arrays.fill(comp, -1)
            var id = 0
            for (start in 0 until n) {
                if (fg[start] != value || comp[start] >= 0) continue
                var head = 0; var tail = 0
                queue[tail++] = start; comp[start] = id
                var size = 0
                while (head < tail) {
                    val p = queue[head++]; size++
                    val x = p % w; val y = p / w
                    if (x > 0 && fg[p - 1] == value && comp[p - 1] < 0) { comp[p - 1] = id; queue[tail++] = p - 1 }
                    if (x < w - 1 && fg[p + 1] == value && comp[p + 1] < 0) { comp[p + 1] = id; queue[tail++] = p + 1 }
                    if (y > 0 && fg[p - w] == value && comp[p - w] < 0) { comp[p - w] = id; queue[tail++] = p - w }
                    if (y < h - 1 && fg[p + w] == value && comp[p + w] < 0) { comp[p + w] = id; queue[tail++] = p + w }
                }
                sizes.add(size); id++
            }
            return id
        }
        // specks: thing parts much smaller than the biggest one
        label(true)
        val biggest = sizes.maxOrNull() ?: return
        for (i in 0 until n) if (fg[i] && sizes[comp[i]] < biggest * 0.02) fg[i] = false
        // holes: background areas not touching the border and small compared to the thing
        label(false)
        val touches = BooleanArray(sizes.size)
        for (x in 0 until w) { mark(touches, comp[x]); mark(touches, comp[(h - 1) * w + x]) }
        for (y in 0 until h) { mark(touches, comp[y * w]); mark(touches, comp[y * w + w - 1]) }
        for (i in 0 until n) if (!fg[i] && comp[i] >= 0 && !touches[comp[i]] && sizes[comp[i]] < biggest * 0.01) fg[i] = true
    }

    private fun mark(arr: BooleanArray, c: Int) { if (c >= 0) arr[c] = true }

    private fun upscale(fg: BooleanArray, sw: Int, sh: Int, f: Int, w: Int, h: Int, labels: ByteArray?): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val fy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, (sh - 1).toFloat())
            val y0 = fy.toInt(); val y1 = min(y0 + 1, sh - 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                val x0 = fx.toInt(); val x1 = min(x0 + 1, sw - 1); val tx = fx - x0
                fun v(xx: Int, yy: Int) = if (fg[yy * sw + xx]) 1f else 0f
                val a = (v(x0, y0) * (1 - tx) + v(x1, y0) * tx) * (1 - ty) + (v(x0, y1) * (1 - tx) + v(x1, y1) * tx) * ty
                // sharpen the bilinear ramp to about two pixels
                var alpha = ((a - 0.5f) * 2.2f + 0.5f).coerceIn(0f, 1f)
                if (labels != null) {
                    val l = labels[y * w + x]
                    if (l == FORCE_IN) alpha = 1f else if (l == FORCE_OUT) alpha = 0f
                }
                out[y * w + x] = (alpha * 255f).roundToInt().toByte()
            }
        }
        return out
    }

    /** Even-odd fill of the closed polygon at pixel centres. */
    fun fillPolygon(xs: FloatArray, ys: FloatArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(w * h)
        val m = xs.size
        if (m < 3) return out
        val cross = FloatArray(m)
        for (y in 0 until h) {
            val py = y + 0.5f
            var c = 0
            var j = m - 1
            for (i in 0 until m) {
                if ((ys[i] > py) != (ys[j] > py)) {
                    cross[c++] = xs[i] + (py - ys[i]) / (ys[j] - ys[i]) * (xs[j] - xs[i])
                }
                j = i
            }
            java.util.Arrays.sort(cross, 0, c)
            var k = 0
            while (k + 1 < c) {
                val x0 = max(0, kotlin.math.ceil(cross[k] - 0.5f).toInt())
                val x1 = min(w - 1, kotlin.math.floor(cross[k + 1] - 0.5f).toInt())
                for (x in x0..x1) out[y * w + x] = true
                k += 2
            }
        }
        return out
    }

    /** Distance of every pixel centre to the closed trace line (only accurate near the line, which is enough). */
    private fun distanceToPolyline(xs: FloatArray, ys: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h) { Float.MAX_VALUE }
        val m = xs.size
        if (m == 0) return out
        val reach = max(4, (max(w, h) * 0.08f).toInt())
        for (i in 0 until m) {
            val j = (i + 1) % m
            val ax = xs[i]; val ay = ys[i]; val bx = xs[j]; val by = ys[j]
            val minX = max(0, (min(ax, bx) - reach).toInt()); val maxX = min(w - 1, (max(ax, bx) + reach).toInt())
            val minY = max(0, (min(ay, by) - reach).toInt()); val maxY = min(h - 1, (max(ay, by) + reach).toInt())
            val vx = bx - ax; val vy = by - ay
            val len2 = vx * vx + vy * vy
            for (y in minY..maxY) for (x in minX..maxX) {
                val px = x + 0.5f - ax; val py = y + 0.5f - ay
                val t = if (len2 > 0f) ((px * vx + py * vy) / len2).coerceIn(0f, 1f) else 0f
                val ex = px - t * vx; val ey = py - t * vy
                val d = sqrt(ex * ex + ey * ey)
                val idx = y * w + x
                if (d < out[idx]) out[idx] = d
            }
        }
        return out
    }

    /** A Gaussian mixture colour model (full covariance), as in GrabCut. */
    class Gmm private constructor(
        private val weight: DoubleArray, private val mean: Array<DoubleArray>,
        private val inv: Array<DoubleArray>, private val norm: DoubleArray
    ) {
        /** -log(probability) of a colour. */
        fun cost(r: Double, g: Double, b: Double): Double {
            var p = 0.0
            for (k in weight.indices) {
                if (weight[k] <= 0.0) continue
                val a = r - mean[k][0]; val c = g - mean[k][1]; val e = b - mean[k][2]
                val iv = inv[k]
                val q = a * (iv[0] * a + iv[1] * c + iv[2] * e) + c * (iv[3] * a + iv[4] * c + iv[5] * e) +
                    e * (iv[6] * a + iv[7] * c + iv[8] * e)
                p += weight[k] * norm[k] * exp(-0.5 * q)
            }
            return -ln(max(p, 1e-30))
        }

        companion object {
            fun fit(r: DoubleArray, g: DoubleArray, b: DoubleArray, use: BooleanArray): Gmm? {
                // sample up to 20 000 pixels
                val idx = ArrayList<Int>()
                for (i in use.indices) if (use[i]) idx.add(i)
                if (idx.size < K) return null
                val step = max(1, idx.size / 20_000)
                val pts = idx.filterIndexed { k, _ -> k % step == 0 }
                val m = pts.size
                // k-means init: spread starting centres over the sorted brightness
                val sorted = pts.sortedBy { r[it] + g[it] + b[it] }
                val cen = Array(K) { k -> val p = sorted[((k + 0.5) * m / K).toInt().coerceIn(0, m - 1)]; doubleArrayOf(r[p], g[p], b[p]) }
                val assign = IntArray(m)
                repeat(6) {
                    for (j in 0 until m) {
                        val p = pts[j]
                        var best = 0; var bd = Double.MAX_VALUE
                        for (k in 0 until K) {
                            val a = r[p] - cen[k][0]; val c = g[p] - cen[k][1]; val e = b[p] - cen[k][2]
                            val d = a * a + c * c + e * e
                            if (d < bd) { bd = d; best = k }
                        }
                        assign[j] = best
                    }
                    val acc = Array(K) { DoubleArray(4) }
                    for (j in 0 until m) { val p = pts[j]; val a = acc[assign[j]]; a[0] += r[p]; a[1] += g[p]; a[2] += b[p]; a[3]++ }
                    for (k in 0 until K) if (acc[k][3] > 0) { cen[k][0] = acc[k][0] / acc[k][3]; cen[k][1] = acc[k][1] / acc[k][3]; cen[k][2] = acc[k][2] / acc[k][3] }
                }
                val weight = DoubleArray(K)
                val mean = Array(K) { DoubleArray(3) }
                val inv = Array(K) { DoubleArray(9) }
                val norm = DoubleArray(K)
                for (k in 0 until K) {
                    var c = 0
                    val mu = DoubleArray(3)
                    for (j in 0 until m) if (assign[j] == k) { val p = pts[j]; mu[0] += r[p]; mu[1] += g[p]; mu[2] += b[p]; c++ }
                    if (c == 0) continue
                    for (q in 0 until 3) mu[q] = mu[q] / c
                    val cov = DoubleArray(9)
                    for (j in 0 until m) if (assign[j] == k) {
                        val p = pts[j]
                        val v = doubleArrayOf(r[p] - mu[0], g[p] - mu[1], b[p] - mu[2])
                        for (u in 0 until 3) for (q in 0 until 3) cov[u * 3 + q] += v[u] * v[q]
                    }
                    for (q in 0 until 9) cov[q] = cov[q] / c
                    for (q in 0 until 3) cov[q * 4] += 4.0 // keep flat colours from becoming infinitely sharp
                    val det = cov[0] * (cov[4] * cov[8] - cov[5] * cov[7]) - cov[1] * (cov[3] * cov[8] - cov[5] * cov[6]) +
                        cov[2] * (cov[3] * cov[7] - cov[4] * cov[6])
                    if (det <= 1e-9) continue
                    val iv = inv[k]
                    iv[0] = (cov[4] * cov[8] - cov[5] * cov[7]) / det
                    iv[1] = (cov[2] * cov[7] - cov[1] * cov[8]) / det
                    iv[2] = (cov[1] * cov[5] - cov[2] * cov[4]) / det
                    iv[3] = (cov[5] * cov[6] - cov[3] * cov[8]) / det
                    iv[4] = (cov[0] * cov[8] - cov[2] * cov[6]) / det
                    iv[5] = (cov[2] * cov[3] - cov[0] * cov[5]) / det
                    iv[6] = (cov[3] * cov[7] - cov[4] * cov[6]) / det
                    iv[7] = (cov[1] * cov[6] - cov[0] * cov[7]) / det
                    iv[8] = (cov[0] * cov[4] - cov[1] * cov[3]) / det
                    weight[k] = c.toDouble() / m
                    mean[k] = mu
                    norm[k] = 1.0 / sqrt((2 * PI) * (2 * PI) * (2 * PI) * det)
                }
                if (weight.all { it <= 0.0 }) return null
                return Gmm(weight, mean, inv, norm)
            }
        }
    }

    /** Max-flow / min-cut (Dinic's algorithm, no recursion so big pictures can't overflow the stack). */
    private class FlowGraph(private val n: Int) {
        private var to = IntArray(1024)
        private var cap = IntArray(1024)
        private var next = IntArray(1024)
        private val head = IntArray(n) { -1 }
        private var m = 0

        fun addEdge(a: Int, b: Int, c: Int, rc: Int) {
            if (m + 2 > to.size) {
                to = to.copyOf(to.size * 2); cap = cap.copyOf(cap.size * 2); next = next.copyOf(next.size * 2)
            }
            to[m] = b; cap[m] = c; next[m] = head[a]; head[a] = m; m++
            to[m] = a; cap[m] = rc; next[m] = head[b]; head[b] = m; m++
        }

        private val level = IntArray(n)
        private val it = IntArray(n)
        private val queue = IntArray(n)

        private fun bfs(s: Int, t: Int): Boolean {
            java.util.Arrays.fill(level, -1)
            var qh = 0; var qt = 0
            queue[qt++] = s; level[s] = 0
            while (qh < qt) {
                val u = queue[qh++]
                var e = head[u]
                while (e >= 0) {
                    if (cap[e] > 0 && level[to[e]] < 0) { level[to[e]] = level[u] + 1; queue[qt++] = to[e] }
                    e = next[e]
                }
            }
            return level[t] >= 0
        }

        fun maxFlow(s: Int, t: Int): Long {
            var flow = 0L
            val path = IntArray(n)
            while (bfs(s, t)) {
                for (i in 0 until n) it[i] = head[i]
                var len = 0
                var u = s
                while (true) {
                    if (u == t) {
                        var bott = Int.MAX_VALUE
                        for (k in 0 until len) bott = min(bott, cap[path[k]])
                        var firstSat = -1
                        for (k in 0 until len) {
                            cap[path[k]] -= bott; cap[path[k] xor 1] += bott
                            if (firstSat < 0 && cap[path[k]] == 0) firstSat = k
                        }
                        flow += bott
                        len = firstSat
                        u = if (len == 0) s else to[path[len - 1]]
                        continue
                    }
                    var e = it[u]
                    while (e >= 0 && !(cap[e] > 0 && level[to[e]] == level[u] + 1)) e = next[e]
                    it[u] = e
                    if (e >= 0) {
                        path[len++] = e
                        u = to[e]
                    } else {
                        level[u] = -1 // dead end
                        if (u == s) break
                        len--
                        u = to[path[len] xor 1]
                        it[u] = next[it[u]]
                    }
                }
            }
            return flow
        }

        fun reachableFrom(s: Int): BooleanArray {
            val seen = BooleanArray(n)
            var qh = 0; var qt = 0
            queue[qt++] = s; seen[s] = true
            while (qh < qt) {
                val u = queue[qh++]
                var e = head[u]
                while (e >= 0) {
                    if (cap[e] > 0 && !seen[to[e]]) { seen[to[e]] = true; queue[qt++] = to[e] }
                    e = next[e]
                }
            }
            return seen
        }
    }

    /** Smallest box holding every pixel with alpha above 8: left, top, right (exclusive), bottom (exclusive). */
    fun bounds(mask: ByteArray, w: Int, h: Int): IntArray? {
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) {
            if ((mask[y * w + x].toInt() and 255) > 8) {
                if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
            }
        }
        return if (r < 0) null else intArrayOf(l, t, r + 1, b + 1)
    }
}
