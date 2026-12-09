package com.example.musicvisualizer.editor

import com.example.musicvisualizer.motion.Ease
import com.example.musicvisualizer.motion.lerp
import org.json.JSONArray
import org.json.JSONObject

/*
 * Editor data: a Project is a list of Layers; every number on a layer is an AnimProp that is either a plain value
 * or a set of keyframes on FRAMES (the project's frame rate). Everything here is plain data + JSON, so projects
 * save/load, undo is a JSON snapshot, and export renders the same thing the editor shows.
 */

/** Easing choices for keyframes (index stored in files: never reorder, only append). */
enum class KeyEase(val label: String, val f: (Float) -> Float) {
    LINEAR("Linear", Ease::linear), SMOOTH("Smooth", Ease::inOut), IN("Ease in", Ease::inn), OUT("Ease out", Ease::out),
    BACK("Overshoot", Ease::back), ELASTIC("Elastic", Ease::elastic), HOLD("Hold", { 0f }), SINE("Sine", Ease::sine);
}

data class Keyframe(val frame: Int, val value: Float, val ease: KeyEase = KeyEase.SMOOTH)

/** A number that can be animated with keyframes (Keyframe engine > Track, on frames). */
class AnimProp(var value: Float) {
    val keys = ArrayList<Keyframe>()
    val animated get() = keys.isNotEmpty()

    /** Value at a (possibly fractional) frame. */
    fun at(frame: Double): Float {
        if (keys.isEmpty()) return value
        if (frame <= keys.first().frame) return keys.first().value
        if (frame >= keys.last().frame) return keys.last().value
        var i = 0
        while (keys[i + 1].frame < frame) i++
        val a = keys[i]; val b = keys[i + 1]
        val k = ((frame - a.frame) / (b.frame - a.frame)).toFloat()
        return lerp(a.value, b.value, a.ease.f(k))
    }

    fun keyAt(frame: Int) = keys.firstOrNull { it.frame == frame }

    /** Sets the value at [frame]: updates/creates a key when animated, else changes the plain value. */
    fun set(frame: Int, v: Float) {
        if (!animated) { value = v; return }
        val i = keys.indexOfFirst { it.frame == frame }
        if (i >= 0) keys[i] = keys[i].copy(value = v) else { keys.add(Keyframe(frame, v)); keys.sortBy { it.frame } }
    }

    fun toggleKey(frame: Int, current: Float) {
        val i = keys.indexOfFirst { it.frame == frame }
        if (i >= 0) { keys.removeAt(i); if (keys.isEmpty()) value = current }
        else { keys.add(Keyframe(frame, current)); keys.sortBy { it.frame } }
    }

    fun copy(): AnimProp = AnimProp(value).also { it.keys.addAll(keys) }

    fun toJson(): Any = if (keys.isEmpty()) value.toDouble() else JSONObject().apply {
        put("v", value.toDouble())
        put("k", JSONArray().apply { keys.forEach { put(JSONArray().put(it.frame).put(it.value.toDouble()).put(it.ease.ordinal)) } })
    }

    companion object {
        fun fromJson(o: Any?, def: Float): AnimProp = when (o) {
            is Number -> AnimProp(o.toFloat())
            is JSONObject -> AnimProp(o.optDouble("v", def.toDouble()).toFloat()).also { p ->
                val arr = o.optJSONArray("k") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val k = arr.getJSONArray(i)
                    p.keys.add(Keyframe(k.getInt(0), k.getDouble(1).toFloat(), KeyEase.entries.getOrElse(k.optInt(2, 1)) { KeyEase.SMOOTH }))
                }
                p.keys.sortBy { it.frame }
            }
            else -> AnimProp(def)
        }
    }
}

/** What a layer is. Stored by name in files. */
enum class LayerType(val label: String) {
    SHAPE("Shape"), TEXT("Text"), GROUP("Group (null)"), GENERATOR("Generator"), IMAGE("Image"), VIDEO("Video"),
    SEQUENCE("Frame sequence"), DRAWING("Drawing"), LYRICS("Lyrics"), CUTS("Cut list"), ADJUST("Adjustment");
}

/** Music reaction: opt-in per layer (amount 0 = ignores the music, the default). */
enum class MusicSource(val label: String) { BEAT("Kick/beat"), BASS("Bass"), MID("Mids"), HIGH("Highs"), LOUD("Loudness") }
enum class MusicTarget(val label: String) { SCALE("Size"), OPACITY("Opacity"), Y("Jump up"), ROTATION("Spin"), GLOW("Glow"), X("Shake") }

/** One effect on a layer (Phase 4 adds more kinds). [amount] is animatable. */
class LayerEffect(val kind: String, val amount: AnimProp, val color: Int = 0)

class Layer(var id: Int, var type: LayerType, var name: String) {
    var startFrame = 0
    var endFrame = 300
    var visible = true
    var locked = false
    var parent: Int = 0 // 0 = none
    /** Animatable numbers by key: x, y, scale, rotation, opacity, w, h, corner, stroke, size, tracking, … */
    val props = LinkedHashMap<String, AnimProp>()
    /** Plain settings by key: text, shape kind, font, file paths, generator kind, … */
    val str = LinkedHashMap<String, String>()
    var color = 0xFFFFFFFF.toInt()
    var color2 = 0xFFE61E2D.toInt()
    var musicAmount = 0f
    var musicSource = MusicSource.BEAT
    var musicTarget = MusicTarget.SCALE
    var blocksLight = false
    val effects = ArrayList<LayerEffect>()

    fun p(key: String, def: Float = 0f): AnimProp = props.getOrPut(key) { AnimProp(def) }
    fun s(key: String, def: String = ""): String = str[key] ?: def

    fun active(frame: Double) = frame >= startFrame && frame < endFrame

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("type", type.name); put("name", name)
        put("start", startFrame); put("end", endFrame); put("visible", visible); put("locked", locked); put("parent", parent)
        put("color", color); put("color2", color2)
        put("mAmt", musicAmount.toDouble()); put("mSrc", musicSource.name); put("mTgt", musicTarget.name)
        put("blocks", blocksLight)
        put("props", JSONObject().apply { props.forEach { (k, v) -> put(k, v.toJson()) } })
        put("str", JSONObject().apply { str.forEach { (k, v) -> put(k, v) } })
        put("fx", JSONArray().apply { effects.forEach { e -> put(JSONObject().put("k", e.kind).put("a", e.amount.toJson()).put("c", e.color)) } })
    }

    fun copy(newId: Int): Layer = fromJson(toJson()).also { it.id = newId; it.name = "$name copy" }

    companion object {
        fun fromJson(o: JSONObject): Layer {
            val l = Layer(o.getInt("id"), LayerType.entries.firstOrNull { it.name == o.optString("type") } ?: LayerType.SHAPE, o.optString("name", "Layer"))
            l.startFrame = o.optInt("start", 0); l.endFrame = o.optInt("end", 300)
            l.visible = o.optBoolean("visible", true); l.locked = o.optBoolean("locked", false); l.parent = o.optInt("parent", 0)
            l.color = o.optInt("color", l.color); l.color2 = o.optInt("color2", l.color2)
            l.musicAmount = o.optDouble("mAmt", 0.0).toFloat()
            l.musicSource = MusicSource.entries.firstOrNull { it.name == o.optString("mSrc") } ?: MusicSource.BEAT
            l.musicTarget = MusicTarget.entries.firstOrNull { it.name == o.optString("mTgt") } ?: MusicTarget.SCALE
            l.blocksLight = o.optBoolean("blocks", false)
            o.optJSONObject("props")?.let { pr -> pr.keys().forEach { k -> l.props[k] = AnimProp.fromJson(pr.get(k), 0f) } }
            o.optJSONObject("str")?.let { sr -> sr.keys().forEach { k -> l.str[k] = sr.getString(k) } }
            o.optJSONArray("fx")?.let { arr ->
                for (i in 0 until arr.length()) { val e = arr.getJSONObject(i); l.effects.add(LayerEffect(e.getString("k"), AnimProp.fromJson(e.opt("a"), 1f), e.optInt("c", 0))) }
            }
            return l
        }
    }
}

/** A timed lyric word (frame-exact). */
data class LyricWord(val text: String, val frame: Int, val line: Int)

class Project(var name: String) {
    var fps = 30
    var width = 1920
    var height = 1080
    var durationFrames = 60 * 30
    var songUri: String? = null
    var songName: String? = null
    /** Where in the song frame 0 is (seconds). */
    var songStartSec = 0.0
    var background = 0xFF0A1646.toInt()
    val layers = ArrayList<Layer>()
    var nextId = 1
    /** Lyrics: raw text and the synced words. */
    var lyricsText = ""
    val lyricWords = ArrayList<LyricWord>()
    /** User markers (frames) on the timeline. */
    val markers = ArrayList<Int>()
    /** Animatable project-wide values (e.g. depth of field: "focus", "dof"), same keyframes as layer props. */
    val props = LinkedHashMap<String, AnimProp>()
    fun p(key: String, def: Float = 0f): AnimProp = props.getOrPut(key) { AnimProp(def) }

    val durationSec get() = durationFrames / fps.toDouble()
    fun layer(id: Int) = layers.firstOrNull { it.id == id }
    fun newId() = nextId++

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name); put("fps", fps); put("w", width); put("h", height); put("dur", durationFrames)
        put("song", songUri ?: ""); put("songName", songName ?: ""); put("songStart", songStartSec); put("bg", background)
        put("nextId", nextId); put("lyrics", lyricsText)
        put("words", JSONArray().apply { lyricWords.forEach { put(JSONArray().put(it.text).put(it.frame).put(it.line)) } })
        put("markers", JSONArray().apply { markers.forEach { put(it) } })
        put("props", JSONObject().apply { props.forEach { (k, v) -> put(k, v.toJson()) } })
        put("layers", JSONArray().apply { layers.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): Project = Project(o.optString("name", "Untitled")).apply {
            fps = o.optInt("fps", 30); width = o.optInt("w", 1920); height = o.optInt("h", 1080); durationFrames = o.optInt("dur", 1800)
            songUri = o.optString("song").ifEmpty { null }; songName = o.optString("songName").ifEmpty { null }
            songStartSec = o.optDouble("songStart", 0.0); background = o.optInt("bg", background)
            nextId = o.optInt("nextId", 1); lyricsText = o.optString("lyrics", "")
            o.optJSONArray("words")?.let { a -> for (i in 0 until a.length()) { val w = a.getJSONArray(i); lyricWords.add(LyricWord(w.getString(0), w.getInt(1), w.optInt(2))) } }
            o.optJSONArray("markers")?.let { a -> for (i in 0 until a.length()) markers.add(a.getInt(i)) }
            o.optJSONObject("props")?.let { pr -> pr.keys().forEach { k -> props[k] = AnimProp.fromJson(pr.get(k), 0f) } }
            o.optJSONArray("layers")?.let { a -> for (i in 0 until a.length()) layers.add(Layer.fromJson(a.getJSONObject(i))) }
            nextId = maxOf(nextId, (layers.maxOfOrNull { it.id } ?: 0) + 1)
        }
    }
}
