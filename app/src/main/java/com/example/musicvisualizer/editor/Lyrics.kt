package com.example.musicvisualizer.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/**
 * Lyrics engine: turns lyric text into timed words (Project.lyricWords, frames on the project timeline).
 * Two ways in: [importLrc] (.lrc file, line or word timing) and tap-along sync ([LyricSync]).
 * Lyrics layers (TextLayer.drawLyrics) read Project.lyricWords; every word keeps its line number.
 */
object Lyrics {
    /** Every word of the lyrics text, in order, as (line, word). Empty lines are skipped. */
    fun allWords(p: Project): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var line = 0
        p.lyricsText.lines().forEach { raw ->
            val words = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isNotEmpty()) { words.forEach { out.add(line to it) }; line++ }
        }
        return out
    }

    /** Keeps already-synced words only if they still match the start of the lyrics text (text may have been edited). */
    fun prepare(p: Project) {
        val all = allWords(p)
        val ok = p.lyricWords.size <= all.size && p.lyricWords.withIndex().all { (i, w) -> all[i].second == w.text && all[i].first == w.line }
        if (!ok) p.lyricWords.clear()
    }

    private val tag = Regex("\\[(\\d+):(\\d+(?:[.:]\\d+)?)]")
    private val wordTag = Regex("<(\\d+):(\\d+(?:[.:]\\d+)?)>")

    private fun sec(m: String, s: String) = m.toDouble() * 60 + s.replace(':', '.').toDouble()

    /**
     * Reads an .lrc file: "[mm:ss.xx] line" (several tags per line allowed) and enhanced "<mm:ss.xx>word" timing.
     * Times are song times; they become frames using the project's song start. Lines without word timing spread
     * their words over the line (at most 0.35 s per word).
     */
    fun importLrc(p: Project, text: String) {
        data class Line(val t: Double, val body: String)
        val lines = ArrayList<Line>()
        text.lines().forEach { raw ->
            val tags = tag.findAll(raw).toList()
            if (tags.isEmpty()) return@forEach
            val body = raw.substring(tags.last().range.last + 1).trim()
            if (tags.first().groupValues[1].toIntOrNull() == null) return@forEach
            tags.forEach { m -> runCatching { lines.add(Line(sec(m.groupValues[1], m.groupValues[2]), body)) } }
        }
        lines.sortBy { it.t }
        val fps = p.fps
        fun frame(songSec: Double) = ((songSec - p.songStartSec) * fps).roundToInt().coerceAtLeast(0)
        p.lyricWords.clear()
        val textLines = ArrayList<String>()
        var lineNo = 0
        lines.forEachIndexed { i, ln ->
            val plain = wordTag.replace(ln.body, " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (plain.isEmpty()) return@forEachIndexed
            val timed = wordTag.findAll(ln.body).toList()
            if (timed.isNotEmpty()) {
                // enhanced LRC: each <time> starts the text up to the next tag
                var cursorT = ln.t
                var pos = 0
                val pieces = ArrayList<Pair<Double, String>>()
                timed.forEach { m ->
                    val before = ln.body.substring(pos, m.range.first).trim()
                    if (before.isNotEmpty()) before.split(Regex("\\s+")).forEach { pieces.add(cursorT to it) }
                    cursorT = runCatching { sec(m.groupValues[1], m.groupValues[2]) }.getOrDefault(cursorT)
                    pos = m.range.last + 1
                }
                ln.body.substring(pos).trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.forEach { pieces.add(cursorT to it) }
                pieces.forEach { (t, w) -> p.lyricWords.add(LyricWord(w, frame(t), lineNo)) }
            } else {
                val next = lines.getOrNull(i + 1)?.t ?: (ln.t + plain.size * 0.35 + 1)
                val step = minOf(0.35, (next - ln.t) * 0.8 / plain.size)
                plain.forEachIndexed { wi, w -> p.lyricWords.add(LyricWord(w, frame(ln.t + wi * step), lineNo)) }
            }
            textLines.add(plain.joinToString(" "))
            lineNo++
        }
        p.lyricWords.sortWith(compareBy({ it.frame }, { it.line }))
        p.lyricsText = textLines.joinToString("\n")
    }
}

/**
 * Tap-along lyric sync: while the song plays, each tap gives the next word of the lyrics text the current frame.
 * Words already synced before the playhead are kept, so you can redo just one part.
 */
class LyricSync {
    var active by mutableStateOf(false)
        private set
    var index by mutableIntStateOf(0)
        private set

    fun start(st: EditorState) {
        val f = st.shownFrame
        st.edit { p ->
            Lyrics.prepare(p)
            val keep = p.lyricWords.indexOfFirst { it.frame >= f }.let { if (it < 0) p.lyricWords.size else it }
            while (p.lyricWords.size > keep) p.lyricWords.removeAt(p.lyricWords.size - 1)
        }
        index = st.project.lyricWords.size
        active = true
    }

    fun tap(st: EditorState) {
        if (!active) return
        val (line, word) = Lyrics.allWords(st.project).getOrNull(index) ?: run { active = false; return }
        val f = st.shownFrame
        st.edit { p ->
            while (p.lyricWords.size > index) p.lyricWords.removeAt(p.lyricWords.size - 1)
            p.lyricWords.add(LyricWord(word, f, line))
        }
        index++
        if (index >= Lyrics.allWords(st.project).size) active = false
    }

    /** Undo the last tap (the word becomes the next one to tap again). */
    fun back(st: EditorState) {
        if (index <= 0) return
        index--
        st.edit { p -> while (p.lyricWords.size > index) p.lyricWords.removeAt(p.lyricWords.size - 1) }
    }

    fun stop() { active = false }
}
