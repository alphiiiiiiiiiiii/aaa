package com.example.musicvisualizer.motion

import com.example.musicvisualizer.AnalyzerConfig
import com.example.musicvisualizer.AudioAnalyzer
import com.example.musicvisualizer.SongAnalysis
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

/**
 * The music as the motion engines see it at one moment: smoothed levels (0..1), a beat pulse and the bars.
 * Filled from the shared Audio engine (AudioAnalyzer), so motion scenes react exactly like the visualizer does.
 */
class MotionAudio {
    var bass = 0f
    var mid = 0f
    var high = 0f
    var loud = 0f
    var beat = 0f
    /** True only on the frame a new beat starts (used to launch ripples and bursts). */
    var beatHit = false
    val bars = FloatArray(AnalyzerConfig.BAR_COUNT)

    private var lastBeat = 0f

    /** Copies the current levels of [a] (Audio engine > Process output). */
    fun copyFrom(a: AudioAnalyzer) {
        bass = a.bass; mid = a.mid; high = a.high; loud = a.loudness
        a.bars.copyInto(bars)
        putBeat(a.beat)
    }

    private fun putBeat(b: Float) {
        beatHit = b > 0.6f && lastBeat <= 0.6f
        lastBeat = b
        beat = b
    }

    /** A made-up 120 BPM song (kick on every beat, hats on eighths) so motion scenes work with no music loaded. */
    fun synthetic(t: Double) {
        val beatLen = 0.5
        val ph = (t / beatLen - floor(t / beatLen)).toFloat()
        val kick = exp(-ph * 9f)
        val half = ((t / (beatLen / 2)) - floor(t / (beatLen / 2))).toFloat()
        val hat = exp(-half * 14f)
        val bar = floor(t / 2.0).toInt()
        val swell = 0.5f + 0.5f * kotlin.math.sin(t.toFloat() * 0.6f)
        bass = (0.25f + 0.75f * kick).coerceIn(0f, 1f)
        mid = (0.35f + 0.35f * swell + 0.15f * ((bar % 3) / 2f)).coerceIn(0f, 1f)
        high = (0.2f + 0.6f * hat * swell).coerceIn(0f, 1f)
        loud = (0.4f + 0.3f * kick + 0.2f * swell).coerceIn(0f, 1f)
        for (i in bars.indices) {
            val f = i / bars.size.toFloat()
            val v = (1f - f).pow(1.5f) * bass * 0.9f + mid * 0.5f * exp(-((f - 0.45f) * 4f).pow(2)) + high * 0.4f * f
            bars[i] = v.coerceIn(0f, 1f)
        }
        putBeat(max(0f, kick))
    }

    /**
     * Deterministic audio for offline rendering (Export engine): reads the Song analysis frame for [timeSec] into a
     * private Audio engine instance, so the exported video reacts the same way the live preview does.
     */
    class Offline(private val analysis: SongAnalysis?, private val startSec: Double) {
        private val analyzer = AudioAnalyzer()
        private val frame = FloatArray(analyzer.frameValues)

        init { analyzer.fixedPeaks = analysis?.peaks }

        fun fill(out: MotionAudio, sceneTime: Double, dt: Float) {
            val a = analysis
            if (a == null) { out.synthetic(sceneTime); return }
            a.valuesAt(startSec + sceneTime, frame)
            analyzer.updateFromFrame(frame, true, dt)
            out.copyFrom(analyzer)
        }
    }
}
