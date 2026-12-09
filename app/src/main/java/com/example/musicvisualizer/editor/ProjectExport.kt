package com.example.musicvisualizer.editor

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import com.example.musicvisualizer.SongAnalysis
import com.example.musicvisualizer.motion.MotionAudio
import com.example.musicvisualizer.motion.MotionExporter

/**
 * Export engine for editor projects: renders every frame with a fresh ProjectRenderer (same code as the preview),
 * optional motion blur (sub-frames averaged), then MP4 (+ song audio) or a PNG sequence.
 */
object ProjectExport {
    class Options(val mp4: Boolean = true, val withAudio: Boolean = true, val motionBlur: Int = 0, val transparent: Boolean = false, val shutter: Float = 0.5f)

    fun run(context: Context, src: Project, analysis: SongAnalysis?, beatFrames: IntArray, opt: Options, onProgress: (Float) -> Unit): String {
        val p = Project.fromJson(src.toJson()) // private copy: editing can continue
        if (opt.transparent && !opt.mp4) p.background = 0
        val r = ProjectRenderer()
        r.media().video.exact = true
        Cuts.beatFrames = beatFrames
        val w = p.width; val h = p.height
        val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val acc = if (opt.motionBlur > 1) Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) else null
        val audio = MotionAudio()
        val feed = MotionAudio.Offline(analysis, p.songStartSec)
        val dt = 1f / p.fps
        val n = p.durationFrames
        val blend = Paint(Paint.FILTER_BITMAP_FLAG)

        fun renderAt(i: Int): Bitmap {
            val t = i / p.fps.toDouble()
            feed.fill(audio, t, dt)
            r.step(p, i.toDouble(), dt, audio)
            if (acc == null) { r.renderFrame(frame, p, i.toDouble(), audio, 1f); return frame }
            // Motion blur: average sub-frames across the shutter (running average keeps memory flat).
            val samples = opt.motionBlur
            val ac = Canvas(acc)
            for (s in 0 until samples) {
                val sub = i + (s / (samples - 1f) - 0.5f) * opt.shutter
                r.renderFrame(frame, p, sub.toDouble(), audio, 1f)
                blend.alpha = (255f / (s + 1)).toInt()
                ac.drawBitmap(frame, 0f, 0f, if (s == 0) null else blend)
            }
            return acc
        }

        try {
            if (opt.mp4) {
                val song = if (opt.withAudio) p.songUri?.let { MotionExporter.AudioClip(Uri.parse(it), p.songStartSec) } else null
                val uri = MotionExporter.encodeMp4(context, safe(p.name), MotionExporter.Options(w, h, p.fps, bitrateFor(w, h, p.fps)), n, song) { emit ->
                    for (i in 0 until n) { emit(renderAt(i)); onProgress((i + 1f) / n) }
                }
                return "Saved to Movies/MusicVisualizer" + if (song != null) " (with the song)." else "."
            } else {
                val folder = "Pictures/MusicVisualizer/${safe(p.name)}_${System.currentTimeMillis() / 1000}"
                val resolver = context.contentResolver
                for (i in 0 until n) {
                    val b = renderAt(i)
                    val v = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "frame_%05d.png".format(i))
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                    }
                    val u = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw IllegalStateException("Couldn't create frame $i")
                    resolver.openOutputStream(u)?.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    onProgress((i + 1f) / n)
                }
                return "Saved $n PNG frames to $folder"
            }
        } finally {
            frame.recycle(); acc?.recycle(); r.release()
        }
    }

    private fun bitrateFor(w: Int, h: Int, fps: Int) = (w.toLong() * h * fps / 3).toInt().coerceIn(8_000_000, 40_000_000)
    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_")
}
