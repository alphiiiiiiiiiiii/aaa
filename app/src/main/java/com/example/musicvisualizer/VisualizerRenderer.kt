package com.example.musicvisualizer

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.ui.graphics.lerp as lerpColor

private const val MAX_RAYS = 180
private const val CURVE_STEPS = 8
private const val DEG = 0.017453292f

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun smoothTo(cur: Float, target: Float, dt: Float, attackMs: Float, releaseMs: Float): Float {
    val tau = max(1f, if (target > cur) attackMs else releaseMs) / 1000f
    return cur + (target - cur) * (1f - exp(-dt / tau))
}

/** Applies sensitivity, minimum threshold and maximum response to a 0..1 level. */
private fun shape(v: Float, sens: Float, threshold: Float, cap: Float): Float {
    val x = v * sens
    val y = if (threshold >= 0.99f) 0f else max(0f, (x - threshold) / (1f - threshold))
    return (y / max(cap, 0.05f)).coerceIn(0f, 1f)
}

private fun pick(a: AudioAnalyzer, source: Int): Float = when (source) {
    1 -> a.rawBass
    2 -> a.rawMid
    3 -> a.rawHigh
    else -> a.rawLoudness
}

/** Average of the spectrum around [pos] (0 = lowest frequency, 1 = highest), +/- [hw]. */
private fun sampleAvg(raw: FloatArray, pos: Float, hw: Float): Float {
    val k = 5
    var sum = 0f
    for (i in 0 until k) {
        val p = (pos - hw + 2f * hw * (i + 0.5f) / k).coerceIn(0f, 1f)
        val x = p * (raw.size - 1)
        val i0 = x.toInt()
        val i1 = min(i0 + 1, raw.size - 1)
        val f = x - i0
        sum += raw[i0] * (1f - f) + raw[i1] * f
    }
    return sum / k
}

private class Resp(val sens: Float, val threshold: Float, val cap: Float, val attack: Float, val release: Float)

private fun resp(s: Settings, p: String) = Resp(
    s.num("$p.sens"), s.num("$p.threshold"), s.num("$p.cap"), s.num("$p.attack"), s.num("$p.release")
)

/** What a finger touched in edit mode. */
sealed class Hit {
    abstract val id: Int
    data class StarCenter(override val id: Int) : Hit()
    data class BoxCorner(override val id: Int, val corner: Int) : Hit()
    data class BoxBody(override val id: Int) : Hit()
    data class FreeBar(override val id: Int, val bar: Int) : Hit()
    data class UiElement(override val id: Int, val element: Int) : Hit()
    data class UiFrame(override val id: Int) : Hit()
    data class PieceCorner(override val id: Int, val element: Int, val corner: Int) : Hit()
}

/** Where an App UI frame is on screen, in pixels. [rot] is in degrees around the centre. */
class UiFrameGeo(val cx: Float, val cy: Float, val w: Float, val h: Float, val rot: Float) {
    val left get() = cx - w / 2f
    val top get() = cy - h / 2f

    /** Turns a screen point into the frame's own (unrotated) screen coordinates. */
    fun unrotate(p: Offset): Offset {
        if (rot == 0f) return p
        val a = -rot * DEG
        val dx = p.x - cx
        val dy = p.y - cy
        return Offset(cx + dx * cos(a) - dy * sin(a), cy + dx * sin(a) + dy * cos(a))
    }

    /** Turns a finger movement on screen into a movement in the frame's own direction. */
    fun unrotateDelta(dx: Float, dy: Float): Offset {
        if (rot == 0f) return Offset(dx, dy)
        val a = -rot * DEG
        return Offset(dx * cos(a) - dy * sin(a), dx * sin(a) + dy * cos(a))
    }
}

/**
 * Keeps the animation state of every object (smoothed levels, rotation angles) and draws the scene.
 * [update] runs once per frame; [draw] only paints, so the same code can later drive video export.
 */
class VisualizerRenderer {

    /** Animation state that belongs to one object. */
    private class ObjState {
        val barVals = FloatArray(AnalyzerConfig.BAR_COUNT)
        val elVals = FloatArray(MAX_ELEMENTS)
        val rayVals = FloatArray(MAX_RAYS)
        var level = 0f
        var coreAngle = 0f
        var rayAngle = 0f
    }

    private val states = HashMap<Int, ObjState>()
    private var beat = 0f
    private val path = Path()

    /** Size of the drawing area, remembered from the last frame (used to turn finger moves into %). */
    var canvasW = 1f
        private set
    var canvasH = 1f
        private set

    /** How close (in pixels) a finger must be to grab a handle. Set by the screen from its density. */
    var touchRadius = 40f

    // Reused objects for drawing warped (free-distorted) images.
    private val warpMatrix = android.graphics.Matrix()
    private val warpPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
    )
    private val warpSrc = FloatArray(8)
    private val quad = FloatArray(8)
    private var tintArgb = 0
    private var tintFilter: PorterDuffColorFilter? = null

    private fun stateFor(id: Int): ObjState = states.getOrPut(id) { ObjState() }

    // ------------------------------------------------------------------ update

    fun update(scene: Scene, a: AudioAnalyzer, dt: Float) {
        beat = a.beat
        states.keys.retainAll(scene.objects.map { it.id }.toSet())
        for (ob in scene.objects) {
            if (!scene.isShown(ob)) continue
            val st = stateFor(ob.id)
            when (ob.settings.mode) {
                Mode.BARS -> updateBars(ob.settings, st, a, dt)
                Mode.STAR -> updateStar(ob.settings, st, a, dt)
                Mode.UI -> updateUi(ob.settings, st, a, dt)
            }
        }
    }

    private fun updateBars(s: Settings, st: ObjState, a: AudioAnalyzer, dt: Float) {
        val n = BarLayout.count(s)
        val order = s.choice("bars.order")
        val r = resp(s, "bars")
        val hw = (if (order == 0) 0.5f else 1f) / n
        for (j in 0 until n) {
            val raw = when (val follow = s.choice(BarLayout.key("fb.follow", j))) {
                1 -> sampleAvg(a.rawBars, s.num(BarLayout.key("fb.freq", j)) / 100f, 0.5f / n)
                2, 3, 4, 5 -> pick(a, follow - 2)
                else -> sampleAvg(a.rawBars, BarLayout.freqPos(order, j, n), hw)
            }
            val target = shape(raw, r.sens, r.threshold, r.cap)
            st.barVals[j] = smoothTo(st.barVals[j], target, dt, r.attack, r.release)
        }
    }

    private fun updateUi(s: Settings, st: ObjState, a: AudioAnalyzer, dt: Float) {
        val n = uiCount(s)
        val r = resp(s, "ui")
        for (i in 0 until n) {
            val raw = when (val follow = s.choice(BarLayout.key("el.follow", i))) {
                0 -> 0f
                5 -> sampleAvg(a.rawBars, s.num(BarLayout.key("el.freq", i)) / 100f, 0.02f)
                else -> pick(a, follow - 1)
            }
            val target = if (raw <= 0f) 0f else shape(raw, r.sens, r.threshold, r.cap)
            st.elVals[i] = smoothTo(st.elVals[i], target, dt, r.attack, r.release)
        }
    }

    private fun updateStar(s: Settings, st: ObjState, a: AudioAnalyzer, dt: Float) {
        val r = resp(s, "star")
        val target = shape(pick(a, s.choice("star.source")), r.sens, r.threshold, r.cap)
        st.level = smoothTo(st.level, target, dt, r.attack, r.release)
        st.coreAngle = (st.coreAngle + s.num("star.spin") * dt) % 360f

        if (s.flag("rays.on")) {
            val n = s.num("rays.count").roundToInt().coerceIn(1, MAX_RAYS)
            val map = s.choice("rays.map")
            for (i in 0 until n) {
                val u = i / n.toFloat()
                val raw = when (map) {
                    2 -> a.rawLoudness
                    1 -> sampleAvg(a.rawBars, u, 0.5f / n)
                    else -> {
                        val m = if (u < 0.5f) u * 2f else (1f - u) * 2f
                        sampleAvg(a.rawBars, m, 1f / n)
                    }
                }
                val t = shape(raw, r.sens, r.threshold, r.cap)
                st.rayVals[i] = smoothTo(st.rayVals[i], t, dt, r.attack, r.release)
            }
            val spin = s.num("rays.spin") + s.num("rays.spinBoost") * st.level
            st.rayAngle = (st.rayAngle + spin * dt) % 360f
        }
    }

    // ------------------------------------------------------------------ draw

    /** Paints the scene. With [editing] on, handles for dragging are drawn on top. */
    fun draw(scope: DrawScope, scene: Scene, editing: Boolean = false, selectedBar: Int = 0) {
        with(scope) {
            canvasW = max(1f, size.width)
            canvasH = max(1f, size.height)
            drawBackground(scene.background)
            for (ob in scene.objects) {
                if (!scene.isShown(ob)) continue
                val st = stateFor(ob.id)
                when (ob.settings.mode) {
                    Mode.BARS -> if (ob.settings.choice("bars.layout") == 1) {
                        drawFreeBars(ob.settings, st)
                    } else {
                        drawBoxBars(ob.settings, st)
                        if (ob.settings.flag("box.outline") && !editing) drawBoxOutline(ob.settings, Color.White.copy(alpha = 0.5f), 1.5f)
                    }
                    Mode.STAR -> drawStar(ob.settings, st)
                    Mode.UI -> drawUi(ob.settings, st)
                }
            }
            if (editing) drawEditHandles(scene, selectedBar)
        }
    }

    private fun DrawScope.drawBackground(s: Settings) {
        drawRect(Color(s.color("bg.color")))
        val img = ImageStore.get(s.image("bg.image")) ?: return
        val scale = if (s.choice("bg.fit") == 0) {
            max(size.width / img.width, size.height / img.height)
        } else {
            min(size.width / img.width, size.height / img.height)
        }
        drawImg(
            img,
            (size.width - img.width * scale) / 2f, (size.height - img.height * scale) / 2f,
            img.width * scale, img.height * scale,
            s.num("bg.imageOpacity"), null
        )
    }

    /** Color of bar [j]: its own color if it has one, otherwise the group's color mode. */
    private fun barColor(s: Settings, j: Int, n: Int, c1: Color, c2: Color, opacity: Float): Color {
        val color = if (s.flag(BarLayout.key("fb.ownColor", j))) {
            Color(s.color(BarLayout.key("fb.color", j)))
        } else {
            val t = (j + 0.5f) / n
            when (s.choice("bars.colorMode")) {
                1 -> c1
                2 -> lerpColor(c1, c2, t)
                else -> Color.hsv(15f + 285f * BarLayout.freqPos(s.choice("bars.order"), j, n), 0.75f, 1f)
            }
        }
        return color.copy(alpha = opacity)
    }

    /** Corner [k] (0 = top-left, 1 = top-right, 2 = bottom-right, 3 = bottom-left) of a box, in pixels. */
    private fun corner(s: Settings, k: Int): Offset {
        val key = BarLayout.CORNER_KEYS[k]
        return Offset(canvasW * s.num("${key}x") / 100f, canvasH * s.num("${key}y") / 100f)
    }

    /**
     * Fit-in-box bars. Every bar is laid out in a flat "local" rectangle of [w] x [h] pixels and then each point
     * is mapped into the four-corner box (bilinear free distort), so rounded corners and images bend with the box.
     */
    private fun DrawScope.drawBoxBars(s: Settings, st: ObjState) {
        val tl = corner(s, 0)
        val tr = corner(s, 1)
        val br = corner(s, 2)
        val bl = corner(s, 3)
        val w = max(1f, ((tr - tl).getDistance() + (br - bl).getDistance()) / 2f)
        val h = max(1f, ((bl - tl).getDistance() + (br - tr).getDistance()) / 2f)
        fun map(x: Float, y: Float): Offset {
            val u = x / w
            val v = y / h
            val topX = lerpF(tl.x, tr.x, u)
            val topY = lerpF(tl.y, tr.y, u)
            val botX = lerpF(bl.x, br.x, u)
            val botY = lerpF(bl.y, br.y, u)
            return Offset(lerpF(topX, botX, v), lerpF(topY, botY, v))
        }

        if (s.choice("bars.style") == 1) {
            drawCurveBars(s, st, w, h, ::map)
            return
        }

        val n = BarLayout.count(s)
        val slot = w / n
        val baseW = slot * (1f - s.num("bars.gap") / 100f).coerceAtLeast(0.05f)
        val maxH = h * s.num("bars.maxHeight") / 100f
        val minH = h * s.num("bars.minHeight") / 100f
        val align = s.choice("bars.align")
        val c1 = Color(s.color("bars.color"))
        val c2 = Color(s.color("bars.color2"))
        val opacity = s.num("bars.opacity")
        val rounded = s.num("bars.rounded") / 100f
        val groupImg = s.image("bars.image")
        val imgMode = s.choice("bars.imageMode")
        val imgScale = s.num("bars.imageScale")

        for (j in 0 until n) {
            val barW = baseW * s.num(BarLayout.key("fb.w", j))
            val barH = lerpF(minH, max(minH, maxH), st.barVals[j]) * s.num(BarLayout.key("fb.len", j))
            val cx = j * slot + slot / 2f
            val color = barColor(s, j, n, c1, c2, opacity)
            val top: Float
            val bottom: Float
            when (align) {
                1 -> { top = (h - barH) / 2f; bottom = top + barH }
                2 -> { top = 0f; bottom = barH }
                else -> { bottom = h; top = h - barH }
            }
            val img = ImageStore.get(s.image(BarLayout.key("fb.image", j)) ?: groupImg)
            if (img == null) {
                if (barH < 0.5f || barW < 0.5f) continue
                val r = min(barW / 2f * rounded, barH / 2f)
                roundedRectPath(cx - barW / 2f, top, cx + barW / 2f, bottom, r, ::map)
                drawPath(path, color)
            } else {
                val aspect = img.width.toFloat() / img.height
                val tc: Color? = null
                val x0: Float
                val y0: Float
                val iw: Float
                val ih: Float
                when (imgMode) {
                    0 -> { x0 = cx - barW / 2f; y0 = top; iw = barW; ih = barH }
                    2 -> {
                        iw = slot * imgScale * s.num(BarLayout.key("fb.w", j))
                        ih = iw / aspect
                        val endY = if (align == 2) bottom else top
                        x0 = cx - iw / 2f; y0 = endY - ih / 2f
                    }
                    else -> {
                        ih = barH * imgScale
                        iw = ih * aspect
                        x0 = cx - iw / 2f
                        y0 = when (align) {
                            1 -> top + (barH - ih) / 2f
                            2 -> top
                            else -> bottom - ih
                        }
                    }
                }
                if (iw < 0.5f || ih < 0.5f) continue
                val p0 = map(x0, y0)
                val p1 = map(x0 + iw, y0)
                val p2 = map(x0 + iw, y0 + ih)
                val p3 = map(x0, y0 + ih)
                quad[0] = p0.x; quad[1] = p0.y; quad[2] = p1.x; quad[3] = p1.y
                quad[4] = p2.x; quad[5] = p2.y; quad[6] = p3.x; quad[7] = p3.y
                drawWarped(img, quad, opacity, tc)
            }
        }
    }

    private val curveVals = FloatArray(AnalyzerConfig.BAR_COUNT + 2)
    private val curveTmp = FloatArray(AnalyzerConfig.BAR_COUNT + 2)
    private val curveX = FloatArray((AnalyzerConfig.BAR_COUNT + 2) * CURVE_STEPS + 8)
    private val curveH = FloatArray((AnalyzerConfig.BAR_COUNT + 2) * CURVE_STEPS + 8)

    /**
     * Bars > Curve style: one smooth line through every bar's level, laid out in the box's flat local
     * rectangle ([w] x [h]) and bent into the four-corner box by [map], like the boxes.
     */
    private fun DrawScope.drawCurveBars(s: Settings, st: ObjState, w: Float, h: Float, map: (Float, Float) -> Offset) {
        val n = BarLayout.count(s)
        // Points: the two box ends plus one per bar centre.
        val m = n + 2
        for (j in 0 until n) curveVals[j + 1] = st.barVals[j] * s.num(BarLayout.key("fb.len", j))
        curveVals[0] = curveVals[1]
        curveVals[m - 1] = curveVals[m - 2]
        // Smoothness: a few passes of a soft [1 2 1] blur over neighbouring bars.
        val passes = (s.num("curve.smooth") / 100f * 8f).roundToInt()
        for (pass in 0 until passes) {
            for (i in 0 until m) {
                val a = curveVals[max(0, i - 1)]
                val c = curveVals[min(m - 1, i + 1)]
                curveTmp[i] = (a + 2f * curveVals[i] + c) / 4f
            }
            System.arraycopy(curveTmp, 0, curveVals, 0, m)
        }
        val maxH = h * s.num("bars.maxHeight") / 100f
        val minH = h * s.num("bars.minHeight") / 100f
        fun xAt(i: Int) = when (i) {
            0 -> 0f
            m - 1 -> w
            else -> (i - 0.5f) * w / n
        }
        // Catmull-Rom spline through the points, sampled CURVE_STEPS times per gap.
        var k = 0
        for (i in 0 until m - 1) {
            val i0 = max(0, i - 1)
            val i3 = min(m - 1, i + 2)
            val steps = if (i == m - 2) CURVE_STEPS + 1 else CURVE_STEPS
            for (q in 0 until steps) {
                val t = q / CURVE_STEPS.toFloat()
                curveX[k] = lerpF(xAt(i), xAt(i + 1), t)
                val v = catmull(curveVals[i0], curveVals[i], curveVals[i + 1], curveVals[i3], t).coerceIn(0f, 1.5f)
                curveH[k] = lerpF(minH, max(minH, maxH), v)
                k++
            }
        }
        val mode = s.choice("curve.mode")
        val mirrored = mode >= 2
        val filled = mode == 1 || mode == 3
        val align = s.choice("bars.align")
        val centred = mirrored || align == 1
        fun topY(hh: Float) = when {
            centred -> (h - hh) / 2f
            align == 2 -> hh
            else -> h - hh
        }
        fun bottomY(hh: Float) = (h + hh) / 2f
        val baseY = if (align == 2) 0f else h

        path.reset()
        var p = map(curveX[0], topY(curveH[0]))
        path.moveTo(p.x, p.y)
        for (i in 1 until k) { p = map(curveX[i], topY(curveH[i])); path.lineTo(p.x, p.y) }
        if (filled) {
            if (centred) {
                for (i in k - 1 downTo 0) { p = map(curveX[i], bottomY(curveH[i])); path.lineTo(p.x, p.y) }
            } else {
                p = map(w, baseY); path.lineTo(p.x, p.y)
                p = map(0f, baseY); path.lineTo(p.x, p.y)
            }
            path.close()
        } else if (centred) {
            p = map(curveX[0], bottomY(curveH[0]))
            path.moveTo(p.x, p.y)
            for (i in 1 until k) { p = map(curveX[i], bottomY(curveH[i])); path.lineTo(p.x, p.y) }
        }

        val opacity = s.num("bars.opacity")
        val c1 = Color(s.color("bars.color"))
        val c2 = Color(s.color("bars.color2"))
        val start = map(0f, h / 2f)
        val end = map(w, h / 2f)
        val brush: Brush = when (s.choice("bars.colorMode")) {
            1 -> SolidColor(c1.copy(alpha = opacity))
            2 -> Brush.linearGradient(listOf(c1.copy(alpha = opacity), c2.copy(alpha = opacity)), start, end)
            else -> {
                val order = s.choice("bars.order")
                val stops = Array(9) { i ->
                    val t = i / 8f
                    t to Color.hsv(15f + 285f * BarLayout.freqPosAt(order, t), 0.75f, 1f).copy(alpha = opacity)
                }
                Brush.linearGradient(*stops, start = start, end = end)
            }
        }
        val thick = max(1f, h * s.num("curve.thick") / 100f)
        val img = ImageStore.get(s.image("bars.image"))
        if (img != null) {
            // Curve picture: the picture is stretched over the whole (free-distorted) box and shows through the curve.
            drawCurveWithImage(img, filled, thick, opacity, map(0f, 0f), map(w, 0f), map(w, h), map(0f, h))
            return
        }
        if (filled) {
            drawPath(path, brush)
        } else {
            drawPath(path, brush, style = Stroke(width = thick, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    private val curvePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    private var curveShaderFor: android.graphics.Bitmap? = null
    private var curveShader: android.graphics.BitmapShader? = null
    private val curveMatrix = android.graphics.Matrix()

    /** Paints [path] (the curve) with [img] mapped onto the four box corners [p0]..[p3] (clockwise from top-left). */
    private fun DrawScope.drawCurveWithImage(
        img: ImageBitmap, filled: Boolean, thick: Float, alpha: Float, p0: Offset, p1: Offset, p2: Offset, p3: Offset
    ) {
        val bmp = img.asAndroidBitmap()
        if (curveShaderFor !== bmp) {
            curveShaderFor = bmp
            curveShader = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
        }
        val shader = curveShader ?: return
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        warpSrc[0] = 0f; warpSrc[1] = 0f; warpSrc[2] = bw; warpSrc[3] = 0f
        warpSrc[4] = bw; warpSrc[5] = bh; warpSrc[6] = 0f; warpSrc[7] = bh
        quad[0] = p0.x; quad[1] = p0.y; quad[2] = p1.x; quad[3] = p1.y
        quad[4] = p2.x; quad[5] = p2.y; quad[6] = p3.x; quad[7] = p3.y
        if (!curveMatrix.setPolyToPoly(warpSrc, 0, quad, 0, 4)) return
        shader.setLocalMatrix(curveMatrix)
        curvePaint.shader = shader
        curvePaint.style = if (filled) android.graphics.Paint.Style.FILL else android.graphics.Paint.Style.STROKE
        curvePaint.strokeWidth = thick
        curvePaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        drawIntoCanvas { it.nativeCanvas.drawPath(path.asAndroidPath(), curvePaint) }
    }

    private fun catmull(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (2f * p1 + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 + (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
    }

    /** Builds [path] as a rounded rectangle whose every point is passed through [map]. */
    private fun roundedRectPath(
        left: Float, top: Float, right: Float, bottom: Float, r: Float, map: (Float, Float) -> Offset
    ) {
        path.reset()
        var first = true
        fun add(x: Float, y: Float) {
            val p = map(x, y)
            if (first) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            first = false
        }
        if (r < 0.5f) {
            add(left, top); add(right, top); add(right, bottom); add(left, bottom)
        } else {
            val steps = 6
            // centres of the four corner arcs, clockwise from top-right; start angles in degrees
            val cxs = floatArrayOf(right - r, right - r, left + r, left + r)
            val cys = floatArrayOf(top + r, bottom - r, bottom - r, top + r)
            val starts = floatArrayOf(-90f, 0f, 90f, 180f)
            for (k in 0 until 4) {
                for (i in 0..steps) {
                    val ang = (starts[k] + 90f * i / steps) * DEG
                    add(cxs[k] + r * cos(ang), cys[k] + r * sin(ang))
                }
            }
        }
        path.close()
    }

    /** Free bars: every bar stands at its own point, rotated and sized on its own. */
    private fun DrawScope.drawFreeBars(s: Settings, st: ObjState) {
        val n = BarLayout.count(s)
        val short = min(size.width, size.height)
        val baseW = max(1f, short * s.num("free.width") / 100f)
        val maxL = short * s.num("free.maxLen") / 100f
        val minL = short * s.num("free.minLen") / 100f
        val anchor = s.choice("free.anchor")
        val baseRot = s.num("free.rotation")
        val c1 = Color(s.color("bars.color"))
        val c2 = Color(s.color("bars.color2"))
        val opacity = s.num("bars.opacity")
        val rounded = s.num("bars.rounded") / 100f
        val groupImg = s.image("bars.image")
        val imgMode = s.choice("bars.imageMode")
        val imgScale = s.num("bars.imageScale")

        for (j in 0 until n) {
            val p = Offset(size.width * BarLayout.x(s, j, n) / 100f, size.height * BarLayout.y(s, j) / 100f)
            val barW = baseW * s.num(BarLayout.key("fb.w", j))
            val len = lerpF(minL, max(minL, maxL), st.barVals[j]) * s.num(BarLayout.key("fb.len", j))
            // In the bar's own frame it points straight up from p; then everything is rotated around p.
            val top: Float
            val bottom: Float
            when (anchor) {
                1 -> { top = p.y - len / 2f; bottom = p.y + len / 2f }
                2 -> { top = p.y; bottom = p.y + len }
                else -> { top = p.y - len; bottom = p.y }
            }
            val color = barColor(s, j, n, c1, c2, opacity)
            val img = ImageStore.get(s.image(BarLayout.key("fb.image", j)) ?: groupImg)
            rotate(baseRot + s.num(BarLayout.key("fb.rot", j)), pivot = p) {
                if (img == null) {
                    if (len >= 0.5f) {
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(p.x - barW / 2f, top),
                            size = Size(barW, len),
                            cornerRadius = CornerRadius(min(barW / 2f * rounded, len / 2f))
                        )
                    }
                } else {
                    val aspect = img.width.toFloat() / img.height
                    val tc: Color? = null
                    when (imgMode) {
                        0 -> drawImg(img, p.x - barW / 2f, top, barW, len, opacity, tc)
                        2 -> {
                            val iw = barW * 1.4f * imgScale
                            val ih = iw / aspect
                            val endY = if (anchor == 2) bottom else top
                            drawImg(img, p.x - iw / 2f, endY - ih / 2f, iw, ih, opacity, tc)
                        }
                        else -> {
                            val ih = len * imgScale
                            val iw = ih * aspect
                            val y = when (anchor) {
                                1 -> top + (len - ih) / 2f
                                2 -> top
                                else -> bottom - ih
                            }
                            drawImg(img, p.x - iw / 2f, y, iw, ih, opacity, tc)
                        }
                    }
                }
            }
        }
    }

    /** A Star: glowing core (circle or image), plus optional rays around it. */
    private fun DrawScope.drawStar(s: Settings, st: ObjState) {
        val short = min(size.width, size.height)
        val c = Offset(size.width * s.num("star.x") / 100f, size.height * s.num("star.y") / 100f)
        val dMin = short * s.num("star.minSize") / 100f
        val dMax = max(dMin, short * s.num("star.maxSize") / 100f)
        val punch = 1f + s.num("star.beat") * beat * 0.35f
        val d = lerpF(dMin, dMax, st.level) * punch
        val opacity = s.num("star.opacity")
        val color = Color(s.color("star.color"))

        glow(c, d / 2f * s.num("star.glowSize"), color, s.num("star.glow") * (0.5f + 0.5f * st.level) * opacity)

        if (s.flag("rays.on")) drawRays(s, st, c, d / 2f, short)

        val img = ImageStore.get(s.image("star.image"))
        if (img != null) {
            drawImageCentered(
                img, c, d, s.num("star.rotation") + st.coreAngle, opacity, null
            )
        } else {
            drawCircle(color.copy(alpha = opacity), radius = d / 2f, center = c)
        }
    }

    private fun DrawScope.drawRays(s: Settings, st: ObjState, c: Offset, coreR: Float, short: Float) {
        val n = s.num("rays.count").roundToInt().coerceIn(1, MAX_RAYS)
        val rMin = short * s.num("rays.minLen") / 100f
        val rMax = max(rMin, short * s.num("rays.maxLen") / 100f)
        val thick = max(1f, short * s.num("rays.thick") / 100f)
        val rayOpacity = s.num("rays.opacity")
        val rayColor = Color(s.color("rays.color")).copy(alpha = rayOpacity)
        val tapered = s.choice("rays.style") == 1
        val rayImg = ImageStore.get(s.image("rays.image"))
        val keepRatio = s.choice("rays.imageFit") == 1
        val imgWidth = short * s.num("rays.imgWidth") / 100f
        val rayTint: Color? = null
        val baseAngle = s.num("rays.rotation") + st.rayAngle
        val start = coreR * 1.06f

        for (i in 0 until n) {
            val ang = baseAngle + 360f * i / n
            val len = max(1f, lerpF(rMin, rMax, st.rayVals[i]))
            if (rayImg != null) {
                val w = if (keepRatio) len * rayImg.width / rayImg.height else imgWidth
                rotate(ang, pivot = c) {
                    drawImg(rayImg, c.x - w / 2f, c.y - start - len, w, len, rayOpacity, rayTint)
                }
            } else {
                val rad = ang * DEG
                val dx = sin(rad)
                val dy = -cos(rad)
                val p0 = Offset(c.x + dx * start, c.y + dy * start)
                val p1 = Offset(p0.x + dx * len, p0.y + dy * len)
                if (tapered) {
                    path.reset()
                    path.moveTo(p0.x - dy * thick, p0.y + dx * thick)
                    path.lineTo(p1.x, p1.y)
                    path.lineTo(p0.x + dy * thick, p0.y - dx * thick)
                    path.close()
                    drawPath(path, rayColor)
                } else {
                    drawLine(rayColor, p0, p1, strokeWidth = thick, cap = StrokeCap.Round)
                }
            }
        }
    }

    // ------------------------------------------------------------------ App UI

    private fun uiCount(s: Settings) = s.num("ui.count").roundToInt().coerceIn(0, MAX_ELEMENTS)

    fun uiFrame(s: Settings): UiFrameGeo {
        val w = canvasW * s.num("ui.width") / 100f
        return UiFrameGeo(
            canvasW * s.num("ui.x") / 100f, canvasH * s.num("ui.y") / 100f,
            w, w * s.num("ui.aspect") / 100f, s.num("ui.rotation")
        )
    }

    private val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
    }

    private fun DrawScope.drawUi(s: Settings, st: ObjState) {
        val f = uiFrame(s)
        if (f.w < 1f || f.h < 0.5f) return
        val ref = ImageStore.get(s.image("ui.ref"))
        rotate(f.rot, pivot = Offset(f.cx, f.cy)) {
            if (s.flag("ui.bgOn")) {
                drawRoundRect(
                    color = Color(s.color("ui.bgColor")),
                    topLeft = Offset(f.left, f.top),
                    size = Size(f.w, f.h),
                    cornerRadius = CornerRadius(f.h * s.num("ui.bgCorner") / 100f)
                )
            }
            val show = s.choice("ui.refShow")
            if (ref != null && show > 0) {
                val op = s.num("ui.refOpacity") * (if (show == 1) 0.35f else 1f)
                drawImg(ref, f.left, f.top, f.w, f.h, op, null)
            }
            for (i in 0 until uiCount(s)) drawElement(s, st, i, f, ref)
        }
    }

    private fun DrawScope.drawElement(s: Settings, st: ObjState, i: Int, f: UiFrameGeo, ref: ImageBitmap?) {
        fun k(name: String) = BarLayout.key(name, i)
        val level = st.elVals[i]
        val kind = s.choice(k("el.kind"))
        val grow = 1f + s.num(k("el.pulse")) * level + s.num(k("el.beat")) * beat * 0.35f
        val alpha = (s.num(k("el.opacity")) * (1f - s.num(k("el.fade")) * (1f - level))).coerceIn(0f, 1f)
        val base = Color(s.color(k("el.color")))
        val color = (if (s.flag(k("el.activeOn"))) lerpColor(base, Color(s.color(k("el.activeColor"))), level) else base)
            .copy(alpha = alpha)
        val rotDeg = s.num(k("el.rot")) + s.num(k("el.wiggle")) * level
        val glowAmt = s.num(k("el.glow")) * level
        val glowColor = Color(s.color(k("el.glowColor")))

        if (kind == 5) {
            // A piece cut out of the reference screenshot, staying where it is in the screenshot.
            val img = ref ?: return
            val l = min(s.num(k("el.cropL")), s.num(k("el.cropR"))) / 100f
            val r = max(s.num(k("el.cropL")), s.num(k("el.cropR"))) / 100f
            val t = min(s.num(k("el.cropT")), s.num(k("el.cropB"))) / 100f
            val b = max(s.num(k("el.cropT")), s.num(k("el.cropB"))) / 100f
            val rx = f.left + f.w * l
            val ry = f.top + f.h * t
            val rw = f.w * (r - l)
            val rh = f.h * (b - t)
            if (rw < 1f || rh < 1f) return
            if (s.flag(k("el.cover"))) drawRect(Color(s.color(k("el.coverColor"))), Offset(rx, ry), Size(rw, rh))
            val c = Offset(rx + rw / 2f, ry + rh / 2f - s.num(k("el.bounce")) / 100f * rh * level)
            glow(c, max(rw, rh) * 0.9f * grow, glowColor, glowAmt)
            val sx = (img.width * l).roundToInt()
            val sy = (img.height * t).roundToInt()
            val sw = (img.width * (r - l)).roundToInt().coerceAtLeast(1).coerceAtMost(img.width - sx)
            val sh = (img.height * (b - t)).roundToInt().coerceAtLeast(1).coerceAtMost(img.height - sy)
            if (sw < 1 || sh < 1) return
            val dw = rw * grow
            val dh = rh * grow
            rotate(rotDeg, pivot = c) {
                drawImage(
                    image = img,
                    srcOffset = IntOffset(sx, sy),
                    srcSize = IntSize(sw, sh),
                    dstOffset = IntOffset((c.x - dw / 2f).roundToInt(), (c.y - dh / 2f).roundToInt()),
                    dstSize = IntSize(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1)),
                    alpha = alpha,
                    filterQuality = FilterQuality.High
                )
            }
            return
        }

        val sizePx = f.w * s.num(k("el.size")) / 100f
        val hPx = f.w * s.num(k("el.h")) / 100f
        val tall = when (kind) {
            2, 3, 4 -> hPx
            else -> sizePx
        }
        val p = Offset(
            f.left + f.w * s.num(k("el.x")) / 100f,
            f.top + f.h * s.num(k("el.y")) / 100f - s.num(k("el.bounce")) / 100f * tall * level
        )
        glow(p, max(sizePx, tall) * 0.9f * grow, glowColor, glowAmt)
        val img = ImageStore.get(s.image(k("el.image")))
        rotate(rotDeg, pivot = p) {
            if (img != null) {
                drawImageCentered(img, p, sizePx * grow, 0f, alpha, null)
            } else {
                when (kind) {
                    0 -> IconLib.draw(this, s.choice(k("el.icon")), p, sizePx * grow, color, s.num(k("el.stroke")))
                    1 -> drawCircle(color, sizePx * grow / 2f, p)
                    2 -> {
                        val w = sizePx * grow
                        val h = hPx * grow
                        drawRoundRect(
                            color = color, topLeft = Offset(p.x - w / 2f, p.y - h / 2f), size = Size(w, h),
                            cornerRadius = CornerRadius(min(w, h) / 2f * s.num(k("el.corner")) / 100f)
                        )
                    }
                    3 -> {
                        val half = sizePx * grow / 2f
                        drawLine(color, Offset(p.x - half, p.y), Offset(p.x + half, p.y), strokeWidth = max(1f, hPx * grow), cap = StrokeCap.Round)
                    }
                    else -> {
                        val text = s.text(k("el.text"))
                        if (text.isNotEmpty()) {
                            textPaint.textSize = max(1f, hPx * grow)
                            textPaint.color = color.toArgb()
                            textPaint.typeface = if (s.flag(k("el.bold"))) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                            val fm = textPaint.fontMetrics
                            val baseline = p.y - (fm.ascent + fm.descent) / 2f
                            drawIntoCanvas { it.nativeCanvas.drawText(text, p.x, baseline, textPaint) }
                        }
                    }
                }
            }
        }
    }

    /** Centre and half-size (in the frame's unrotated screen coordinates) used to grab element [i]. */
    private fun elementBox(s: Settings, i: Int, f: UiFrameGeo): Pair<Offset, Size> {
        fun k(name: String) = BarLayout.key(name, i)
        val kind = s.choice(k("el.kind"))
        if (kind == 5) {
            val l = min(s.num(k("el.cropL")), s.num(k("el.cropR"))) / 100f
            val r = max(s.num(k("el.cropL")), s.num(k("el.cropR"))) / 100f
            val t = min(s.num(k("el.cropT")), s.num(k("el.cropB"))) / 100f
            val b = max(s.num(k("el.cropT")), s.num(k("el.cropB"))) / 100f
            return Offset(f.left + f.w * (l + r) / 2f, f.top + f.h * (t + b) / 2f) to Size(f.w * (r - l) / 2f, f.h * (b - t) / 2f)
        }
        val sizePx = f.w * s.num(k("el.size")) / 100f
        val hPx = f.w * s.num(k("el.h")) / 100f
        val half = when (kind) {
            2 -> Size(sizePx / 2f, hPx / 2f)
            3 -> Size(sizePx / 2f, hPx / 2f)
            4 -> Size(hPx * 0.35f * max(1, s.text(k("el.text")).length), hPx / 2f)
            else -> Size(sizePx / 2f, sizePx / 2f)
        }
        return Offset(f.left + f.w * s.num(k("el.x")) / 100f, f.top + f.h * s.num(k("el.y")) / 100f) to half
    }

    /** The element of App UI [s] under the finger, topmost first, or -1. */
    private fun hitElement(s: Settings, f: UiFrameGeo, finger: Offset): Int {
        val q = f.unrotate(finger)
        val grab = touchRadius * 0.6f
        var best = -1
        var bestArea = Float.MAX_VALUE
        for (i in uiCount(s) - 1 downTo 0) {
            val (c, half) = elementBox(s, i, f)
            val hw = max(half.width, grab)
            val hh = max(half.height, grab)
            if (abs(q.x - c.x) <= hw && abs(q.y - c.y) <= hh) {
                // Prefer the smallest element under the finger, so a big background box never hides an icon.
                val area = hw * hh
                if (area < bestArea) { bestArea = area; best = i }
            }
        }
        return best
    }

    private fun DrawScope.drawUiHandles(s: Settings, sel: Boolean, selectedElement: Int) {
        val f = uiFrame(s)
        rotate(f.rot, pivot = Offset(f.cx, f.cy)) {
            drawRect(
                if (sel) selectedTint else Color.White.copy(alpha = 0.6f),
                Offset(f.left, f.top), Size(f.w, f.h), style = Stroke(width = if (sel) 3f else 1.5f)
            )
            if (!sel) return@rotate
            for (i in 0 until uiCount(s)) {
                val (c, half) = elementBox(s, i, f)
                if (i == selectedElement) {
                    val piece = s.choice(BarLayout.key("el.kind", i)) == 5
                    val m = if (piece) 0f else 4f
                    drawRect(
                        selectedTint, Offset(c.x - half.width - m, c.y - half.height - m),
                        Size(half.width * 2f + 2 * m, half.height * 2f + 2 * m), style = Stroke(width = 3f)
                    )
                    if (piece) {
                        // corner handles: drag them to resize the cut-out box
                        val r = touchRadius * 0.22f
                        handle(Offset(c.x - half.width, c.y - half.height), r, selectedTint)
                        handle(Offset(c.x + half.width, c.y - half.height), r, selectedTint)
                        handle(Offset(c.x + half.width, c.y + half.height), r, selectedTint)
                        handle(Offset(c.x - half.width, c.y + half.height), r, selectedTint)
                    }
                } else {
                    drawCircle(handleRing.copy(alpha = 0.7f), radius = touchRadius * 0.12f + 2f, center = c)
                    drawCircle(handleFill.copy(alpha = 0.8f), radius = touchRadius * 0.12f, center = c)
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun DrawScope.glow(center: Offset, radius: Float, color: Color, strength: Float) {
        if (radius < 1f || strength <= 0.01f) return
        val a = min(1f, strength)
        drawCircle(
            brush = Brush.radialGradient(
                0f to color.copy(alpha = a),
                0.3f to color.copy(alpha = a * 0.4f),
                1f to color.copy(alpha = 0f),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center,
            blendMode = BlendMode.Plus
        )
    }

    private fun DrawScope.drawImg(
        img: ImageBitmap, x: Float, y: Float, w: Float, h: Float, alpha: Float, tint: Color?
    ) {
        val iw = w.roundToInt()
        val ih = h.roundToInt()
        if (iw < 1 || ih < 1) return
        drawImage(
            image = img,
            dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
            dstSize = IntSize(iw, ih),
            alpha = alpha,
            colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.SrcIn) },
            filterQuality = FilterQuality.High
        )
    }

    /** Draws [img] centred on [center], its longest side being [longSide] pixels, keeping its shape. */
    private fun DrawScope.drawImageCentered(
        img: ImageBitmap, center: Offset, longSide: Float, rotationDeg: Float, alpha: Float, tint: Color?
    ) {
        val sc = longSide / max(img.width, img.height)
        val w = img.width * sc
        val h = img.height * sc
        rotate(rotationDeg, pivot = center) {
            drawImg(img, center.x - w / 2f, center.y - h / 2f, w, h, alpha, tint)
        }
    }

    /** Draws [img] stretched onto the four points in [q] (top-left, top-right, bottom-right, bottom-left). */
    private fun DrawScope.drawWarped(img: ImageBitmap, q: FloatArray, alpha: Float, tint: Color?) {
        val bmp = img.asAndroidBitmap()
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        warpSrc[0] = 0f; warpSrc[1] = 0f; warpSrc[2] = w; warpSrc[3] = 0f
        warpSrc[4] = w; warpSrc[5] = h; warpSrc[6] = 0f; warpSrc[7] = h
        if (!warpMatrix.setPolyToPoly(warpSrc, 0, q, 0, 4)) return // a collapsed box
        warpPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        warpPaint.colorFilter = if (tint == null) {
            null
        } else {
            val argb = tint.toArgb()
            if (tintFilter == null || argb != tintArgb) {
                tintArgb = argb
                tintFilter = PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN)
            }
            tintFilter
        }
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.concat(warpMatrix)
            nc.drawBitmap(bmp, 0f, 0f, warpPaint)
            nc.restore()
        }
    }

    // ------------------------------------------------------------------ edit mode

    private val handleFill = Color.White
    private val handleRing = Color(0xFF202028)
    private val selectedTint = Color(0xFFFFD54F)

    private fun DrawScope.drawBoxOutline(s: Settings, color: Color, width: Float) {
        path.reset()
        val c0 = corner(s, 0)
        path.moveTo(c0.x, c0.y)
        for (k in 1..3) {
            val c = corner(s, k)
            path.lineTo(c.x, c.y)
        }
        path.close()
        drawPath(path, color, style = Stroke(width = width))
    }

    private fun DrawScope.handle(c: Offset, r: Float, fill: Color) {
        drawCircle(handleRing, radius = r + 3f, center = c)
        drawCircle(fill, radius = r, center = c)
    }

    private fun starCenter(s: Settings) = Offset(canvasW * s.num("star.x") / 100f, canvasH * s.num("star.y") / 100f)

    private fun starRadius(s: Settings): Float =
        min(canvasW, canvasH) * max(s.num("star.minSize"), s.num("star.maxSize")) / 200f

    private fun freeBarPoint(s: Settings, j: Int, n: Int) =
        Offset(canvasW * BarLayout.x(s, j, n) / 100f, canvasH * BarLayout.y(s, j) / 100f)

    private fun DrawScope.drawEditHandles(scene: Scene, selectedBar: Int) {
        val small = touchRadius * 0.28f
        for (ob in scene.objects) {
            if (!scene.isShown(ob)) continue
            val s = ob.settings
            // a selected group highlights all its members
            val sel = if (scene.selectedGroupId != 0) ob.groupId == scene.selectedGroupId else ob.id == scene.selectedId
            when (s.mode) {
                Mode.STAR -> {
                    val c = starCenter(s)
                    drawCircle(
                        if (sel) selectedTint else Color.White.copy(alpha = 0.6f),
                        radius = max(touchRadius, starRadius(s)), center = c,
                        style = Stroke(width = if (sel) 4f else 2f)
                    )
                    handle(c, small, if (sel) selectedTint else handleFill)
                }
                Mode.UI -> drawUiHandles(s, sel, selectedBar)
                Mode.BARS -> if (s.choice("bars.layout") == 1) {
                    val n = BarLayout.count(s)
                    for (j in 0 until n) {
                        val p = freeBarPoint(s, j, n)
                        val chosen = sel && j == selectedBar
                        handle(p, if (chosen) small * 1.8f else small, if (chosen) selectedTint else handleFill)
                    }
                } else {
                    drawBoxOutline(s, if (sel) selectedTint else Color.White.copy(alpha = 0.6f), if (sel) 4f else 2f)
                    for (k in 0 until 4) handle(corner(s, k), if (sel) small * 1.8f else small, if (sel) selectedTint else handleFill)
                }
            }
        }
    }

    /**
     * Finds what is under the finger at ([x], [y]). Handles (star centres, box corners, free-bar points) win,
     * checking the selected object first and then from front to back. Only the selected box can be grabbed by
     * its inside, so a big box never hides the objects behind it.
     */
    fun hitTest(scene: Scene, x: Float, y: Float, selectedElement: Int = -1): Hit? {
        val f = Offset(x, y)
        // The corners of the selected screenshot piece come first, so its cut-out box can be resized.
        val chosen = scene.selected
        if (chosen != null && scene.isShown(chosen) && chosen.settings.mode == Mode.UI && selectedElement in 0 until uiCount(chosen.settings) &&
            chosen.settings.choice(BarLayout.key("el.kind", selectedElement)) == 5
        ) {
            val g = uiFrame(chosen.settings)
            val q = g.unrotate(f)
            val (c, half) = elementBox(chosen.settings, selectedElement, g)
            val corners = listOf(
                Offset(c.x - half.width, c.y - half.height), Offset(c.x + half.width, c.y - half.height),
                Offset(c.x + half.width, c.y + half.height), Offset(c.x - half.width, c.y + half.height)
            )
            var best = -1
            var bestD = touchRadius
            corners.forEachIndexed { k, p ->
                val d = (p - q).getDistance()
                if (d <= bestD) { bestD = d; best = k }
            }
            if (best >= 0) return Hit.PieceCorner(chosen.id, selectedElement, best)
        }
        val shown = scene.objects.filter { scene.isShown(it) }
        val order = shown.filter { it.id == scene.selectedId } + shown.filter { it.id != scene.selectedId }.reversed()
        for (ob in order) {
            val s = ob.settings
            when (s.mode) {
                Mode.STAR -> {
                    if ((starCenter(s) - f).getDistance() <= max(touchRadius, starRadius(s))) return Hit.StarCenter(ob.id)
                }
                Mode.UI -> {
                    val e = hitElement(s, uiFrame(s), f)
                    if (e >= 0) return Hit.UiElement(ob.id, e)
                }
                Mode.BARS -> if (s.choice("bars.layout") == 1) {
                    val n = BarLayout.count(s)
                    var best = -1
                    var bestD = touchRadius
                    for (j in 0 until n) {
                        val d = (freeBarPoint(s, j, n) - f).getDistance()
                        if (d <= bestD) { bestD = d; best = j }
                    }
                    if (best >= 0) return Hit.FreeBar(ob.id, best)
                } else {
                    var best = -1
                    var bestD = touchRadius * 1.3f
                    for (k in 0 until 4) {
                        val d = (corner(s, k) - f).getDistance()
                        if (d <= bestD) { bestD = d; best = k }
                    }
                    if (best >= 0) return Hit.BoxCorner(ob.id, best)
                }
            }
        }
        val sel = scene.selected
        if (sel != null && scene.isShown(sel) && sel.settings.mode == Mode.BARS && sel.settings.choice("bars.layout") == 0) {
            if (insideQuad(sel.settings, f)) return Hit.BoxBody(sel.id)
        }
        if (sel != null && scene.isShown(sel) && sel.settings.mode == Mode.UI) {
            val g = uiFrame(sel.settings)
            val q = g.unrotate(f)
            if (abs(q.x - g.cx) <= g.w / 2f && abs(q.y - g.cy) <= max(g.h / 2f, touchRadius * 0.6f)) return Hit.UiFrame(sel.id)
        }
        return null
    }

    private fun insideQuad(s: Settings, p: Offset): Boolean {
        var inside = false
        var k2 = 3
        for (k in 0 until 4) {
            val a = corner(s, k)
            val b = corner(s, k2)
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
            k2 = k
        }
        return inside
    }
}
