package com.example.musicvisualizer.motion

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import com.example.musicvisualizer.SongAnalysis

/**
 * Export engine > MP4: renders a [MotionScene] frame by frame (time-based, so it never drops or stutters,
 * however heavy the frame) into an off-screen Bitmap, converts it to YUV and feeds the H.264 encoder directly.
 * Everything runs on one background thread with a plain software Canvas: no GPU surface is shared with the
 * on-screen preview (that sharing was the likely cause of the first export crash). Saves to Movies/MusicVisualizer.
 * Video only for now: lay the song under it in the video editor (same start point = in sync).
 * [renderFrames] is the shared "render each frame to a Bitmap" step, so a PNG-sequence export can reuse it later.
 */
object MotionExporter {
    class Options(val width: Int = 1920, val height: Int = 1080, val fps: Int = 30, val bitrate: Int = 20_000_000)

    /** Export engine > Render frames: draws every frame of [scene] into one reused Bitmap and hands it to [onFrame]. */
    fun renderFrames(scene: MotionScene, analysis: SongAnalysis?, songStartSec: Double, opt: Options,
                     onFrame: (index: Int, timeUs: Long, frame: Bitmap) -> Unit) {
        val bmp = Bitmap.createBitmap(opt.width, opt.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val audio = MotionAudio()
        val feed = MotionAudio.Offline(analysis, songStartSec)
        val frames = (scene.durationSec * opt.fps).toInt()
        val dt = 1f / opt.fps
        scene.reset()
        try {
            for (f in 0 until frames) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Export cancelled")
                val t = f / opt.fps.toDouble()
                feed.fill(audio, t, dt)
                scene.step(t, dt, audio)
                canvas.drawColor(Color.BLACK)
                canvas.save()
                Stage.fit(canvas, opt.width, opt.height)
                scene.draw(canvas, t, audio, null)
                canvas.restore()
                onFrame(f, f * 1_000_000L / opt.fps, bmp)
            }
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Blocking; call from a background thread. [onProgress] gets 0..1. Returns the saved file's Uri.
     * [analysis]/[songStartSec]: the analyzed song and where in it the scene starts (null = built-in test beat).
     */
    fun export(
        context: Context,
        scene: MotionScene,
        analysis: SongAnalysis?,
        songStartSec: Double,
        opt: Options = Options(),
        onProgress: (Float) -> Unit,
    ): Uri {
        val frames = (scene.durationSec * opt.fps).toInt()
        return encodeMp4(context, "motion_${scene.title.replace(' ', '_')}", opt, frames, null) { emit ->
            renderFrames(scene, analysis, songStartSec, opt) { f, _, bmp -> emit(bmp); onProgress((f + 1f) / frames) }
        }
    }

    /** A song section to put under the video: [uri] from [startSec] for the video's length. */
    class AudioClip(val uri: Uri, val startSec: Double)

    /**
     * Export engine > MP4 writer: H.264 video from frames handed to `emit` (each a width x height Bitmap), plus
     * optional AAC audio cut from a song. Saves into Movies/MusicVisualizer and returns the Uri.
     */
    fun encodeMp4(context: Context, baseName: String, opt: Options, frames: Int, audio: AudioClip?,
                  render: (emit: (Bitmap) -> Unit) -> Unit): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${baseName}_${System.currentTimeMillis() / 1000}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MusicVisualizer")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Couldn't create the video file")
        // Audio first, into memory (a minute of AAC is about 1 MB), so both tracks can be added before the muxer starts.
        val aac = audio?.let { try { AudioTrackEncoder.encode(context, it.uri, it.startSec, frames / opt.fps.toDouble()) } catch (_: Throwable) { null } }

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, opt.width, opt.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, opt.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, opt.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var ok = false
        val pfd = resolver.openFileDescriptor(uri, "rw") ?: throw IllegalStateException("Couldn't open the video file")
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val mx = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            val info = MediaCodec.BufferInfo()
            var track = -1
            var sawEos = false

            fun drain(timeoutUs: Long) {
                while (!sawEos) {
                    val idx = codec.dequeueOutputBuffer(info, timeoutUs)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = mx.addTrack(codec.outputFormat)
                            val aTrack = aac?.let { mx.addTrack(it.format) }
                            mx.start(); muxerStarted = true
                            if (aac != null && aTrack != null) aac.samples.forEach { (buf, bi) -> mx.writeSampleData(aTrack, buf, bi) }
                        }
                        idx >= 0 -> {
                            val buf = codec.getOutputBuffer(idx)
                            val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (buf != null && !isConfig && info.size > 0 && muxerStarted) mx.writeSampleData(track, buf, info)
                            codec.releaseOutputBuffer(idx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawEos = true
                        }
                    }
                }
            }

            val w = opt.width; val h = opt.height
            val argb = IntArray(w * h)
            var index = 0
            render { bmp ->
                bmp.getPixels(argb, 0, w, 0, 0, w, h)
                var inIdx: Int
                do { inIdx = codec.dequeueInputBuffer(10_000L); if (inIdx < 0) drain(0L) } while (inIdx < 0)
                val image = codec.getInputImage(inIdx) ?: throw IllegalStateException("Encoder gave no input image")
                Yuv.fill(argb, w, h, image)
                codec.queueInputBuffer(inIdx, 0, w * h * 3 / 2, index * 1_000_000L / opt.fps, 0)
                index++
                drain(0L)
            }
            var inIdx: Int
            do { inIdx = codec.dequeueInputBuffer(10_000L); if (inIdx < 0) drain(0L) } while (inIdx < 0)
            codec.queueInputBuffer(inIdx, 0, 0, index * 1_000_000L / opt.fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            var waits = 0
            while (!sawEos && waits++ < 500) drain(10_000L)
            ok = muxerStarted
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            // A started muxer must be stopped, or it can crash the app later when it is garbage-collected.
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) { ok = false }
            try { muxer?.release() } catch (_: Exception) {}
            try { pfd.close() } catch (_: Exception) {}
            if (ok) {
                values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            }
        }
        if (!ok) throw IllegalStateException("The encoder produced no video")
        return uri
    }
}

/** RGB to YUV 4:2:0 (BT.601, video range) into a MediaCodec input Image, whatever its plane layout. */
object Yuv {
    fun fill(argb: IntArray, w: Int, h: Int, image: android.media.Image) {
        val planes = image.planes
        val yBuf = planes[0].buffer; val yRow = planes[0].rowStride; val yPix = planes[0].pixelStride
        val uBuf = planes[1].buffer; val uRow = planes[1].rowStride; val uPix = planes[1].pixelStride
        val vBuf = planes[2].buffer; val vRow = planes[2].rowStride; val vPix = planes[2].pixelStride
        val row = ByteArray(w)
        for (y in 0 until h) {
            val o = y * w
            if (yPix == 1) {
                for (x in 0 until w) {
                    val c = argb[o + x]
                    val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
                    row[x] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                }
                yBuf.position(y * yRow); yBuf.put(row, 0, w)
            } else {
                for (x in 0 until w) {
                    val c = argb[o + x]
                    val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
                    yBuf.put(y * yRow + x * yPix, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
                }
            }
            if (y % 2 == 0) {
                val cy = y / 2
                var x = 0
                while (x < w) {
                    val c = argb[o + x]
                    val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
                    val cx = x / 2
                    uBuf.put(cy * uRow + cx * uPix, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                    vBuf.put(cy * vRow + cx * vPix, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
                    x += 2
                }
            }
        }
    }
}
