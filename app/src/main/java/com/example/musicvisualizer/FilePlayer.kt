package com.example.musicvisualizer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes an audio file (MP3, AAC, FLAC, OGG, WAV...) with MediaCodec and plays it through AudioTrack.
 *
 * While decoding, a mono copy of the audio is kept in a ring buffer. The analyzer reads the window
 * of samples that ends exactly at the AudioTrack's playback head, so the visuals match what you
 * are hearing instead of what has merely been decoded.
 */
class FilePlayer(private val context: Context) : AudioFeed {

    private class Run {
        @Volatile var stop = false
    }

    companion object {
        private const val HISTORY_SIZE = 1 shl 18 // ~6 s at 44.1 kHz
        private const val HISTORY_MASK = (HISTORY_SIZE - 1).toLong()
    }

    private val history = FloatArray(HISTORY_SIZE)

    @Volatile private var framesWritten = 0L
    @Volatile private var track: AudioTrack? = null
    @Volatile private var thread: Thread? = null
    @Volatile private var run: Run? = null
    @Volatile private var wantPlay = false
    @Volatile private var finished = false

    @Volatile private var currentRate = 0
    override val sampleRate: Int get() = currentRate
    @Volatile var durationMs = 0L
        private set
    @Volatile var error: String? = null
        private set

    val isPlaying: Boolean get() = wantPlay && !finished
    val isFinished: Boolean get() = finished

    /** Song time (in microseconds) of the first sample given to the current AudioTrack; set after a seek. */
    @Volatile private var baseUs = 0L

    /** Exact song time that is being heard right now, in seconds. */
    val positionSec: Double
        get() {
            if (finished) return durationMs / 1000.0
            val t = track ?: return baseUs / 1_000_000.0
            val rate = sampleRate
            if (rate <= 0) return baseUs / 1_000_000.0
            return try {
                baseUs / 1_000_000.0 + playedFrames(t).toDouble() / rate
            } catch (e: IllegalStateException) {
                baseUs / 1_000_000.0
            }
        }

    val positionMs: Long get() = (positionSec * 1000.0).toLong()

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
        }
        .build()

    /**
     * Starts decoding [uri] from [startMs]. With [play] false it is prepared but stays paused (used when seeking
     * while paused). Seeking is done by starting again at the new time, which keeps the code simple and reliable.
     */
    fun start(uri: Uri, startMs: Long = 0L, play: Boolean = true) {
        val keepDuration = if (startMs > 0L) durationMs else 0L
        stop()
        error = null
        finished = false
        framesWritten = 0L
        currentRate = 0
        durationMs = keepDuration
        baseUs = startMs * 1000L
        history.fill(0f)
        wantPlay = play
        if (play) audioManager.requestAudioFocus(focusRequest)
        val r = Run()
        run = r
        thread = Thread({ decodeLoop(uri, r, startMs * 1000L) }, "FilePlayer-decode").also { it.start() }
    }

    fun pause() {
        wantPlay = false
        try { track?.pause() } catch (e: IllegalStateException) { }
    }

    fun resume() {
        if (finished) return
        wantPlay = true
        audioManager.requestAudioFocus(focusRequest)
        try { track?.play() } catch (e: IllegalStateException) { }
    }

    fun stop() {
        run?.stop = true
        thread?.join(2000)
        thread = null
        run = null
        wantPlay = false
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    /**
     * Fills [dest] with the newest mono samples ending at the current playback position.
     * Returns false (and zeros) when nothing is playing.
     */
    override fun readWindow(dest: FloatArray): Boolean {
        val t = track
        if (!isPlaying || t == null) {
            dest.fill(0f)
            return false
        }
        val head = try {
            min(playedFrames(t), framesWritten)
        } catch (e: IllegalStateException) {
            dest.fill(0f)
            return false
        }
        val start = head - dest.size
        for (i in dest.indices) {
            val idx = start + i
            dest[i] = if (idx < 0) 0f else history[(idx and HISTORY_MASK).toInt()]
        }
        return true
    }

    private fun playedFrames(t: AudioTrack): Long = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    private fun createTrack(f: MediaFormat): AudioTrack {
        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
            f.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
        ) {
            throw IllegalStateException("unsupported audio sample format")
        }
        val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val outCh = if (channels == 1) 1 else 2
        val minBuf = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val wanted = rate * outCh * 2 / 4 // ~0.25 s
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(mask)
                    .build()
            )
            .setBufferSizeInBytes(max(minBuf, wanted))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        currentRate = rate
        track = t
        if (wantPlay) t.play()
        return t
    }

    private fun writeFully(t: AudioTrack, data: ShortArray, length: Int, r: Run) {
        var off = 0
        while (off < length && !r.stop) {
            val w = t.write(data, off, length - off, AudioTrack.WRITE_NON_BLOCKING)
            if (w < 0) throw IllegalStateException("audio output error ($w)")
            if (w == 0) Thread.sleep(5) else off += w
        }
    }

    private fun decodeLoop(uri: Uri, r: Run, startUs: Long) {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var out: AudioTrack? = null
        try {
            val ex = MediaExtractor()
            extractor = ex
            ex.setDataSource(context, uri, null)

            var trackIndex = -1
            var inFormat: MediaFormat? = null
            var mime = ""
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) {
                    trackIndex = i; inFormat = f; mime = m
                    break
                }
            }
            if (trackIndex < 0 || inFormat == null) {
                error = "No audio found in this file."
                finished = true; wantPlay = false
                return
            }
            ex.selectTrack(trackIndex)
            if (startUs > 0L) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var baseKnown = false
            durationMs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) / 1000L else 0L

            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(inFormat, null, null, 0)
            c.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var inChannels = 2
            var chunk = ShortArray(0)
            var pcm = ShortArray(0)

            while (!outputDone && !r.stop) {
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val ib = c.getInputBuffer(inIdx)!!
                        val n = ex.readSampleData(ib, 0)
                        if (n < 0) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }

                val outIdx = c.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (out == null) {
                        val f = c.outputFormat
                        out = createTrack(f)
                        inChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                } else if (outIdx >= 0) {
                    if (info.size > 0) {
                        if (!baseKnown) {
                            // The decoder may start a little before the requested time (at a sync point).
                            baseUs = max(0L, info.presentationTimeUs)
                            baseKnown = true
                        }
                        if (out == null) {
                            val f = c.outputFormat
                            out = createTrack(f)
                            inChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        val t = out!!
                        val buf = c.getOutputBuffer(outIdx)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val count = sb.remaining()
                        if (chunk.size < count) chunk = ShortArray(count)
                        sb.get(chunk, 0, count)

                        val frames = count / inChannels
                        val outCh = if (inChannels == 1) 1 else 2
                        if (pcm.size < frames * outCh) pcm = ShortArray(frames * outCh)
                        val base = framesWritten
                        for (fr in 0 until frames) {
                            val l = chunk[fr * inChannels]
                            val rr = if (inChannels >= 2) chunk[fr * inChannels + 1] else l
                            if (outCh == 1) {
                                pcm[fr] = l
                            } else {
                                pcm[fr * 2] = l
                                pcm[fr * 2 + 1] = rr
                            }
                            history[((base + fr) and HISTORY_MASK).toInt()] = (l + rr) / 65536f
                        }
                        writeFully(t, pcm, frames * outCh, r)
                        framesWritten = base + frames
                    }
                    c.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }

            // Let the last buffered audio finish playing before marking the song as ended.
            val t = out
            if (t != null) {
                while (!r.stop && playedFrames(t) < framesWritten) Thread.sleep(20)
            }
            if (!r.stop) {
                finished = true
                wantPlay = false
            }
        } catch (e: Exception) {
            if (!r.stop) {
                error = "Couldn't play this file: ${e.message ?: e.javaClass.simpleName}"
                finished = true
                wantPlay = false
            }
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { extractor?.release() } catch (e: Exception) { }
            val t = out
            if (t != null) {
                if (track === t) track = null
                try { t.pause(); t.flush() } catch (e: Exception) { }
                try { t.release() } catch (e: Exception) { }
            }
        }
    }
}
