package com.example.musicvisualizer

/** Anything the analyzer can listen to: a decoded file, or captured audio from other apps. */
interface AudioFeed {
    /** Samples per second, or 0 when nothing is available yet. */
    val sampleRate: Int

    /** Fills [dest] with the newest mono samples. Returns false (and zeros) when silent/inactive. */
    fun readWindow(dest: FloatArray): Boolean
}
