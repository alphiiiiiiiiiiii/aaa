package com.example.musicvisualizer.motion

import kotlin.math.floor

/*
 * Random engine: seeded, repeatable randomness. The same seed always gives the same "random" result,
 * so particles and wiggles look identical on every play, seek and export.
 */
object Rnd {
    /** A repeatable 0..1 number for (seed, i). */
    fun f(seed: Int, i: Int): Float {
        var h = seed * 374761393 + i * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777215f
    }

    /** Repeatable number in a..b. */
    fun range(seed: Int, i: Int, a: Float, b: Float) = a + (b - a) * f(seed, i)

    /** Smooth 1D value noise, -1..1 (Random engine > Noise). */
    fun noise(x: Float, seed: Int = 0): Float {
        val i = floor(x).toInt()
        val fr = x - i
        val u = fr * fr * (3f - 2f * fr)
        return (f(seed, i) + (f(seed, i + 1) - f(seed, i)) * u) * 2f - 1f
    }

    /** Smooth 2D value noise, -1..1. */
    fun noise2(x: Float, y: Float, seed: Int = 0): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val fx = x - xi; val fy = y - yi
        val ux = fx * fx * (3f - 2f * fx); val uy = fy * fy * (3f - 2f * fy)
        fun c(a: Int, b: Int) = f(seed + b * 7919, a)
        val top = c(xi, yi) + (c(xi + 1, yi) - c(xi, yi)) * ux
        val bot = c(xi, yi + 1) + (c(xi + 1, yi + 1) - c(xi, yi + 1)) * ux
        return (top + (bot - top) * uy) * 2f - 1f
    }

    /**
     * Random engine > Wiggle: like After Effects wiggle(freq, amp). Smooth wandering of [amp] around 0,
     * changing direction about [freq] times per second. Two octaves so it doesn't look mechanical.
     */
    fun wiggle(t: Double, freq: Float, amp: Float, seed: Int): Float =
        amp * (0.7f * noise(t.toFloat() * freq, seed) + 0.3f * noise(t.toFloat() * freq * 2.3f, seed + 101))
}
