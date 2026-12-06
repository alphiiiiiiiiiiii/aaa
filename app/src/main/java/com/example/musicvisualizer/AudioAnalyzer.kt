package com.example.musicvisualizer

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * All the tuning numbers live here so the look can be adjusted in one place.
 * These are first guesses; they will be tuned once tested on a real phone.
 */
object AnalyzerConfig {
    const val FFT_SIZE = 4096          // ~93 ms window at 44.1 kHz: good bass resolution
    const val BAR_COUNT = 96
    const val MIN_HZ = 35f
    const val MAX_HZ = 16000f
    const val TILT_DB_PER_OCTAVE = 3.5f // music has far less energy in highs; this evens it out
    const val DB_FLOOR = -65f
    const val DB_RANGE = 60f
    const val CONTRAST = 2.0f           // >1 makes quiet bars drop lower, loud ones stand out
    const val BAR_ATTACK_SEC = 0.035f   // rise fast on a hit...
    const val BAR_RELEASE_SEC = 0.22f   // ...fall slowly
    const val GAIN_DECAY_SEC = 4f       // auto-gain forgets old peaks over ~4 s
    const val LOUDNESS_WINDOW = 2048
}

/** Tracks a slowly decaying peak so quiet and loud songs both fill the visual range. */
private class AutoGain(private val minPeak: Float, private val decaySec: Float) {
    private var peak = minPeak
    fun update(value: Float, dt: Float): Float {
        peak = max(value, peak * exp(-dt / decaySec))
        peak = max(peak, minPeak)
        return peak
    }
}

private fun smooth(cur: Float, target: Float, dt: Float, attack: Float, release: Float): Float {
    val tau = if (target > cur) attack else release
    return cur + (target - cur) * (1f - exp(-dt / tau))
}

/**
 * Turns raw audio into visual-friendly values, all in 0..1:
 *  - [bars]: log-spaced frequency bars (FFT based)
 *  - [bass], [mid], [high]: energy in three frequency regions (FFT based)
 *  - [loudness]: overall level over time (RMS based, NOT frequency based)
 */
class AudioAnalyzer {
    private val size = AnalyzerConfig.FFT_SIZE
    private val half = size / 2
    private val barCount = AnalyzerConfig.BAR_COUNT

    val bars = FloatArray(barCount)
    var bass = 0f
        private set
    var mid = 0f
        private set
    var high = 0f
        private set
    var loudness = 0f
        private set

    /** Unsmoothed, auto-gained targets (0..1). Renderers apply their own smoothing to these. */
    val rawBars: FloatArray get() = barTarget
    var rawBass = 0f
        private set
    var rawMid = 0f
        private set
    var rawHigh = 0f
        private set
    var rawLoudness = 0f
        private set

    /**
     * Contrast for bass, mid, high and loudness: 1 = plain level, higher = quieter moments drop lower,
     * so the levels stop sitting near the top. Set every frame from the "Audio levels" settings.
     */
    var levelContrast = 2f

    /** Beat pulse: jumps towards 1 on a bass hit, then falls away quickly. */
    var beat = 0f
        private set
    private var bassAvg = 0f

    private val fft = Fft(size)
    private val window = FloatArray(size) { (0.5 - 0.5 * cos(2.0 * PI * it / (size - 1))).toFloat() }
    private val samples = FloatArray(size)
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val mag = FloatArray(half + 1)

    private val barLoBin = FloatArray(barCount)
    private val barHiBin = FloatArray(barCount)
    private val barTilt = FloatArray(barCount)
    private val barLevel = FloatArray(barCount)
    private val barTarget = FloatArray(barCount)
    private var bassA = 1; private var bassB = 1
    private var midA = 1; private var midB = 1
    private var highA = 1; private var highB = 1
    private var configuredRate = 0

    private val barGain = AutoGain(0.35f, AnalyzerConfig.GAIN_DECAY_SEC)
    private val bassGain = AutoGain(0.30f, AnalyzerConfig.GAIN_DECAY_SEC)
    private val midGain = AutoGain(0.30f, AnalyzerConfig.GAIN_DECAY_SEC)
    private val highGain = AutoGain(0.30f, AnalyzerConfig.GAIN_DECAY_SEC)
    private val loudGain = AutoGain(0.30f, AnalyzerConfig.GAIN_DECAY_SEC * 2)

    private fun configure(sampleRate: Int) {
        configuredRate = sampleRate
        val binHz = sampleRate.toFloat() / size
        val maxHz = min(AnalyzerConfig.MAX_HZ, sampleRate * 0.45f)
        val ratio = maxHz / AnalyzerConfig.MIN_HZ
        for (i in 0 until barCount) {
            val lo = AnalyzerConfig.MIN_HZ * ratio.pow(i / barCount.toFloat())
            val hi = AnalyzerConfig.MIN_HZ * ratio.pow((i + 1) / barCount.toFloat())
            barLoBin[i] = lo / binHz
            barHiBin[i] = hi / binHz
            val center = sqrt(lo * hi)
            barTilt[i] = AnalyzerConfig.TILT_DB_PER_OCTAVE * log2(max(center, 100f) / 100f)
        }
        bassA = max(1, ceil(20f / binHz).toInt())
        bassB = max(bassA, floor(250f / binHz).toInt())
        midA = bassB + 1
        midB = max(midA, floor(4000f / binHz).toInt())
        highA = midB + 1
        highB = max(highA, min(half, floor(maxHz / binHz).toInt()))
    }

    private fun bandLevel(a: Int, b: Int): Float {
        var s = 0f
        for (k in a..b) s += mag[k] * mag[k]
        val db = 20f * log10(sqrt(s) + 1e-7f)
        return ((db + 55f) / 50f).coerceIn(0f, 1f)
    }

    // Levels measured for the current frame, before auto-gain (all 0..1). Filled by [measure] or from a song analysis.
    private var levBass = 0f
    private var levMid = 0f
    private var levHigh = 0f
    private var levLoud = 0f

    /** Number of values [measureInto] writes for one frame: every bar, then bass, mid, high, loudness. */
    val frameValues: Int get() = barCount + 4

    /**
     * When set, levels are divided by these fixed song-wide peaks (bars, bass, mid, high, loudness) instead of the
     * adaptive auto-gain. Used for "Whole song" level scaling of an analyzed file.
     */
    var fixedPeaks: FloatArray? = null

    /** Call once per drawn frame with live audio. [dt] is seconds since the previous call. */
    fun update(feed: AudioFeed, dt: Float) {
        val playing = measure(feed)
        process(playing, dt)
    }

    /**
     * Call once per drawn frame with values from a song analysis ([frame] as written by [measureInto]).
     * [playing] false makes everything fall back to rest, just like silence.
     */
    fun updateFromFrame(frame: FloatArray, playing: Boolean, dt: Float) {
        if (playing) {
            for (i in 0 until barCount) barLevel[i] = frame[i]
            levBass = frame[barCount]
            levMid = frame[barCount + 1]
            levHigh = frame[barCount + 2]
            levLoud = frame[barCount + 3]
        }
        process(playing, dt)
    }

    /** Measures one window of [feed] and copies the un-gained levels into [dest] (for song analysis). */
    fun measureInto(feed: AudioFeed, dest: FloatArray): Boolean {
        val ok = measure(feed)
        for (i in 0 until barCount) dest[i] = if (ok) barLevel[i] else 0f
        dest[barCount] = if (ok) levBass else 0f
        dest[barCount + 1] = if (ok) levMid else 0f
        dest[barCount + 2] = if (ok) levHigh else 0f
        dest[barCount + 3] = if (ok) levLoud else 0f
        return ok
    }

    /** FFT + levels of the newest window. Returns false when nothing is playing. */
    private fun measure(feed: AudioFeed): Boolean {
        val rate = feed.sampleRate
        if (rate > 0 && rate != configuredRate) configure(rate)
        val playing = feed.readWindow(samples) // fills zeros when not playing
        if (!playing || configuredRate <= 0) return false

        // --- Loudness: RMS of the most recent samples (time domain) ---
        val n = AnalyzerConfig.LOUDNESS_WINDOW
        var sum = 0f
        for (i in size - n until size) sum += samples[i] * samples[i]
        val rmsDb = 20f * log10(sqrt(sum / n) + 1e-7f)
        levLoud = ((rmsDb + 50f) / 45f).coerceIn(0f, 1f)

        // --- Spectrum: Hann window + FFT, scaled so a full-scale sine reads 1.0 ---
        for (i in 0 until size) {
            re[i] = samples[i] * window[i]
            im[i] = 0f
        }
        fft.transform(re, im)
        val norm = 4f / size
        for (k in 0..half) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k]) * norm

        // --- Log-spaced bars ---
        for (i in 0 until barCount) {
            val lo = barLoBin[i]
            val hi = barHiBin[i]
            val m: Float
            if (hi - lo < 1.5f) {
                // Band narrower than one FFT bin: interpolate at its centre.
                val c = (lo + hi) / 2f
                val k = c.toInt().coerceIn(0, half - 1)
                val f = c - k
                m = mag[k] * (1f - f) + mag[k + 1] * f
            } else {
                val a = max(1, ceil(lo).toInt())
                val b = min(half, floor(hi).toInt())
                var s = 0f
                var cnt = 0
                for (k in a..b) { s += mag[k] * mag[k]; cnt++ }
                m = if (cnt > 0) sqrt(s / cnt) else 0f
            }
            val db = 20f * log10(m + 1e-7f) + barTilt[i]
            barLevel[i] = ((db - AnalyzerConfig.DB_FLOOR) / AnalyzerConfig.DB_RANGE).coerceIn(0f, 1f)
        }

        // --- Three broad regions ---
        levBass = bandLevel(bassA, bassB)
        levMid = bandLevel(midA, midB)
        levHigh = bandLevel(highA, highB)
        return true
    }

    /** Auto-gain (or fixed song peaks), contrast, smoothing and beat detection for the current levels. */
    private fun process(playing: Boolean, dt: Float) {
        var tBass = 0f
        var tMid = 0f
        var tHigh = 0f
        var tLoud = 0f
        var bassForBeat = 0f
        barTarget.fill(0f)

        if (playing) {
            val fixed = fixedPeaks
            var frameMax = 0f
            for (i in 0 until barCount) if (barLevel[i] > frameMax) frameMax = barLevel[i]
            val peak = if (fixed != null) max(fixed[0], 0.05f) else barGain.update(frameMax, dt)
            for (i in 0 until barCount) {
                barTarget[i] = (barLevel[i] / peak).coerceIn(0f, 1f).pow(AnalyzerConfig.CONTRAST)
            }
            tBass = (levBass / (if (fixed != null) max(fixed[1], 0.05f) else bassGain.update(levBass, dt))).coerceIn(0f, 1f)
            tMid = (levMid / (if (fixed != null) max(fixed[2], 0.05f) else midGain.update(levMid, dt))).coerceIn(0f, 1f)
            tHigh = (levHigh / (if (fixed != null) max(fixed[3], 0.05f) else highGain.update(levHigh, dt))).coerceIn(0f, 1f)
            tLoud = (levLoud / (if (fixed != null) max(fixed[4], 0.05f) else loudGain.update(levLoud, dt))).coerceIn(0f, 1f)

            // Beat detection keeps using the plain bass level, so the contrast slider doesn't change it.
            bassForBeat = tBass
            val c = levelContrast.coerceIn(0.5f, 6f)
            tBass = tBass.pow(c)
            tMid = tMid.pow(c)
            tHigh = tHigh.pow(c)
            tLoud = tLoud.pow(c)
        }

        // --- Smoothing: fast attack, slow release, independent of frame rate ---
        val atk = AnalyzerConfig.BAR_ATTACK_SEC
        val rel = AnalyzerConfig.BAR_RELEASE_SEC
        for (i in 0 until barCount) bars[i] = smooth(bars[i], barTarget[i], dt, atk, rel)
        bass = smooth(bass, tBass, dt, 0.04f, 0.25f)
        mid = smooth(mid, tMid, dt, 0.04f, 0.25f)
        high = smooth(high, tHigh, dt, 0.03f, 0.20f)
        loudness = smooth(loudness, tLoud, dt, 0.06f, 0.30f)

        rawBass = tBass
        rawMid = tMid
        rawHigh = tHigh
        rawLoudness = tLoud

        // Beat: how far the bass jumps above its own recent average.
        val kick = max(0f, bassForBeat - bassAvg - 0.06f) * 3.5f
        bassAvg += (bassForBeat - bassAvg) * (1f - exp(-dt / 0.35f))
        beat = max(beat * exp(-dt / 0.14f), min(1f, kick))
    }
}
