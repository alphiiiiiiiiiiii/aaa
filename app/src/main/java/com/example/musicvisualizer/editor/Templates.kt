package com.example.musicvisualizer.editor

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Built-in starting points for new projects, and colour helpers (palette from an album cover, recolour).
 * Templates are just projects built from ordinary layers, so everything in them can be edited.
 */
object Templates {
    val builtIn = listOf("Empty", "Collage (go-to style)", "Poster red/white/blue", "Minimal lyrics")

    fun build(kind: String, name: String, w: Int, h: Int, fps: Int, seconds: Int): Project {
        val p = Project(name).apply { width = w; height = h; this.fps = fps; durationFrames = seconds * fps }
        val end = p.durationFrames
        fun add(type: LayerType, n: String, f: Layer.() -> Unit) = Layer(p.newId(), type, n).also { it.endFrame = end; it.f(); p.layers.add(it) }
        val cx = w / 2f; val cy = h / 2f
        when (kind) {
            "Collage (go-to style)" -> {
                p.background = 0xFFF4F8F2.toInt()
                add(LayerType.GENERATOR, "Glyph scatter") { str["gen"] = "glyphs"; color = 0xFF2B2B2B.toInt(); color2 = 0xFF19B5B0.toInt() }
                add(LayerType.SHAPE, "Photo frame (replace with a clip)") { str["shape"] = "rect"; p("w").value = w * 0.38f; p("h").value = h * 0.62f; color = 0xFF6E9B5A.toInt() }
                add(LayerType.TEXT, "Camera info caption") {
                    str["text"] = "16° 8° 20.21 | somewhere | fps 30 | 12:19 PM | \"clip#1.mp4\""; str["font"] = "serif"; str["in"] = "typewriter"; str["unit"] = "letter"
                    p("size").value = 30f; p("tracking").value = 0.02f; p("y").value = cy - h * 0.36f; color = 0xFF222222.toInt(); p("stagger").value = 0.6f
                }
                add(LayerType.GENERATOR, "Scribble lines") { str["gen"] = "scribble"; color = 0xFF111111.toInt(); startFrame = fps * 2; p("grow").value = 1.5f; p("count").value = 8f }
                add(LayerType.GENERATOR, "Ink splatter") { str["gen"] = "splatter"; color = 0xFF1E3A5A.toInt(); startFrame = fps * 4; endFrame = fps * 6 }
                add(LayerType.GENERATOR, "Glitch blocks") { str["gen"] = "glitch"; color = 0xFF1B1B1B.toInt(); color2 = Color.WHITE; startFrame = fps * 6 }
                add(LayerType.ADJUST, "Invert flash") {
                    startFrame = fps * 3 + fps / 3; endFrame = startFrame + 3
                    effects.add(LayerEffect(Fx.INVERT, AnimProp(1f)))
                }
                add(LayerType.ADJUST, "RGB split + film") {
                    startFrame = fps * 6; effects.add(LayerEffect(Fx.RGB, AnimProp(6f))); effects.add(LayerEffect(Fx.FILM, AnimProp(0.6f)))
                }
            }
            "Poster red/white/blue" -> {
                p.background = 0xFF050A24.toInt()
                add(LayerType.GENERATOR, "Grid floor") { str["gen"] = "grid"; color = 0xFF7896FF.toInt() }
                add(LayerType.GENERATOR, "Light rays") { str["gen"] = "rays"; color = 0xFFE61E2D.toInt(); color2 = 0xFFFFE1E1.toInt(); p("y").value = cy * 1.05f; p("size").value = 140f }
                add(LayerType.SHAPE, "Blind 1 (blocks light)") { str["shape"] = "rect"; p("w").value = w * 1.2f; p("h").value = 26f; p("y").value = cy * 0.9f; color = 0xFF0A1646.toInt(); blocksLight = true }
                add(LayerType.SHAPE, "Blind 2 (blocks light)") { str["shape"] = "rect"; p("w").value = w * 1.2f; p("h").value = 26f; p("y").value = cy * 1.1f; color = 0xFF0A1646.toInt(); blocksLight = true }
                add(LayerType.TEXT, "Title") { str["text"] = "TITLE"; str["in"] = "drop"; p("size").value = 160f; p("y").value = h * 0.2f; color = Color.WHITE; p("tracking").value = 0.15f }
                add(LayerType.GENERATOR, "Rising embers") { str["gen"] = "embers"; color = 0xFFE61E2D.toInt() }
                add(LayerType.ADJUST, "Grade + film") {
                    effects.add(LayerEffect(Fx.GRADE, AnimProp(1f))); effects.add(LayerEffect(Fx.FILM, AnimProp(1f)))
                    p("contrast").value = 1.15f; p("saturation").value = 1.1f; p("liftB").value = 0.05f
                }
            }
            "Minimal lyrics" -> {
                p.background = 0xFFF7F1EC.toInt()
                add(LayerType.LYRICS, "Lyrics") { str["in"] = "fadeUp"; str["box"] = "1"; str["font"] = "sans-serif-light"; p("size").value = 64f; p("tracking").value = 0.25f; p("y").value = h * 0.15f; color = 0xFF46405F.toInt(); color2 = 0xC8FFB0D0.toInt() }
                add(LayerType.GENERATOR, "Sparkles") { str["gen"] = "sparkles"; color = Color.WHITE }
            }
            else -> {}
        }
        return p
    }

    /** Five main colours of a picture (simple colour-bucket count), most common first. */
    fun palette(b: Bitmap): List<Int> {
        val s = Bitmap.createScaledBitmap(b, 64, 64, true)
        val counts = HashMap<Int, Int>()
        for (y in 0 until 64) for (x in 0 until 64) {
            val c = s.getPixel(x, y)
            val key = ((Color.red(c) shr 5) shl 6) or ((Color.green(c) shr 5) shl 3) or (Color.blue(c) shr 5)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val picked = ArrayList<Int>()
        for ((k, _) in counts.entries.sortedByDescending { it.value }) {
            val c = Color.rgb(((k shr 6) and 7) * 36 + 16, ((k shr 3) and 7) * 36 + 16, (k and 7) * 36 + 16)
            if (picked.none { dist(it, c) < 90 }) picked.add(c)
            if (picked.size == 5) break
        }
        return picked
    }

    private fun dist(a: Int, b: Int): Int = kotlin.math.abs(Color.red(a) - Color.red(b)) + kotlin.math.abs(Color.green(a) - Color.green(b)) + kotlin.math.abs(Color.blue(a) - Color.blue(b))

    private fun lum(c: Int) = Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)

    /** Recolours a project with [pal]: background and every layer colour mapped by brightness order. */
    fun recolor(p: Project, pal: List<Int>) {
        if (pal.isEmpty()) return
        val sorted = pal.sortedBy { lum(it) }
        fun map(c: Int): Int { val i = (lum(c) / 2550f * (sorted.size - 1)).toInt().coerceIn(0, sorted.size - 1); return (sorted[i] and 0x00FFFFFF) or (c and 0xFF000000.toInt()) }
        p.background = map(p.background)
        p.layers.forEach { it.color = map(it.color); it.color2 = map(it.color2) }
    }
}
