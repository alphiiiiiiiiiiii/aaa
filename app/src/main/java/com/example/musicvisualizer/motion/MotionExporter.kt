package com.example.musicvisualizer.motion

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import com.example.musicvisualizer.SongAnalysis

/**
 * Export engine > MP4: renders a [MotionScene] frame by frame (time-based, so it never drops or stutters,
 * however heavy the frame) and encodes H.264 straight from a hardware Canvas into Movies/MusicVisualizer.
 * Video only for now: the song can be laid under it in the video editor (same start point = in sync).
 */
object MotionExporter {
    class Options(val width: Int = 1920, val height: Int = 1080, val fps: Int = 30, val bitrate: Int = 20_000_000)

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
        val resolver = context.contentResolver
        val name = "motion_${scene.title.replace(' ', '_')}_${System.currentTimeMillis() / 1000}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MusicVisualizer")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Couldn't create the video file")

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, opt.width, opt.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, opt.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, opt.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var ok = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            resolver.openFileDescriptor(uri, "rw")!!.use { pfd ->
                val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val info = MediaCodec.BufferInfo()
                var track = -1
                var written = 0L
                var posted = 0L
                fun drain(end: Boolean) {
                    var waits = 0
                    while (true) {
                        val idx = codec.dequeueOutputBuffer(info, 10_000L)
                        when {
                            // Keep the encoder at most a few frames behind, so the input surface never blocks for good.
                            idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (++waits > 300 || (!end && posted - written <= 3)) return
                            idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                            idx >= 0 -> {
                                val buf = codec.getOutputBuffer(idx)!!
                                val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                                if (!isConfig && info.size > 0 && track >= 0) {
                                    // Our own clock: frame n is at n / fps, whatever the wall time was.
                                    info.presentationTimeUs = written * 1_000_000L / opt.fps
                                    written++
                                    muxer.writeSampleData(track, buf, info)
                                }
                                codec.releaseOutputBuffer(idx, false)
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                            }
                        }
                    }
                }

                val audio = MotionAudio()
                val feed = MotionAudio.Offline(analysis, songStartSec)
                val frames = (scene.durationSec * opt.fps).toInt()
                val dt = 1f / opt.fps
                scene.reset()
                for (f in 0 until frames) {
                    val t = f / opt.fps.toDouble()
                    feed.fill(audio, t, dt)
                    scene.step(t, dt, audio)
                    val canvas = surface.lockHardwareCanvas()
                    try {
                        canvas.drawColor(android.graphics.Color.BLACK)
                        canvas.save()
                        Stage.fit(canvas, opt.width, opt.height)
                        scene.draw(canvas, t, audio, null)
                        canvas.restore()
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                    }
                    posted++
                    drain(false)
                    onProgress((f + 1f) / frames)
                }
                codec.signalEndOfInputStream()
                drain(true)
                muxer.stop()
                muxer.release()
            }
            surface.release()
            ok = true
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            if (ok) {
                values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                resolver.delete(uri, null, null)
            }
        }
        return uri
    }
}
