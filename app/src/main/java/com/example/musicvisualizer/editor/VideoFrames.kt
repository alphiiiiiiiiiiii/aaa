package com.example.musicvisualizer.editor

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.util.concurrent.Executors

/**
 * Video layer frames. Preview: frames are fetched in the background at reduced size and the latest one is shown
 * (so scrubbing stays smooth). Export ([exact] = true): each frame is fetched exactly, at full size.
 */
class VideoFrames {
    private class Source(val r: MediaMetadataRetriever, val durationSec: Double, val w: Int, val h: Int)
    private val sources = HashMap<String, Source?>()
    private val last = HashMap<String, Bitmap>()
    private val pending: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile var exact = false

    private fun source(path: String): Source? = synchronized(sources) {
        sources.getOrPut(path) {
            try {
                val r = MediaMetadataRetriever(); r.setDataSource(path)
                val d = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1280
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 720
                Source(r, d, w, h)
            } catch (_: Throwable) { null }
        }
    }

    /** Natural size of the video (for the layer's box), or null. */
    fun size(path: String): Pair<Int, Int>? = source(path)?.let { it.w to it.h }

    fun frameAt(path: String, tSec: Double, loop: Boolean): Bitmap? {
        if (path.isEmpty()) return null
        val s = source(path) ?: return null
        var t = tSec
        if (s.durationSec > 0) t = if (loop) ((t % s.durationSec) + s.durationSec) % s.durationSec else t.coerceIn(0.0, s.durationSec)
        val us = (t * 1_000_000).toLong()
        if (exact) {
            return synchronized(s.r) { s.r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST) }?.also { old -> last.put(path, old)?.let { if (it !== old) it.recycle() } }
        }
        val key = path
        if (key !in pending) {
            pending.add(key)
            exec.execute {
                val b = try { synchronized(s.r) { s.r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 640 * s.h / s.w.coerceAtLeast(1)) } } catch (_: Throwable) { null }
                synchronized(last) { if (b != null) last[key] = b }
                pending.remove(key)
            }
        }
        return synchronized(last) { last[key] }
    }

    fun release() { synchronized(sources) { sources.values.forEach { try { it?.r?.release() } catch (_: Throwable) {} }; sources.clear() }; last.clear() }
}
