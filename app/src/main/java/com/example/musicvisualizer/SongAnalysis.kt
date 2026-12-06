package com.example.musicvisualizer

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The audio levels of a whole song, measured once at [FPS] frames per second.
 * Frame f holds what the analyzer measures for the window of sound that ends at f / FPS seconds.
 * Values are the un-gained levels (0..1) stored as bytes: every bar, then bass, mid, high, loudness.
 *
 * Playback and (later) video export read these numbers instead of listening live, so the visuals are
 * exact, repeatable and seekable.
 */
class SongAnalysis(val frameCount: Int, val valuesPerFrame: Int, private val data: ByteArray) {

    /** Song-wide peaks (bars, bass, mid, high, loudness) used for "Whole song" level scaling. */
    val peaks: FloatArray = computePeaks()

    val durationSec: Float get() = frameCount / FPS.toFloat()

    /** Fills [dest] with the values at [timeSec], blending the two nearest frames. */
    fun valuesAt(timeSec: Double, dest: FloatArray) {
        if (frameCount == 0) { dest.fill(0f); return }
        val x = (timeSec * FPS).coerceIn(0.0, (frameCount - 1).toDouble())
        val f0 = floor(x).toInt()
        val f1 = min(f0 + 1, frameCount - 1)
        val t = (x - f0).toFloat()
        val b0 = f0 * valuesPerFrame
        val b1 = f1 * valuesPerFrame
        for (i in 0 until valuesPerFrame) {
            val v0 = (data[b0 + i].toInt() and 0xFF) / 255f
            val v1 = (data[b1 + i].toInt() and 0xFF) / 255f
            dest[i] = v0 + (v1 - v0) * t
        }
    }

    private fun computePeaks(): FloatArray {
        // A high percentile instead of the absolute maximum, so one odd spike doesn't flatten the whole song.
        val bars = AnalyzerConfig.BAR_COUNT
        val series = Array(5) { IntArray(256) }
        for (f in 0 until frameCount) {
            val b = f * valuesPerFrame
            var barMax = 0
            for (i in 0 until bars) barMax = max(barMax, data[b + i].toInt() and 0xFF)
            series[0][barMax]++
            for (k in 1..4) series[k][data[b + bars + k - 1].toInt() and 0xFF]++
        }
        return FloatArray(5) { k -> percentile(series[k], 0.98f) / 255f }
    }

    private fun percentile(hist: IntArray, p: Float): Int {
        val total = hist.sum()
        if (total == 0) return 255
        val target = (total * p).toInt()
        var acc = 0
        for (v in hist.indices) {
            acc += hist[v]
            if (acc > target) return v
        }
        return 255
    }

    companion object {
        const val FPS = 60
        private const val MAGIC = 0x4D564131 // "MVA1"

        /** A name for the cache file that changes when the file changes. */
        fun cacheKey(context: Context, uri: Uri): String {
            var size = -1L
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) size = it.getLong(0)
                }
            } catch (e: Exception) { }
            val h = (uri.toString() + "|" + size).hashCode()
            return "song_" + Integer.toHexString(h) + "_" + size
        }

        private fun cacheFile(context: Context, key: String) =
            File(File(context.cacheDir, "analysis").apply { mkdirs() }, "$key.bin")

        fun loadCached(context: Context, key: String, valuesPerFrame: Int): SongAnalysis? {
            val f = cacheFile(context, key)
            if (!f.exists()) return null
            return try {
                DataInputStream(f.inputStream().buffered()).use { inp ->
                    if (inp.readInt() != MAGIC) return null
                    if (inp.readInt() != FPS) return null
                    val vpf = inp.readInt()
                    val frames = inp.readInt()
                    if (vpf != valuesPerFrame || frames < 0) return null
                    val bytes = ByteArray(frames * vpf)
                    inp.readFully(bytes)
                    SongAnalysis(frames, vpf, bytes)
                }
            } catch (e: Exception) {
                null
            }
        }

        private fun save(context: Context, key: String, a: SongAnalysis) {
            try {
                val dir = File(context.cacheDir, "analysis")
                // Keep the cache small: only the 20 most recent songs.
                dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(19)?.forEach { it.delete() }
                DataOutputStream(cacheFile(context, key).outputStream().buffered()).use { out ->
                    out.writeInt(MAGIC)
                    out.writeInt(FPS)
                    out.writeInt(a.valuesPerFrame)
                    out.writeInt(a.frameCount)
                    out.write(a.data)
                }
            } catch (e: Exception) { }
        }

        /**
         * Decodes the whole file as fast as possible and measures it frame by frame.
         * [onProgress] gets 0..1. Returns null if [isCancelled] became true or the file can't be read.
         */
        fun analyze(
            context: Context, uri: Uri, key: String,
            onProgress: (Float) -> Unit, isCancelled: () -> Boolean
        ): SongAnalysis? {
            val analyzer = AudioAnalyzer()
            val vpf = analyzer.frameValues
            val ex = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                ex.setDataSource(context, uri, null)
                var trackIndex = -1
                var format: MediaFormat? = null
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                        trackIndex = i; format = f; break
                    }
                }
                if (trackIndex < 0 || format == null) return null
                ex.selectTrack(trackIndex)
                val mime = format.getString(MediaFormat.KEY_MIME)!!
                val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
                var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

                val c = MediaCodec.createDecoderByType(mime)
                codec = c
                c.configure(format, null, null, 0)
                c.start()

                // Newest samples, as a ring; a "feed" hands the analyzer the window ending at the current frame.
                val ringSize = 1 shl 14
                val ring = FloatArray(ringSize)
                var written = 0L
                val feed = object : AudioFeed {
                    var end = 0L
                    override val sampleRate: Int get() = rate
                    override fun readWindow(dest: FloatArray): Boolean {
                        val start = end - dest.size
                        for (i in dest.indices) {
                            val idx = start + i
                            dest[i] = if (idx < 0) 0f else ring[(idx and (ringSize - 1).toLong()).toInt()]
                        }
                        return true
                    }
                }

                val estFrames = max(1, (durationUs / 1_000_000.0 * FPS).toInt() + FPS)
                val out = java.io.ByteArrayOutputStream(estFrames * vpf)
                val frame = FloatArray(vpf)
                val frameBytes = ByteArray(vpf)
                var frames = 0
                var nextEnd = 0L // sample position where the next frame's window ends
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var chunk = ShortArray(0)
                var lastProgress = -1

                fun emitReadyFrames() {
                    while (nextEnd <= written) {
                        feed.end = nextEnd
                        analyzer.measureInto(feed, frame)
                        for (i in 0 until vpf) frameBytes[i] = (frame[i].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                        out.write(frameBytes)
                        frames++
                        nextEnd = (frames.toDouble() * rate / FPS).roundToInt().toLong()
                    }
                }

                while (!outputDone) {
                    if (isCancelled()) return null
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
                        val f = c.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) != android.media.AudioFormat.ENCODING_PCM_16BIT
                        ) return null
                    } else if (outIdx >= 0) {
                        if (info.size > 0) {
                            val buf = c.getOutputBuffer(outIdx)!!
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val count = sb.remaining()
                            if (chunk.size < count) chunk = ShortArray(count)
                            sb.get(chunk, 0, count)
                            val ch = max(1, channels)
                            val n = count / ch
                            for (fr in 0 until n) {
                                val l = chunk[fr * ch]
                                val r = if (ch >= 2) chunk[fr * ch + 1] else l
                                ring[(written and (ringSize - 1).toLong()).toInt()] = (l + r) / 65536f
                                written++
                                // emit each frame as soon as its window is complete, so the ring never overflows
                                if (written >= nextEnd) emitReadyFrames()
                            }
                            if (durationUs > 0) {
                                val p = (info.presentationTimeUs * 100 / durationUs).toInt()
                                if (p != lastProgress) { lastProgress = p; onProgress((p / 100f).coerceIn(0f, 1f)) }
                            }
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
                val result = SongAnalysis(frames, vpf, out.toByteArray())
                save(context, key, result)
                onProgress(1f)
                return result
            } catch (e: Exception) {
                return null
            } finally {
                try { codec?.stop() } catch (e: Exception) { }
                try { codec?.release() } catch (e: Exception) { }
                try { ex.release() } catch (e: Exception) { }
            }
        }
    }
}
