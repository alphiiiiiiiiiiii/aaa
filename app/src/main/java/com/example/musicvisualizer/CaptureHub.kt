package com.example.musicvisualizer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.max

/**
 * Records the audio that OTHER apps are playing (Android's AudioPlaybackCapture, Android 10+).
 * Apps can opt out, and protected (DRM) content is blocked: in those cases Android delivers
 * silence, which [silentMs] lets the UI notice and report.
 */
object CaptureHub : AudioFeed {
    private const val RATE = 44100
    private const val HISTORY_SIZE = 1 shl 16
    private const val HISTORY_MASK = (HISTORY_SIZE - 1).toLong()

    private val history = FloatArray(HISTORY_SIZE)

    @Volatile private var framesWritten = 0L
    @Volatile private var running = false
    @Volatile private var lastSoundNs = 0L
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @Volatile var isCapturing = false
        private set
    @Volatile var error: String? = null
        private set

    /** Called (from the capture thread) if capture ends by itself, so the service can shut down. */
    @Volatile var onEnded: (() -> Unit)? = null

    override val sampleRate: Int get() = if (isCapturing) RATE else 0

    fun fail(message: String) {
        error = message
    }

    /** Milliseconds since any sound was last heard (0 when not capturing). */
    fun silentMs(): Long =
        if (!isCapturing) 0L else (System.nanoTime() - lastSoundNs) / 1_000_000L

    fun start(context: Context, projection: MediaProjection) {
        stop()
        error = null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            error = "Audio permission is needed to capture other apps."
            return
        }
        try {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(max(minBuf * 2, RATE)) // ~0.25 s
                .setAudioPlaybackCaptureConfig(config)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                error = "Android could not start audio capture on this device."
                return
            }
            history.fill(0f)
            framesWritten = 0L
            lastSoundNs = System.nanoTime()
            record = rec
            running = true
            rec.startRecording()
            isCapturing = true
            thread = Thread({ readLoop(rec) }, "CaptureHub-read").also { it.start() }
        } catch (e: Exception) {
            error = "Capture failed: ${e.message ?: e.javaClass.simpleName}"
            stop()
        }
    }

    fun stop() {
        running = false
        isCapturing = false
        thread?.join(500)
        thread = null
        try { record?.stop() } catch (e: Exception) { }
        try { record?.release() } catch (e: Exception) { }
        record = null
    }

    private fun readLoop(rec: AudioRecord) {
        val buf = ShortArray(2048)
        while (running) {
            val n = rec.read(buf, 0, buf.size)
            if (n < 0) {
                if (running) error = "Audio capture stopped unexpectedly."
                break
            }
            if (n == 0) continue
            val frames = n / 2
            val base = framesWritten
            var peak = 0
            for (f in 0 until frames) {
                val l = buf[2 * f]
                val r = buf[2 * f + 1]
                history[((base + f) and HISTORY_MASK).toInt()] = (l + r) / 65536f
                peak = max(peak, max(abs(l.toInt()), abs(r.toInt())))
            }
            framesWritten = base + frames
            if (peak > 100) lastSoundNs = System.nanoTime()
        }
        if (running) {
            isCapturing = false
            onEnded?.invoke()
        }
    }

    override fun readWindow(dest: FloatArray): Boolean {
        if (!isCapturing) {
            dest.fill(0f)
            return false
        }
        val head = framesWritten
        val start = head - dest.size
        for (i in dest.indices) {
            val idx = start + i
            dest[i] = if (idx < 0) 0f else history[(idx and HISTORY_MASK).toInt()]
        }
        return true
    }
}
