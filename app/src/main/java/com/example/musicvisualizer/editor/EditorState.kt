package com.example.musicvisualizer.editor

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.musicvisualizer.SongAnalysis
import com.example.musicvisualizer.motion.MotionAudio
import kotlin.math.roundToInt

/**
 * Editor state: the open project, playhead (frames), selection, undo/redo, preview rendering and auto-save.
 * Every change goes through [edit] so undo, redraw and saving happen in one place.
 */
class EditorState(private val app: Context) {
    var project: Project = Templates.build("Collage (go-to style)", "My first video", 1920, 1080, 30, 20)
        private set
    /** Bumped on every change, so Compose redraws what depends on the project. */
    val version = mutableIntStateOf(0)
    /** Playhead in frames (fractional while playing). */
    var frame = 0.0
        private set
    var shownFrame by mutableIntStateOf(0)
    var playing by mutableStateOf(false)
    var selectedId by mutableIntStateOf(0)
    var soloId by mutableIntStateOf(0)
    var previewQuality by mutableFloatStateOf(0.5f)
    var snapBeats by mutableStateOf(true)
    var showSafeArea by mutableStateOf(false)
    /** Tool bar: select, hand (pan/zoom the view), zoom, text, shape, pen (S Pen drawing). */
    var tool by mutableStateOf("select")
    var shapeKind by mutableStateOf("rect")
    var drawMode: Boolean
        get() = tool == "pen"
        set(v) { tool = if (v) "pen" else "select" }
    /** Viewer zoom (0 = fit to the panel, else screen px per project px) and pan offset in screen px. */
    var viewZoom by mutableFloatStateOf(0f)
    var viewPanX by mutableFloatStateOf(0f)
    var viewPanY by mutableFloatStateOf(0f)
    /** Time the last preview frame took to render (ms), shown under the viewer and timeline. */
    var renderMs by mutableFloatStateOf(0f)
    /** Layers twirled open in the timeline (their animatable properties show as rows). */
    var expanded by mutableStateOf(setOf<Int>())
    /** Open dialog: "projects" (new/open), "comp" (composition settings), "rename", or null. */
    var dialog by mutableStateOf<String?>(null)
    var leftTab by mutableStateOf("project")
    var bottomTab by mutableStateOf("comp")
    var rightSection by mutableStateOf<String?>(null)
    var layerSearch by mutableStateOf("")
    var brushWidth by mutableFloatStateOf(8f)
    var panel by mutableStateOf("layer") // layer | add | project | lyrics | export | projects
    var message by mutableStateOf<String?>(null)
    var exportProgress by mutableStateOf<Float?>(null)
    var palette by mutableStateOf<List<Int>>(emptyList())

    val renderer = ProjectRenderer()
    val audio = MotionAudio()
    var beatMap: BeatMap? = null
        private set
    var beatFrames = IntArray(0); private set
    var sectionFrames = IntArray(0); private set
    private var analysis: SongAnalysis? = null
    private var offline: MotionAudio.Offline? = null
    private var preview: Bitmap? = null

    private val undo = ArrayDeque<String>()
    private val redo = ArrayDeque<String>()
    private var lastPush = 0L
    private var lastSave = 0L
    private var dirty = false

    val selected: Layer? get() = project.layer(selectedId)

    // ---------------- editing ----------------

    /** Every change: remember for undo (coalesced over 0.5 s), apply, redraw, save soon. */
    fun edit(change: (Project) -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastPush > 500) { undo.addLast(project.toJson().toString()); if (undo.size > 80) undo.removeFirst(); redo.clear() }
        lastPush = now
        change(project)
        changed()
    }

    private fun changed() { version.intValue++; dirty = true; renderer.reset() }

    fun undo() { val s = undo.removeLastOrNull() ?: return; redo.addLast(project.toJson().toString()); replace(Project.fromJson(org.json.JSONObject(s))) }
    fun redo() { val s = redo.removeLastOrNull() ?: return; undo.addLast(project.toJson().toString()); replace(Project.fromJson(org.json.JSONObject(s))) }
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    private fun replace(p: Project) { project = p; if (p.layer(selectedId) == null) selectedId = 0; refreshBeats(); changed() }

    fun open(p: Project) {
        saveNow()
        undo.clear(); redo.clear()
        project = p; selectedId = p.layers.lastOrNull()?.id ?: 0; soloId = 0
        seek(0.0); refreshBeats(); changed()
    }

    /** Auto-save at most every 2 s (and when leaving the editor). */
    fun maybeSave() { if (dirty && System.currentTimeMillis() - lastSave > 2000) saveNow() }
    fun saveNow() { if (!dirty) return; try { ProjectStore.save(app, project) } catch (_: Throwable) {}; dirty = false; lastSave = System.currentTimeMillis() }

    // ---------------- time ----------------

    fun seek(f: Double) {
        frame = f.coerceIn(0.0, (project.durationFrames - 1).toDouble())
        shownFrame = frame.roundToInt()
        renderer.reset()
        offline = MotionAudio.Offline(analysis, project.songStartSec)
    }

    /** Seek requested by the user (timeline, buttons); the screen also re-positions the song. */
    var onUserSeek: ((Double) -> Unit)? = null
    fun seekFromUi(f: Number) { val v = f.toDouble(); seek(v); onUserSeek?.invoke(frame); version.intValue++ }

    /** Snaps [f] to the nearest beat when close (and beat snapping is on), else to the nearest whole frame. */
    fun snap(fIn: Number): Int {
        val f = fIn.toDouble()
        val whole = f.roundToInt()
        if (!snapBeats || beatFrames.isEmpty()) return whole
        val near = beatFrames.minByOrNull { kotlin.math.abs(it - f) } ?: return whole
        return if (kotlin.math.abs(near - f) <= 2.5) near else whole
    }

    /** One display frame of playback/scrub. [songTimeSec] = song position when the song is playing (keeps sync). */
    fun tick(dt: Float, songTimeSec: Double?, live: com.example.musicvisualizer.AudioAnalyzer?) {
        if (playing) {
            val next = if (songTimeSec != null) (songTimeSec - project.songStartSec) * project.fps else frame + dt * project.fps
            if (next >= project.durationFrames) { playing = false; frame = (project.durationFrames - 1).toDouble() }
            else frame = next.coerceAtLeast(0.0)
            val t = frame / project.fps
            if (live != null) audio.copyFrom(live) else (offline ?: MotionAudio.Offline(analysis, project.songStartSec).also { offline = it }).fill(audio, t, dt)
            renderer.step(project, frame, dt, audio)
            shownFrame = frame.roundToInt()
        }
        maybeSave()
    }

    /** The last rendered preview (for thumbnails), without rendering again. */
    fun lastPreview(): Bitmap? = preview

    /** Renders the preview bitmap for the current frame (project size x preview quality). */
    fun renderPreview(): Bitmap {
        val q = previewQuality
        val w = (project.width * q).toInt().coerceAtLeast(16); val h = (project.height * q).toInt().coerceAtLeast(16)
        val b = preview?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { preview?.recycle(); preview = it }
        if (!playing) (offline ?: MotionAudio.Offline(analysis, project.songStartSec).also { offline = it }).fill(audio, frame / project.fps, 1f / project.fps)
        val t0 = System.nanoTime()
        renderer.renderFrame(b, project, frame, audio, q, soloId)
        renderMs = renderMs * 0.8f + (System.nanoTime() - t0) / 1e6f * 0.2f
        return b
    }

    // ---------------- song ----------------

    fun setAnalysis(a: SongAnalysis?) {
        if (a === analysis) return
        analysis = a
        beatMap = a?.let { BeatMap.from(it) }
        refreshBeats()
        offline = MotionAudio.Offline(analysis, project.songStartSec)
    }

    fun analysis() = analysis

    fun refreshBeats() {
        val bm = beatMap
        beatFrames = bm?.beatFrames(project) ?: IntArray(0)
        sectionFrames = bm?.sectionFrames(project) ?: IntArray(0)
        Cuts.beatFrames = beatFrames
    }

    // ---------------- helpers used by the UI ----------------

    fun addLayer(type: LayerType, name: String, setup: Layer.() -> Unit = {}): Layer {
        val l = Layer(project.newId(), type, name)
        l.startFrame = shownFrame.coerceAtMost(project.durationFrames - 1)
        l.endFrame = project.durationFrames
        l.setup()
        edit { it.layers.add(l) }
        selectedId = l.id
        return l
    }

    /** Long timecode h:mm:ss:ff (timeline header). */
    fun longTimecode(f: Int = shownFrame): String {
        val fps = project.fps; val s = f / fps
        return "%d:%02d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60, f % fps)
    }

    fun toggleExpanded(id: Int) { expanded = if (id in expanded) expanded - id else expanded + id }

    fun timecode(f: Int = shownFrame): String {
        val fps = project.fps
        val s = f / fps
        return "%02d:%02d:%02d".format(s / 60, s % 60, f % fps)
    }

    fun note(s: String) { message = s }
}
