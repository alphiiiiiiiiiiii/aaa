package com.example.musicvisualizer.motion

import android.graphics.Canvas

/**
 * A motion graphics scene: a fixed-length piece drawn as a function of time.
 * [step] advances the few things that simulate (physics, beat-launched ripples and bursts) and is called in
 * order with small dt; [draw] paints the frame for time t. After a seek, call [reset] and step again from there.
 * The same scene draws the live preview and the exported video.
 */
interface MotionScene {
    val title: String
    val durationSec: Double
    /** Engines the viewer can switch on and off to feel what each one adds. */
    val toggles: MotionToggles
    fun reset()
    fun step(t: Double, dt: Float, audio: MotionAudio)
    fun draw(c: Canvas, w: Int, h: Int, t: Double, audio: MotionAudio, timer: EngineTimer?)
}

/** On/off switches for each engine in a scene (Motion lab chips). Plain vars: read every frame. */
class MotionToggles {
    var lightRays = true
    var particles = true
    var physics = true
    var waves = true
    var camera3d = true
    var chaos = true
    var text = true
    var glow = true
    var grade = true
    var film = true
}

/** Debug overlay > Per-engine time: how many milliseconds each engine took in the last frame (glossary names). */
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

/** Copies every switch from [o] (so an export uses the same engines the viewer had on). */
fun MotionToggles.copyFrom(o: MotionToggles) {
    lightRays = o.lightRays; particles = o.particles; physics = o.physics; waves = o.waves; camera3d = o.camera3d
    chaos = o.chaos; text = o.text; glow = o.glow; grade = o.grade; film = o.film
}
