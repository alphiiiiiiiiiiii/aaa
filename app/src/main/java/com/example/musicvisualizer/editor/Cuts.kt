package com.example.musicvisualizer.editor

/**
 * Cut list: a layer whose children are "shots"; only one shot shows at a time and it switches at each cut.
 * Cuts come from: every beat (from the song's beat map), every N frames, or the project's markers.
 */
object Cuts {
    /** Beat frames for the current song (set by the editor when the beat map is ready). */
    @Volatile var beatFrames: IntArray = IntArray(0)

    fun cutFrames(p: Project, l: Layer): List<Int> {
        val mode = l.s("cutMode", "beats")
        val from = l.startFrame; val to = l.endFrame
        return when (mode) {
            "frames" -> { val n = l.p("every", 4f).value.toInt().coerceAtLeast(1); (from until to step n).toList() }
            "markers" -> p.markers.filter { it in from until to }.sorted()
            else -> { val every = l.p("everyBeats", 1f).value.toInt().coerceAtLeast(1); beatFrames.filter { it in from until to }.filterIndexed { i, _ -> i % every == 0 } }
        }
    }

    fun shotIndex(p: Project, l: Layer, frame: Double, shots: Int): Int {
        val cuts = cutFrames(p, l)
        val n = cuts.count { it <= frame }
        val order = l.s("order", "cycle")
        return if (order == "random") com.example.musicvisualizer.motion.Rnd.f(l.id, n).times(shots).toInt().coerceIn(0, shots - 1)
        else n % shots
    }
}
