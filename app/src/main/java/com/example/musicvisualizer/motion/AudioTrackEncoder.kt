package com.example.musicvisualizer.motion

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Export engine > Audio: decodes a song from [startSec] for [durationSec] and re-encodes it as AAC (what MP4 files
 * and KineMaster expect), kept in memory as ready-to-mux samples.
 */
object AudioTrackEncoder {
    class Result(val format: MediaFormat, val samples: List<Pair<ByteBuffer, MediaCodec.BufferInfo>>)

    fun encode(context: Context, uri: Uri, startSec: Double, durationSec: Double): Result? {
        val ex = MediaExtractor()
        ex.setDataSource(context, uri, null)
        var track = -1; var inFmt: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; inFmt = f; break }
        }
        if (track < 0 || inFmt == null) { ex.release(); return null }
        ex.selectTrack(track)
        ex.seekTo((startSec * 1_000_000).toLong(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
        val dec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
        dec.configure(inFmt, null, null, 0); dec.start()
        val outFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, ch).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(outFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); enc.start()

        val startUs = (startSec * 1_000_000).toLong()
        val endUs = startUs + (durationSec * 1_000_000).toLong()
        val bytesPerFrame = 2 * ch
        var pcmWrittenFrames = 0L
        val samples = ArrayList<Pair<ByteBuffer, MediaCodec.BufferInfo>>()
        var encFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        var inDone = false; var decDone = false; var encDone = false
        val pending = java.util.ArrayDeque<ByteArray>()

        fun drainEncoder() {
            while (true) {
                val idx = enc.dequeueOutputBuffer(info, 0)
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { encFormat = enc.outputFormat; continue }
                if (idx < 0) return
                val b = enc.getOutputBuffer(idx)!!
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    val copy = ByteBuffer.allocateDirect(info.size).order(ByteOrder.nativeOrder())
                    b.position(info.offset); b.limit(info.offset + info.size); copy.put(b); copy.flip()
                    val bi = MediaCodec.BufferInfo(); bi.set(0, info.size, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                    samples.add(copy to bi)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encDone = true
                enc.releaseOutputBuffer(idx, false)
            }
        }

        var encodedFrames = 0L
        var eosSent = false
        var guard = 0
        while (!encDone && guard++ < 200_000) {
            if (!inDone) {
                val i = dec.dequeueInputBuffer(5_000)
                if (i >= 0) {
                    val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                    if (n < 0 || ex.sampleTime > endUs) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                    else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                }
            }
            if (!decDone) {
                val o = dec.dequeueOutputBuffer(info, 5_000)
                if (o >= 0) {
                    val b = dec.getOutputBuffer(o)!!
                    if (info.size > 0 && info.presentationTimeUs + 50_000 >= startUs) {
                        val arr = ByteArray(info.size); b.position(info.offset); b.get(arr)
                        // Trim the start precisely to startSec.
                        val skip = if (info.presentationTimeUs < startUs) (((startUs - info.presentationTimeUs) * rate / 1_000_000) * bytesPerFrame).toInt().coerceIn(0, arr.size) else 0
                        val maxFrames = ((durationSec * rate).toLong() - pcmWrittenFrames).coerceAtLeast(0)
                        val take = minOf(arr.size - skip, (maxFrames * bytesPerFrame).toInt())
                        if (take > 0) { pending.add(arr.copyOfRange(skip, skip + take)); pcmWrittenFrames += take / bytesPerFrame }
                    }
                    dec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || pcmWrittenFrames >= (durationSec * rate).toLong()) decDone = true
                }
            }
            // Feed PCM to the AAC encoder.
            while (pending.isNotEmpty()) {
                val i = enc.dequeueInputBuffer(0)
                if (i < 0) break
                val buf = enc.getInputBuffer(i)!!
                val chunk = pending.poll()!!
                val n = minOf(chunk.size, buf.capacity())
                buf.clear(); buf.put(chunk, 0, n)
                if (n < chunk.size) pending.addFirst(chunk.copyOfRange(n, chunk.size))
                val ptsUs = encodedFrames * 1_000_000L / rate
                enc.queueInputBuffer(i, 0, n, ptsUs, 0)
                encodedFrames += n / bytesPerFrame
            }
            if (decDone && pending.isEmpty() && !eosSent) {
                val i = enc.dequeueInputBuffer(5_000)
                if (i >= 0) { enc.queueInputBuffer(i, 0, 0, encodedFrames * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eosSent = true }
            }
            drainEncoder()
        }
        try { dec.stop(); dec.release(); enc.stop(); enc.release(); ex.release() } catch (_: Throwable) {}
        val fmt = encFormat ?: return null
        return Result(fmt, samples)
    }
}
