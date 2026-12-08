package com.example.musicvisualizer.motion

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/*
 * Time engine + Keyframe engine: every value is a function of time, so a frame can be drawn for any moment
 * (needed for seeking, scrubbing and export). Scenes ask "what is this value at t?" instead of nudging state.
 */

/** Easing curves (Keyframe engine > Easing). Input and output 0..1. */
object Ease {
    fun linear(x: Float) = x
    fun inOut(x: Float) = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
    fun out(x: Float) = 1f - (1f - x).pow(3)
    fun inn(x: Float) = x * x * x
    /** Overshoots a little and settles (a cheap "spring" look without simulation). */
    fun back(x: Float): Float { val c = 1.70158f; val y = x - 1f; return 1f + (c + 1f) * y * y * y + c * y * y }
    fun elastic(x: Float): Float =
        if (x <= 0f || x >= 1f) x else (2f.pow(-10f * x) * sin((x * 10f - 0.75f) * (2f * PI.toFloat() / 3f)) + 1f)
    fun sine(x: Float) = (-(cos(PI.toFloat() * x) - 1f) / 2f)
}

typealias Easing = (Float) -> Float

/** 0..1 progress of [t] through [start]..[end], clamped, then eased. */
fun progress(t: Double, start: Double, end: Double, ease: Easing = Ease::linear): Float {
    if (end <= start) return if (t >= end) 1f else 0f
    return ease(((t - start) / (end - start)).toFloat().coerceIn(0f, 1f))
}

/** Fades in over [fadeIn] after [start] and out over [fadeOut] before [end]: how "present" a scene part is. */
fun presence(t: Double, start: Double, end: Double, fadeIn: Double = 0.6, fadeOut: Double = 0.6): Float {
    if (t < start || t > end) return 0f
    return minOf(progress(t, start, start + fadeIn, Ease::sine), 1f - progress(t, end - fadeOut, end, Ease::sine))
}

fun lerp(a: Float, b: Float, x: Float) = a + (b - a) * x

/** Blends two ARGB colors. */
fun lerpColor(a: Int, b: Int, x: Float): Int {
    fun ch(c: Int, s: Int) = (c shr s) and 0xFF
    fun mix(s: Int) = (ch(a, s) + (ch(b, s) - ch(a, s)) * x).toInt().coerceIn(0, 255)
    return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
}

/** One keyframe: value at time, and the easing used to reach the NEXT key. */
data class Key(val t: Double, val v: Float, val ease: Easing = Ease::inOut)

/** Keyframe engine > Track: a value that moves through keyframes. Before the first / after the last key it holds. */
class Track(vararg keys: Key) {
    private val keys = keys.sortedBy { it.t }

    fun at(t: Double): Float {
        if (keys.isEmpty()) return 0f
        if (t <= keys.first().t) return keys.first().v
        if (t >= keys.last().t) return keys.last().v
        var i = 0
        while (keys[i + 1].t < t) i++
        val a = keys[i]; val b = keys[i + 1]
        return lerp(a.v, b.v, a.ease(((t - a.t) / (b.t - a.t)).toFloat()))
    }

    companion object {
        /** Short form: Track.of(0.0 to 0f, 2.0 to 1f) with one easing for all segments. */
        fun of(vararg pts: Pair<Double, Float>, ease: Easing = Ease::inOut) =
            Track(*pts.map { Key(it.first, it.second, ease) }.toTypedArray())
    }
}

/**
 * Keyframe engine > Morph scenes: an object described by a few numbers in scene A and scene B.
 * Matched objects (same index) animate from A to B; the shape itself morphs via [MorphShape].
 */
data class MorphState(val x: Float, val y: Float, val size: Float, val rot: Float, val round: Float, val color: Int, val alpha: Float = 1f) {
    fun to(b: MorphState, k: Float) = MorphState(
        lerp(x, b.x, k), lerp(y, b.y, k), lerp(size, b.size, k), lerp(rot, b.rot, k),
        lerp(round, b.round, k), lerpColor(color, b.color, k), lerp(alpha, b.alpha, k)
    )
}

/** Stagger: object [i] of [n] starts [spread] of the total time later than object i-1 (Wave engine > Stagger). */
fun stagger(t: Double, start: Double, dur: Double, i: Int, n: Int, spread: Double, ease: Easing = Ease::out): Float {
    val s = start + if (n <= 1) 0.0 else spread * i / (n - 1)
    return progress(t, s, s + dur, ease)
}
