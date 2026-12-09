package com.example.musicvisualizer.editor

import com.example.musicvisualizer.AnalyzerConfig
import com.example.musicvisualizer.SongAnalysis
import kotlin.math.max

/**
 * Beat map: beats, tempo and section changes found in the Song analysis (bass onsets + autocorrelation for the
 * tempo, loudness jumps for sections). Times are in song seconds; the editor turns them into project frames.
 */
class BeatMap(val beats: DoubleArray, val bpm: Double, val sections: DoubleArray) {
    fun beatFrames(p: Project): IntArray = beats.map { ((it - p.songStartSec) * p.fps).toInt() }.filter { it in 0 until p.durationFrames }.toIntArray()
    fun sectionFrames(p: Project): IntArray = sections.map { ((it - p.songStartSec) * p.fps).toInt() }.filter { it in 0 until p.durationFrames }.toIntArray()

    companion object {
        fun from(a: SongAnalysis): BeatMap {
            val fps = SongAnalysis.FPS
            val n = a.frameCount
            val vals = FloatArray(a.valuesPerFrame)
            val bass = FloatArray(n); val loud = FloatArray(n)
            val bi = AnalyzerConfig.BAR_COUNT
            for (i in 0 until n) { a.valuesAt(i / fps.toDouble(), vals); bass[i] = vals[bi]; loud[i] = vals[bi + 3] }
            // Onset strength = rise in bass.
            val on = FloatArray(n)
            for (i in 1 until n) on[i] = max(0f, bass[i] - bass[i - 1])
            // Tempo by autocorrelation over 70..180 BPM.
            val span = minOf(n, fps * 60)
            var bestLag = fps / 2; var best = -1f
            for (lag in (fps * 60 / 180)..(fps * 60 / 70)) {
                var s = 0f
                for (i in lag until span) s += on[i] * on[i - lag]
                if (s > best) { best = s; bestLag = lag }
            }
            val period = bestLag.toDouble()
            // Phase: offset with the most onset energy on the grid.
            var bestPh = 0; var bestS = -1f
            for (ph in 0 until bestLag) {
                var s = 0f; var i = ph.toDouble()
                while (i < n) { s += on[i.toInt()]; i += period }
                if (s > bestS) { bestS = s; bestPh = ph }
            }
            val beats = ArrayList<Double>()
            var i = bestPh.toDouble()
            while (i < n) { beats.add(i / fps); i += period }
            // Sections: big changes in 2-second loudness averages.
            val win = fps * 2
            val secs = ArrayList<Double>()
            var k = win
            var lastSec = -10.0
            while (k + win < n) {
                var a1 = 0f; var a2 = 0f
                for (j in k - win until k) a1 += loud[j]
                for (j in k until k + win) a2 += loud[j]
                a1 /= win; a2 /= win
                val t = k / fps.toDouble()
                if (kotlin.math.abs(a2 - a1) > 0.18f && t - lastSec > 6.0) { secs.add(t); lastSec = t }
                k += fps / 4
            }
            return BeatMap(beats.toDoubleArray(), 60.0 * fps / period, secs.toDoubleArray())
        }
    }
}
