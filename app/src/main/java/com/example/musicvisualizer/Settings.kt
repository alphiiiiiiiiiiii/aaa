package com.example.musicvisualizer

import org.json.JSONObject
import java.io.File

/** The kinds of object that can be added to the scene. */
enum class Mode(val label: String) {
    BARS("Bars"),
    STAR("Star"),
    UI("App UI"),
}

/** One adjustable setting. The settings screen is generated from these, so adding a line adds a control. */
sealed class Param(val key: String, val label: String) {
    class Num(
        key: String, label: String,
        val min: Float, val max: Float, val default: Float,
        val unit: String = "", val decimals: Int = 0
    ) : Param(key, label)

    class Toggle(key: String, label: String, val default: Boolean) : Param(key, label)
    class Choice(key: String, label: String, val options: List<String>, val default: Int) : Param(key, label)
    class ColorPick(key: String, label: String, val default: Int) : Param(key, label)
    class ImageSlot(key: String, label: String) : Param(key, label)
    class TextInput(key: String, label: String, val default: String) : Param(key, label)
}

/**
 * A group of settings shown as one coloured card. If [gateKey] is set, the card only shows while that
 * setting equals [gateValue] (a toggle that is on counts as 1, a choice counts as its option number).
 */
class Section(val title: String, val params: List<Param>, val gateKey: String? = null, val gateValue: Int = 1) {
    fun isShown(s: Settings): Boolean = gateKey == null || s.choice(gateKey) == gateValue
}

/** Most elements one App UI object can hold. */
const val MAX_ELEMENTS = 160

object Registry {
    private val WHITE = 0xFFFFFFFF.toInt()
    private val BLACK = 0xFF000000.toInt()
    private val SKY = 0xFF4DA3FF.toInt()
    private val SOURCES = listOf("Loudness", "Bass", "Mid", "High")

    private fun response(p: String, attack: Float, release: Float, sourceLabel: String?): Section {
        val list = ArrayList<Param>()
        if (sourceLabel != null) list.add(Param.Choice("$p.source", sourceLabel, SOURCES, 0))
        list.add(Param.Num("$p.sens", "Sensitivity", 0.2f, 4f, 1f, "×", 2))
        list.add(Param.Num("$p.threshold", "Minimum threshold", 0f, 0.8f, 0f, "", 2))
        list.add(Param.Num("$p.cap", "Maximum response", 0.2f, 1f, 1f, "", 2))
        list.add(Param.Num("$p.attack", "Attack (rise time)", 5f, 400f, attack, " ms"))
        list.add(Param.Num("$p.release", "Release (fall time)", 30f, 2000f, release, " ms"))
        return Section("Audio response", list)
    }

    val global: List<Section> = listOf(
        Section(
            "Background", listOf(
                Param.ColorPick("bg.color", "Color", BLACK),
                Param.ImageSlot("bg.image", "Background image"),
                Param.Choice("bg.fit", "Image fit", listOf("Fill screen", "Fit inside"), 0),
                Param.Num("bg.imageOpacity", "Image brightness", 0f, 1f, 1f, "", 2),
            )
        )
    )

    private val bars = listOf(
        Section(
            "Bar layout", listOf(
                Param.Choice("bars.layout", "Layout mode", listOf("Fit in box", "Free bars"), 0),
                Param.Num("bars.count", "Number of bars", 1f, 96f, 48f),
                Param.Choice("bars.order", "Frequency order", listOf("Bass left", "Bass center", "Bass edges"), 0),
            )
        ),
        Section(
            "Box: bars", listOf(
                Param.Choice("bars.style", "Shape", listOf("Boxes", "Curve"), 0),
                Param.Choice("bars.align", "Bars grow from", listOf("Bottom edge", "Middle", "Top edge"), 0),
                Param.Num("bars.gap", "Gap between bars", 0f, 80f, 30f, "%"),
                Param.Num("bars.maxHeight", "Maximum height", 10f, 100f, 92f, "% of box"),
                Param.Num("bars.minHeight", "Minimum height", 0f, 20f, 1f, "% of box", 1),
            ),
            "bars.layout", 0
        ),
        Section(
            "Box: corners (free distort)", listOf(
                Param.Num("box.tlx", "Top-left X", -50f, 150f, 0f, "%", 1),
                Param.Num("box.tly", "Top-left Y", -50f, 150f, 0f, "%", 1),
                Param.Num("box.trx", "Top-right X", -50f, 150f, 100f, "%", 1),
                Param.Num("box.try", "Top-right Y", -50f, 150f, 0f, "%", 1),
                Param.Num("box.brx", "Bottom-right X", -50f, 150f, 100f, "%", 1),
                Param.Num("box.bry", "Bottom-right Y", -50f, 150f, 100f, "%", 1),
                Param.Num("box.blx", "Bottom-left X", -50f, 150f, 0f, "%", 1),
                Param.Num("box.bly", "Bottom-left Y", -50f, 150f, 100f, "%", 1),
                Param.Toggle("box.outline", "Show box outline (also while not editing)", false),
            ),
            "bars.layout", 0
        ),
        Section(
            "Free bars: all bars", listOf(
                Param.Choice("free.anchor", "Each bar grows", listOf("Up from its point", "Both ways", "Down from its point"), 0),
                Param.Num("free.width", "Bar width", 0.2f, 20f, 1.4f, "%", 1),
                Param.Num("free.maxLen", "Maximum length", 1f, 100f, 40f, "%", 1),
                Param.Num("free.minLen", "Minimum length", 0f, 20f, 0.5f, "%", 1),
                Param.Num("free.rotation", "Rotation of all bars", -180f, 180f, 0f, "°"),
            ),
            "bars.layout", 1
        ),
        Section(
            "Look", listOf(
                Param.Choice("bars.colorMode", "Color mode", listOf("Rainbow", "Single color", "Two colors"), 0),
                Param.ColorPick("bars.color", "Color", WHITE),
                Param.ColorPick("bars.color2", "Second color", SKY),
                Param.Num("bars.rounded", "Corner rounding", 0f, 100f, 100f, "%"),
                Param.Num("bars.opacity", "Opacity", 0.1f, 1f, 1f, "", 2),
            )
        ),
        Section(
            "Curve", listOf(
                Param.Choice("curve.mode", "Curve style", listOf("Line", "Filled", "Mirrored line", "Mirrored filled"), 0),
                Param.Num("curve.thick", "Line thickness", 0.2f, 20f, 3f, "% of box", 1),
                Param.Num("curve.smooth", "Smoothness", 0f, 100f, 30f, "%"),
            ),
            "bars.style", 1
        ),
        Section(
            "Custom image", listOf(
                Param.ImageSlot("bars.image", "Bar image (replaces the bars)"),
                Param.Choice("bars.imageMode", "Image behavior", listOf("Stretch", "Scale (keep ratio)", "Ride on top"), 1),
                Param.Num("bars.imageScale", "Image size", 0.2f, 3f, 1f, "×", 2),
            )
        ),
        response("bars", 35f, 220f, null),
    )

    /** Shown in the "Audio levels" card; stored with the background (keys starting "bg."). */
    val levels: List<Param> = listOf(
        Param.Num("bg.contrast", "Contrast (higher = quiet parts drop lower)", 1f, 4f, 2f, "", 2),
        Param.Choice(
            "bg.levelScale", "Level scaling (analyzed files)",
            listOf("Adaptive (every part fills the range)", "Whole song (quiet parts stay quiet)"), 0
        ),
        Param.Num("bg.timing", "Visual timing (+ = visuals earlier)", -300f, 300f, 0f, " ms"),
    )

    /** Shown in the "Audio source" card; stored with the background. */
    val playback: List<Param> = listOf(
        Param.Toggle("bg.loop", "Loop the song", false),
    )

    /** A Star is a glowing core that follows the audio, optionally with rays around it (that is a "Sun"). */
    private val star = listOf(
        Section(
            "Appearance", listOf(
                Param.ImageSlot("star.image", "Custom image (replaces the core)"),
                Param.ColorPick("star.color", "Color", WHITE),
                Param.Num("star.opacity", "Opacity", 0.1f, 1f, 1f, "", 2),
            )
        ),
        Section(
            "Size & position", listOf(
                Param.Num("star.minSize", "Minimum size", 0.5f, 60f, 2f, "%", 1),
                Param.Num("star.maxSize", "Maximum size", 1f, 100f, 14f, "%", 1),
                Param.Num("star.x", "Horizontal position", 0f, 100f, 50f, "%"),
                Param.Num("star.y", "Vertical position", 0f, 100f, 50f, "%"),
                Param.Num("star.rotation", "Core rotation", -180f, 180f, 0f, "°"),
                Param.Num("star.spin", "Core spin speed", -360f, 360f, 0f, "°/s"),
            )
        ),
        Section(
            "Glow & beat", listOf(
                Param.Num("star.glow", "Glow strength", 0f, 1f, 0.6f, "", 2),
                Param.Num("star.glowSize", "Glow size", 1f, 8f, 3f, "×", 1),
                Param.Num("star.beat", "Beat pulse", 0f, 1f, 0.5f, "", 2),
            )
        ),
        Section(
            "Rays (optional)", listOf(
                Param.Toggle("rays.on", "Show rays around this object", false),
            )
        ),
        Section(
            "Ray shape", listOf(
                Param.Num("rays.count", "Number of rays", 4f, 180f, 48f),
                Param.Choice(
                    "rays.map", "Frequency mapping",
                    listOf("Mirrored (bass top)", "Around (bass to treble)", "All by loudness"), 0
                ),
                Param.Choice("rays.style", "Ray style", listOf("Lines", "Tapered"), 0),
                Param.Num("rays.minLen", "Minimum length", 0f, 60f, 2f, "%", 1),
                Param.Num("rays.maxLen", "Maximum length", 1f, 80f, 30f, "%", 1),
                Param.Num("rays.thick", "Thickness", 0.1f, 8f, 0.5f, "%", 1),
                Param.ColorPick("rays.color", "Ray color", WHITE),
                Param.Num("rays.opacity", "Ray opacity", 0.1f, 1f, 0.9f, "", 2),
            ),
            "rays.on"
        ),
        Section(
            "Ray image", listOf(
                Param.ImageSlot("rays.image", "Ray image (replaces each ray)"),
                Param.Choice("rays.imageFit", "Image fit", listOf("Stretch to length", "Keep ratio"), 0),
                Param.Num("rays.imgWidth", "Image width", 1f, 40f, 6f, "%", 1),
            ),
            "rays.on"
        ),
        Section(
            "Ray motion", listOf(
                Param.Num("rays.rotation", "Rotation", -180f, 180f, 0f, "°"),
                Param.Num("rays.spin", "Spin speed", -360f, 360f, 6f, "°/s"),
                Param.Num("rays.spinBoost", "Extra spin when loud", 0f, 360f, 0f, "°/s"),
            ),
            "rays.on"
        ),
        response("star", 25f, 260f, "Core driven by"),
    )

    /**
     * Settings of ONE bar inside a Bars object. They are stored as "key#index" (e.g. "fb.color#3") and only
     * exist once changed, so every bar follows the group settings until it is customized.
     * fb.x / fb.y have no fixed default: an unmoved bar uses its automatic place (see [BarLayout]).
     */
    val perBarPosition: List<Param> = listOf(
        Param.Num("fb.x", "Horizontal position", -50f, 150f, 50f, "%", 1),
        Param.Num("fb.y", "Vertical position", -50f, 150f, 75f, "%", 1),
        Param.Num("fb.rot", "Rotation", -180f, 180f, 0f, "°"),
    )
    val perBar: List<Param> = listOf(
        Param.Num("fb.w", "Width", 0.1f, 5f, 1f, "×", 2),
        Param.Num("fb.len", "Length", 0.1f, 5f, 1f, "×", 2),
        Param.Choice(
            "fb.follow", "Follows",
            listOf("Automatic (by order)", "Chosen frequency", "Loudness", "Bass", "Mid", "High"), 0
        ),
        Param.Num("fb.freq", "Chosen frequency (0 = deepest bass, 100 = highest treble)", 0f, 100f, 50f, "%"),
        Param.Toggle("fb.ownColor", "Own color", false),
        Param.ColorPick("fb.color", "Bar color", WHITE),
        Param.ImageSlot("fb.image", "Own image (replaces the group image)"),
    )

    /**
     * An "App UI" object: a frame (usually the size of an app's toolbar or screen) holding any number of elements
     * (icons, shapes, text, pieces of a screenshot, own images). Each element has "el.*#index" settings.
     */
    private val ui = listOf(
        Section(
            "Frame (moves and scales the whole UI)", listOf(
                Param.Num("ui.x", "Horizontal position", -50f, 150f, 50f, "%", 1),
                Param.Num("ui.y", "Vertical position", -50f, 150f, 50f, "%", 1),
                Param.Num("ui.width", "Width", 5f, 300f, 100f, "% of screen", 1),
                Param.Num("ui.aspect", "Height", 1f, 300f, 50f, "% of width", 2),
                Param.Num("ui.rotation", "Rotation", -180f, 180f, 0f, "°"),
            )
        ),
        Section(
            "Reference screenshot", listOf(
                Param.ImageSlot("ui.ref", "Screenshot of the app"),
                Param.Choice("ui.refShow", "Show it", listOf("Hidden", "Faint (for lining up)", "As the base UI"), 2),
                Param.Num("ui.refOpacity", "Screenshot opacity", 0f, 1f, 1f, "", 2),
            )
        ),
        Section(
            "Frame background", listOf(
                Param.Toggle("ui.bgOn", "Fill the frame with a color", false),
                Param.ColorPick("ui.bgColor", "Fill color", 0xFFFCFCFC.toInt()),
                Param.Num("ui.bgCorner", "Corner rounding", 0f, 50f, 0f, "%"),
            )
        ),
        response("ui", 25f, 220f, null),
    )

    val elementKinds = listOf("Icon", "Circle", "Rounded box", "Line", "Text", "Piece of screenshot")

    /** Settings of ONE element of an App UI, stored as "el.key#index". Shown in the "single element" card. */
    val perElement: List<Param> = listOf(
        Param.Choice("el.kind", "Type", elementKinds, 0),
        Param.Choice("el.icon", "Icon", IconLib.names, 0),
        Param.TextInput("el.text", "Text", "Text"),
        Param.Toggle("el.bold", "Bold text", false),
        Param.Num("el.cropL", "Piece: left edge", 0f, 100f, 45f, "%", 1),
        Param.Num("el.cropT", "Piece: top edge", 0f, 100f, 20f, "%", 1),
        Param.Num("el.cropR", "Piece: right edge", 0f, 100f, 55f, "%", 1),
        Param.Num("el.cropB", "Piece: bottom edge", 0f, 100f, 80f, "%", 1),
        Param.Toggle("el.cover", "Cover the original under the piece", true),
        Param.ColorPick("el.coverColor", "Cover color", 0xFFFCFCFC.toInt()),
        Param.ImageSlot("el.image", "Own image (replaces the drawing)"),
        Param.ColorPick("el.color", "Color", 0xFF464646.toInt()),
        Param.Num("el.opacity", "Opacity", 0f, 1f, 1f, "", 2),
        Param.Num("el.stroke", "Icon line thickness", 2f, 20f, 8f, "%", 1),
        Param.Num("el.x", "Horizontal position", -50f, 150f, 50f, "% of frame", 1),
        Param.Num("el.y", "Vertical position", -50f, 150f, 50f, "% of frame", 1),
        Param.Num("el.size", "Size (width)", 0.1f, 100f, 3f, "% of frame width", 2),
        Param.Num("el.h", "Height (box, line, text)", 0.05f, 100f, 1.5f, "% of frame width", 2),
        Param.Num("el.corner", "Corner rounding (box)", 0f, 100f, 30f, "%"),
        Param.Num("el.rot", "Rotation", -180f, 180f, 0f, "°"),
        Param.Choice(
            "el.follow", "Reacts to",
            listOf("Nothing (still)", "Loudness", "Bass", "Mid", "High", "Chosen frequency"), 1
        ),
        Param.Num("el.freq", "Frequency (0 = bass, 100 = treble)", 0f, 100f, 50f, "%"),
        Param.Num("el.pulse", "Grow", 0f, 2f, 0.3f, "×", 2),
        Param.Num("el.bounce", "Jump up", 0f, 200f, 0f, "% of size"),
        Param.Num("el.wiggle", "Tilt", -90f, 90f, 0f, "°"),
        Param.Num("el.fade", "Fade when quiet", 0f, 1f, 0f, "", 2),
        Param.Num("el.beat", "Beat pulse", 0f, 1f, 0f, "", 2),
        Param.Num("el.glow", "Glow", 0f, 1f, 0f, "", 2),
        Param.ColorPick("el.glowColor", "Glow color", 0xFF4DA3FF.toInt()),
        Param.Toggle("el.activeOn", "Change color when loud", false),
        Param.ColorPick("el.activeColor", "Loud color", 0xFF4DA3FF.toInt()),
    )

    /** Auto-split options, shown in the App UI "Screenshot" tab. */
    val uiTools: List<Param> = listOf(
        Param.Num("ui.splitDetail", "Detail (finds fainter parts)", 0f, 100f, 50f),
        Param.Num("ui.splitJoin", "Join nearby parts", 0f, 100f, 20f),
    )

    /**
     * Positions that are set by dragging on screen (Edit mode) only. They are still saved and used,
     * but the panel shows no slider for them.
     */
    val handPlaced: Set<String> = setOf(
        "star.x", "star.y", "ui.x", "ui.y", "el.x", "el.y", "fb.x", "fb.y",
        "box.tlx", "box.tly", "box.trx", "box.try", "box.brx", "box.bry", "box.blx", "box.bly",
    )

    /** Starting values for an object made with the Trace tool: a Star whose core is the cut-out picture. */
    val cutoutPreset: Map<String, Float> = mapOf(
        "rays.on" to 0f,
        "star.minSize" to 30f,
        "star.maxSize" to 34f,
        "star.glow" to 0.25f,
        "star.beat" to 0.3f,
    )

    /** Settings kept but never shown as controls. */
    private val hidden: List<Param> = listOf(
        Param.Num("ui.count", "Number of elements", 0f, MAX_ELEMENTS.toFloat(), 0f),
    )

    val modes: Map<Mode, List<Section>> = mapOf(
        Mode.BARS to bars,
        Mode.STAR to star,
        Mode.UI to ui,
    )

    /** Starting values for "+ Sun": a Star with rays on and the old Sun look. */
    val sunPreset: Map<String, Float> = mapOf(
        "rays.on" to 1f,
        "star.minSize" to 10f,
        "star.maxSize" to 18f,
        "star.glow" to 0.8f,
        "star.glowSize" to 3.5f,
        "star.attack" to 40f,
        "star.release" to 300f,
    )

    val byKey: Map<String, Param> by lazy {
        ((global + modes.values.flatten()).flatMap { it.params } + perBarPosition + perBar + levels + playback + perElement + uiTools + hidden).associateBy { it.key }
    }

    /** "fb.color#3" -> the "fb.color" setting. */
    fun paramFor(key: String): Param? = byKey[key.substringBefore('#')]

    fun defaultNum(key: String): Float = when (val p = paramFor(key)) {
        is Param.Num -> p.default
        is Param.Toggle -> if (p.default) 1f else 0f
        is Param.Choice -> p.default.toFloat()
        else -> 0f
    }

    fun defaultColor(key: String): Int = (paramFor(key) as? Param.ColorPick)?.default ?: WHITE

    fun defaultText(key: String): String = (paramFor(key) as? Param.TextInput)?.default ?: ""
}

/** All values of ONE object (or of the background). Immutable: each change makes a new copy. */
data class Settings(
    val mode: Mode = Mode.STAR,
    val nums: Map<String, Float> = emptyMap(),
    val colors: Map<String, Int> = emptyMap(),
    val images: Map<String, String> = emptyMap(),
    val texts: Map<String, String> = emptyMap(),
) {
    fun num(key: String): Float = nums[key] ?: Registry.defaultNum(key)
    fun flag(key: String): Boolean = num(key) >= 0.5f
    fun choice(key: String): Int = num(key).toInt()
    fun color(key: String): Int = colors[key] ?: Registry.defaultColor(key)
    fun image(key: String): String? = images[key]
    fun text(key: String): String = texts[key] ?: Registry.defaultText(key)

    fun withNum(key: String, v: Float) = copy(nums = nums + (key to v))
    fun withColor(key: String, v: Int) = copy(colors = colors + (key to v))
    fun withText(key: String, v: String) = copy(texts = texts + (key to v))
    fun withImage(key: String, path: String?) =
        copy(images = if (path == null) images - key else images + (key to path))

    /** True once this exact key was changed by the user. */
    fun has(key: String): Boolean = nums.containsKey(key)

    fun withNums(values: Map<String, Float>) = copy(nums = nums + values)
    fun withoutNums(keys: Collection<String>) = copy(nums = nums - keys.toSet())

    /**
     * Renumbers indexed settings ("key#i"): [f] gives each index its new number, or null to drop it.
     * Used to delete, reorder and duplicate App UI elements.
     */
    fun remapIndices(f: (Int) -> Int?): Settings {
        fun <V> remap(m: Map<String, V>): Map<String, V> {
            val out = HashMap<String, V>()
            for ((k, v) in m) {
                val hash = k.indexOf('#')
                if (hash < 0) { out[k] = v; continue }
                val idx = k.substring(hash + 1).toIntOrNull() ?: continue
                val to = f(idx) ?: continue
                out[k.substring(0, hash) + "#" + to] = v
            }
            return out
        }
        return copy(nums = remap(nums), colors = remap(colors), images = remap(images), texts = remap(texts))
    }

    /** Copies every "key#[from]" setting to "key#[to]". */
    fun copyIndex(from: Int, to: Int): Settings {
        val sf = "#$from"
        fun <V> dup(m: Map<String, V>): Map<String, V> =
            m + m.filterKeys { it.endsWith(sf) }.mapKeys { it.key.removeSuffix(sf) + "#" + to }
        return copy(nums = dup(nums), colors = dup(colors), images = dup(images), texts = dup(texts))
    }

    /** Removes every per-bar setting of bar [index] (so it follows the group again). */
    fun withoutBar(index: Int): Settings {
        val suffix = "#$index"
        return copy(
            nums = nums.filterKeys { !it.endsWith(suffix) },
            colors = colors.filterKeys { !it.endsWith(suffix) },
            images = images.filterKeys { !it.endsWith(suffix) },
            texts = texts.filterKeys { !it.endsWith(suffix) },
        )
    }

    fun toJsonObject(): JSONObject {
        val o = JSONObject()
        o.put("mode", mode.name)
        val n = JSONObject()
        nums.forEach { (k, v) -> n.put(k, v.toDouble()) }
        o.put("nums", n)
        val c = JSONObject()
        colors.forEach { (k, v) -> c.put(k, v) }
        o.put("colors", c)
        val i = JSONObject()
        images.forEach { (k, v) -> i.put(k, v) }
        o.put("images", i)
        val t = JSONObject()
        texts.forEach { (k, v) -> t.put(k, v) }
        o.put("texts", t)
        return o
    }

    companion object {
        fun fromJsonObject(o: JSONObject): Settings {
            val mode = try {
                Mode.valueOf(o.optString("mode", "STAR"))
            } catch (e: IllegalArgumentException) {
                Mode.STAR
            }
            val nums = HashMap<String, Float>()
            o.optJSONObject("nums")?.let { j ->
                j.keys().forEach { k ->
                    if (Registry.paramFor(k) != null) nums[k] = j.optDouble(k).toFloat()
                }
            }
            val colors = HashMap<String, Int>()
            o.optJSONObject("colors")?.let { j ->
                j.keys().forEach { k ->
                    if (Registry.paramFor(k) != null) colors[k] = j.optInt(k)
                }
            }
            val images = HashMap<String, String>()
            o.optJSONObject("images")?.let { j ->
                j.keys().forEach { k ->
                    val path = j.optString(k, "")
                    if (Registry.paramFor(k) != null && path.isNotEmpty() && File(path).exists()) images[k] = path
                }
            }
            val texts = HashMap<String, String>()
            o.optJSONObject("texts")?.let { j ->
                j.keys().forEach { k ->
                    if (Registry.paramFor(k) != null) texts[k] = j.optString(k, "")
                }
            }
            return Settings(mode, nums, colors, images, texts)
        }
    }
}

/** Where bars sit and which frequency they follow. Shared by drawing, the settings panel and on-screen dragging. */
object BarLayout {
    /** Frequency position (0 = lowest, 1 = highest) of bar [j] of [n] for a frequency order choice. */
    fun freqPos(order: Int, j: Int, n: Int): Float = freqPosAt(order, (j + 0.5f) / n)

    /** Frequency position at [t] (0 = left end, 1 = right end) for a frequency order choice. */
    fun freqPosAt(order: Int, t: Float): Float {
        return when (order) {
            1 -> kotlin.math.abs(t * 2f - 1f)
            2 -> 1f - kotlin.math.abs(t * 2f - 1f)
            else -> t
        }
    }

    /** Automatic place of free bar [j] of [n], in % of the screen: an even row across the lower part. */
    fun autoX(j: Int, n: Int): Float = 5f + 90f * (j + 0.5f) / n
    fun autoY(): Float = 75f

    fun x(s: Settings, j: Int, n: Int): Float = s.nums[key("fb.x", j)] ?: autoX(j, n)
    fun y(s: Settings, j: Int): Float = s.nums[key("fb.y", j)] ?: autoY()

    private val keyCache = HashMap<String, Array<String>>()

    /** "fb.color", 3 -> "fb.color#3". Cached, because drawing asks for these keys every frame. */
    fun key(base: String, j: Int): String {
        val arr = keyCache.getOrPut(base) { Array(MAX_ELEMENTS) { "$base#$it" } }
        return if (j in arr.indices) arr[j] else "$base#$j"
    }

    fun count(s: Settings): Int = kotlin.math.round(s.num("bars.count")).toInt().coerceIn(1, AnalyzerConfig.BAR_COUNT)

    /** The four box corners in % of the screen: top-left, top-right, bottom-right, bottom-left. */
    val CORNER_KEYS = listOf("box.tl", "box.tr", "box.br", "box.bl")
}

/**
 * Moving a whole object on screen (shared by Edit mode dragging and group dragging).
 * Every object type keeps its position in different settings; this is the one place that knows them.
 */
object Placement {
    /** The values that move object [s] by ([px], [py]) % of the screen. Shapes are kept. */
    fun offset(s: Settings, px: Float, py: Float): Map<String, Float> {
        val out = HashMap<String, Float>()
        fun move(key: String, base: Float, d: Float) {
            val p = Registry.paramFor(key) as? Param.Num
            out[key] = if (p == null) base + d else (base + d).coerceIn(p.min, p.max)
        }
        when (s.mode) {
            Mode.STAR -> {
                move("star.x", s.num("star.x"), px)
                move("star.y", s.num("star.y"), py)
            }
            Mode.UI -> {
                move("ui.x", s.num("ui.x"), px)
                move("ui.y", s.num("ui.y"), py)
            }
            Mode.BARS -> if (s.choice("bars.layout") == 1) {
                val n = BarLayout.count(s)
                var ax = px
                var ay = py
                for (j in 0 until n) {
                    ax = (BarLayout.x(s, j, n) + ax).coerceIn(-50f, 150f) - BarLayout.x(s, j, n)
                    ay = (BarLayout.y(s, j) + ay).coerceIn(-50f, 150f) - BarLayout.y(s, j)
                }
                for (j in 0 until n) {
                    out[BarLayout.key("fb.x", j)] = BarLayout.x(s, j, n) + ax
                    out[BarLayout.key("fb.y", j)] = BarLayout.y(s, j) + ay
                }
            } else {
                // Shift the whole box, but only as far as every corner can go, so its shape is kept.
                var ax = px
                var ay = py
                for (k in BarLayout.CORNER_KEYS) {
                    ax = (s.num("${k}x") + ax).coerceIn(-50f, 150f) - s.num("${k}x")
                    ay = (s.num("${k}y") + ay).coerceIn(-50f, 150f) - s.num("${k}y")
                }
                for (k in BarLayout.CORNER_KEYS) {
                    out["${k}x"] = s.num("${k}x") + ax
                    out["${k}y"] = s.num("${k}y") + ay
                }
            }
        }
        return out
    }
}
