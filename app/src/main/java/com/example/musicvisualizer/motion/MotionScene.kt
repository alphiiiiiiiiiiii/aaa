package com.example.musicvisualizer.motion

import android.graphics.Canvas
import android.graphics.Color

/**
 * Stage: motion scenes are always laid out on a fixed 1920 x 1080 (16:9) canvas. The screen shows the whole stage
 * scaled to fit (with bars around it), so turning the tablet never moves anything, and export matches the preview.
 */
object Stage {
    const val W = 1920f
    const val H = 1080f

    /** Scales/centres [c] so stage coordinates fill a [w] x [h] view; clips to the stage. Call inside save/restore. */
    fun fit(c: Canvas, w: Int, h: Int) {
        val s = minOf(w / W, h / H)
        c.translate((w - W * s) / 2f, (h - H * s) / 2f)
        c.scale(s, s)
        c.clipRect(0f, 0f, W, H)
    }

    /** Where the stage lands in a [w] x [h] view: left, top, scale. */
    fun placement(w: Float, h: Float): Triple<Float, Float, Float> {
        val s = minOf(w / W, h / H)
        return Triple((w - W * s) / 2f, (h - H * s) / 2f, s)
    }
}

/**
 * A motion graphics scene: a fixed-length piece drawn as a function of time on the [Stage].
 * [step] advances the few things that simulate (physics, beat-launched ripples and bursts) in order;
 * [draw] paints the frame for time t in stage coordinates. After a seek, call [reset].
 * The same scene draws the live preview and the exported video.
 */
interface MotionScene {
    val title: String
    val durationSec: Double
    /** Where in its song the scene is meant to start (seconds), or null for "wherever the song is". */
    val songStartSec: Double?
    fun reset()
    fun step(t: Double, dt: Float, audio: MotionAudio)
    fun draw(c: Canvas, t: Double, audio: MotionAudio, timer: EngineTimer?)
}

/** Debug overlay > Per-engine time: how many milliseconds each object/engine took in the last frame. */
class EngineTimer {
    val ms = LinkedHashMap<String, Float>()

    fun clear() = ms.clear()

    inline fun <T> measure(name: String, block: () -> T): T {
        val t0 = System.nanoTime()
        val r = block()
        add(name, (System.nanoTime() - t0) / 1_000_000f)
        return r
    }

    fun add(name: String, v: Float) { ms[name] = (ms[name] ?: 0f) + v }
}

/** Runs [block], timing it under [name] when a timer is present. */
inline fun <T> EngineTimer?.time(name: String, block: () -> T): T = if (this == null) block() else measure(name, block)

/** What every clip gets while drawing one frame. */
class Frame {
    lateinit var c: Canvas
    var t = 0.0
    var audio = MotionAudio()
    val cam = Camera3D().apply { cx = Stage.W / 2; cy = Stage.H / 2 }
    /** Camera shake offset this frame (stage units). */
    var shakeX = 0f; var shakeY = 0f
    val W = Stage.W
    val H = Stage.H
}

/**
 * Clip: one object on the timeline (a sky, the sun, a lyric line, a rain shower...). It is visible from [start] to
 * [end] seconds, can be hidden or soloed in the timeline, and is built from the shared engines.
 * Clips are reusable pieces: different scenes use the same clip types with different timings and settings.
 */
abstract class Clip(val name: String, val engine: String, val start: Double, val end: Double) {
    var visible = true
    /** True if this clip casts shadows into the light rays (drawn black into the rays mask). */
    open val blocksLight = false
    /** Fade-in / fade-out length at the clip's edges (seconds). */
    open val fade = 0.6

    fun active(t: Double) = t >= start && t <= end
    fun alpha(t: Double) = presence(t, start, end, fade, fade)

    open fun reset() {}
    open fun step(t: Double, dt: Float, audio: MotionAudio) {}
    /** Called for every clip before any drawing (e.g. the camera sets itself up). */
    open fun prepare(f: Frame) {}
    abstract fun draw(f: Frame)
    /** Draws this clip's silhouette into the light-rays mask (any opaque colour = blocks light). */
    open fun drawMask(f: Frame, c: Canvas) {}
}

/**
 * ClipScene: a scene made of clips, drawn in list order (first = back). Supports hiding clips and "solo"
 * (show one clip alone) for the timeline. A [GradeClip] wraps everything before [FilmClip]s in a color grade.
 */
class ClipScene(
    override val title: String,
    override val durationSec: Double,
    override val songStartSec: Double?,
    val clips: List<Clip>,
) : MotionScene {
    var solo: Clip? = null
    private val frame = Frame()

    fun isShown(c: Clip): Boolean = c.visible && (solo == null || solo === c || c is CameraClip)

    override fun reset() = clips.forEach { it.reset() }

    override fun step(t: Double, dt: Float, audio: MotionAudio) {
        for (c in clips) if (isShown(c)) c.step(t, dt, audio)
    }

    override fun draw(c: Canvas, t: Double, audio: MotionAudio, timer: EngineTimer?) {
        val f = frame
        f.c = c; f.t = t; f.audio = audio
        f.shakeX = 0f; f.shakeY = 0f
        clips.forEach { if (isShown(it)) it.prepare(f) else if (it is CameraClip) it.rest(f) }

        if (solo != null) c.drawColor(Color.rgb(28, 28, 34))
        val grade = clips.firstOrNull { it is GradeClip && isShown(it) } as GradeClip?
        if (grade != null) grade.begin(f)
        c.save()
        c.translate(f.shakeX, f.shakeY)
        for (clip in clips) {
            if (clip is GradeClip || clip is FilmClip || !isShown(clip) || !clip.active(t)) continue
            timer.time(clip.name) { clip.draw(f) }
        }
        c.restore()
        if (grade != null) grade.endGrade(f)
        for (clip in clips) if (clip is FilmClip && isShown(clip) && clip.active(t)) timer.time(clip.name) { clip.draw(f) }
    }

    /** Draws every shown, active light-blocking clip as a silhouette (used by [LightRaysClip]). */
    fun drawBlockers(f: Frame, mask: Canvas) {
        for (clip in clips) if (clip.blocksLight && isShown(clip) && clip.active(f.t)) clip.drawMask(f, mask)
    }

    /** Copies hide/show choices from [o] by clip name (so an export matches what the viewer had on). */
    fun copyVisibility(o: ClipScene) {
        val m = o.clips.associate { it.name to it.visible }
        clips.forEach { c -> m[c.name]?.let { c.visible = it } }
        solo = o.solo?.let { s -> clips.firstOrNull { it.name == s.name } }
    }
}
