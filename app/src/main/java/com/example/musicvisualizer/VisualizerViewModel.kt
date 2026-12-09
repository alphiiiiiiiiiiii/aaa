package com.example.musicvisualizer

import android.app.Application
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class VisualizerViewModel(app: Application) : AndroidViewModel(app) {

    val player = FilePlayer(app)
    val analyzer = AudioAnalyzer()
    val renderer = VisualizerRenderer()

    /** Changes every frame. Canvases read it so they redraw without recomposing the whole screen. */
    val frameTick = mutableIntStateOf(0)

    /** Everything on screen: the objects, the background and the panel opacity. Saved automatically. */
    var scene by mutableStateOf(SettingsStore.load(app))
        private set
    var imageError by mutableStateOf<String?>(null)
        private set

    var fileName by mutableStateOf<String?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var capturing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var errorText by mutableStateOf<String?>(null)
        private set
    var captureNote by mutableStateOf<String?>(null)
        private set
    var captureNoteIsError by mutableStateOf(false)
        private set

    /** On-screen edit mode: drag stars, box corners and free bars directly on the picture. */
    var editMode by mutableStateOf(false)
        private set

    /** The bar whose own settings are shown (index from 0). Not saved. */
    var selectedBar by mutableIntStateOf(0)
        private set

    private var drag: Hit? = null

    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { SettingsStore.save(getApplication<Application>(), scene) }

    private var currentUri: Uri? = null
    private var localNote: String? = null
    private var ticks = 0

    init {
        // Remove image files left over from objects that no longer exist.
        val keep = scene.imagePaths()
        viewModelScope.launch(Dispatchers.IO) { ImageStore.cleanup(app, keep) }
    }

    // ---- Audio source ----

    fun openFile(uri: Uri, play: Boolean = true) {
        stopCapture()
        currentUri = uri
        fileName = queryName(uri)
        errorText = null
        positionMs = 0L
        player.start(uri, 0L, play)
        startAnalysis(uri)
    }

    // ---- Song analysis (whole file measured once, then visuals read from it) ----

    /** The analysis of the open file, once ready. */
    @Volatile private var analysis: SongAnalysis? = null
    @Volatile private var analysisJob = 0
    private val analysisExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val frameBuffer = FloatArray(analyzer.frameValues)

    /** 0..1 while analyzing, 1 when ready, null when there is nothing to analyze. */
    var analysisProgress by mutableStateOf<Float?>(null)
        private set
    var analysisFailed by mutableStateOf(false)
        private set

    val analysisReady: Boolean get() = analysis != null

    private fun startAnalysis(uri: Uri) {
        val app = getApplication<Application>()
        val job = ++analysisJob
        analysis = null
        analysisFailed = false
        analysisProgress = 0f
        analysisExecutor.execute {
            if (job != analysisJob) return@execute
            val key = SongAnalysis.cacheKey(app, uri)
            val result = SongAnalysis.loadCached(app, key, analyzer.frameValues)
                ?: SongAnalysis.analyze(
                    app, uri, key,
                    onProgress = { p -> handler.post { if (job == analysisJob) analysisProgress = p } },
                    isCancelled = { job != analysisJob }
                )
            handler.post {
                if (job != analysisJob) return@post
                analysis = result
                analysisFailed = result == null
                analysisProgress = if (result != null) 1f else null
            }
        }
    }

    // ---- Seeking ----

    fun seekTo(ms: Long) {
        val uri = currentUri ?: return
        if (vmCapturingNow()) return
        val dur = player.durationMs
        val target = if (dur > 0) ms.coerceIn(0L, max(0L, dur - 500L)) else max(0L, ms)
        errorText = null
        player.start(uri, target, play = player.isPlaying || player.isFinished)
        positionMs = target
    }

    fun skip(deltaMs: Long) = seekTo(player.positionMs + deltaMs)

    private fun vmCapturingNow() = CaptureHub.isCapturing

    fun togglePlay() {
        val uri = currentUri ?: return
        when {
            player.isPlaying -> player.pause()
            player.isFinished || player.error != null -> {
                errorText = null
                player.start(uri)
            }
            else -> player.resume()
        }
    }

    fun pause() = player.pause()

    // ---- Motion lab (prototype of the motion graphics engines) ----

    val lab = com.example.musicvisualizer.motion.MotionLab()
    var motionLab by mutableStateOf(false)
        private set

    /** The analyzed song, if any (Export engine reads it for exact, repeatable audio). */
    val songAnalysis: SongAnalysis? get() = analysis

    fun openMotionLab() {
        // The scene starts where the song currently is, so the user can pick a part (e.g. the chorus) first.
        labOpenedAtSec = if (currentUri != null && !CaptureHub.isCapturing) player.positionSec else 0.0
        lab.songStartSec = lab.scene.songStartSec ?: labOpenedAtSec
        lab.seek(0.0)
        lab.playing = true
        motionLab = true
        labSyncSong()
    }

    fun closeMotionLab() { motionLab = false }

    private var labOpenedAtSec = 0.0

    /** Loads another lab scene; a scene made for a song part (e.g. Legendary from 0:48.9) jumps the song there. */
    fun labSelectScene(i: Int) {
        lab.selectScene(i)
        lab.songStartSec = lab.scene.songStartSec ?: labOpenedAtSec
        labSyncSong()
    }

    /** Scene time from the playing song, so picture and sound stay locked together (null = no song playing). */
    fun labSongTime(): Double? =
        if (currentUri != null && !CaptureHub.isCapturing && player.isPlaying) player.positionSec - lab.songStartSec else null

    fun labSeek(t: Double) { lab.seek(t); labSyncSong() }

    fun labTogglePlay() {
        lab.playing = !lab.playing
        if (lab.playing) labSyncSong() else if (player.isPlaying) player.pause()
    }

    /** Puts the song at the scene's current moment and plays it (when a song is open and the lab is playing). */
    private fun labSyncSong() {
        val uri = currentUri ?: return
        if (CaptureHub.isCapturing || !lab.playing) return
        errorText = null
        player.start(uri, ((lab.songStartSec + lab.t) * 1000).toLong(), play = true)
    }

    // ---- Editor (projects, layers, keyframes, lyrics, export) ----
    // The editor keeps its own state (EditorState); the view model only connects it to the song player,
    // the song analysis and live capture, which the rest of the app shares.

    val editor by lazy { com.example.musicvisualizer.editor.EditorState(getApplication<Application>()).also { st ->
        st.onUserSeek = { editorSyncSong() }
    } }
    val lyricSync = com.example.musicvisualizer.editor.LyricSync()
    var editorOpen by mutableStateOf(false)
        private set
    private var editorSongTried: String? = null

    fun openEditor() {
        motionLab = false
        editor.playing = false
        if (player.isPlaying) player.pause()
        editorOpen = true
    }

    fun closeEditor() {
        editor.playing = false
        lyricSync.stop()
        if (player.isPlaying) player.pause()
        editor.saveNow()
        editorOpen = false
    }

    private fun editorSongMatches(): Boolean {
        val want = editor.project.songUri ?: return false
        return currentUri?.toString() == want
    }

    /** Called once per display frame by the editor screen. */
    fun editorTick(dt: Float) {
        val st = editor
        val want = st.project.songUri
        // The project's song is loaded into the shared player (once per project song) and analyzed.
        if (want != null && !editorSongMatches() && editorSongTried != want && !CaptureHub.isCapturing) {
            editorSongTried = want
            try { openFile(Uri.parse(want), play = false) } catch (_: Throwable) { st.note("Couldn't open the project's song. Choose it again in Project.") }
        }
        st.setAnalysis(if (editorSongMatches()) analysis else null)
        val songTime = if (editorSongMatches() && player.isPlaying && !CaptureHub.isCapturing) player.positionSec else null
        val live = if (CaptureHub.isCapturing) analyzer else null
        st.tick(dt, songTime, live)
        if (!st.playing && player.isPlaying && editorSongMatches()) player.pause()
    }

    fun editorSeek(f: Double) = editor.seekFromUi(f)

    fun editorTogglePlay() {
        val st = editor
        st.playing = !st.playing
        if (st.playing) {
            if (st.shownFrame >= st.project.durationFrames - 1) st.seek(0.0)
            editorSyncSong()
        } else if (player.isPlaying) player.pause()
    }

    /** Puts the song at the playhead and plays it, when the editor is playing and the project's song is loaded. */
    private fun editorSyncSong() {
        val st = editor
        val uri = currentUri ?: return
        if (!editorSongMatches() || CaptureHub.isCapturing) return
        if (!st.playing) { if (player.isPlaying) player.pause(); return }
        errorText = null
        val sec = st.project.songStartSec + st.shownFrame / st.project.fps.toDouble()
        player.start(uri, (sec * 1000).toLong().coerceAtLeast(0L), play = true)
    }

    fun editorSetSong(uri: Uri) {
        val name = queryName(uri) ?: "Song"
        editorSongTried = uri.toString()
        openFile(uri, play = false)
        editor.playing = false
        editor.edit { it.songUri = uri.toString(); it.songName = name }
        editor.note("Song set: $name. Beats appear on the timeline when the analysis finishes.")
    }

    fun editorExport(opt: com.example.musicvisualizer.editor.ProjectExport.Options) {
        val st = editor
        if (st.exportProgress != null) return
        st.playing = false
        if (player.isPlaying) player.pause()
        st.saveNow()
        st.exportProgress = 0f
        val app = getApplication<Application>()
        val project = st.project
        val an = if (editorSongMatches()) analysis else null
        val beats = st.beatFrames.copyOf()
        Thread {
            val msg = try {
                com.example.musicvisualizer.editor.ProjectExport.run(app, project, an, beats, opt) { p -> handler.post { st.exportProgress = p } }
            } catch (e: Throwable) {
                com.example.musicvisualizer.motion.CrashLog.write(app, e)
                "Export failed: ${e.message ?: e.javaClass.simpleName}"
            }
            handler.post { st.exportProgress = null; st.note(msg) }
        }.start()
    }

    // ---- Scene editing ----

    private fun changed(new: Scene) {
        val dropped = scene.imagePaths() - new.imagePaths()
        scene = new
        dropped.forEach { ImageStore.delete(it) } // an image file is deleted once nothing uses it
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, 600)
    }

    /** Applies [f] to the background (keys starting with "bg.") or to the object with id [targetId]. */
    private fun edit(key: String, targetId: Int, f: (Settings) -> Settings): Scene =
        if (key.startsWith("bg.")) {
            scene.copy(background = f(scene.background))
        } else {
            scene.copy(objects = scene.objects.map { if (it.id == targetId) it.copy(settings = f(it.settings)) else it })
        }

    fun setNum(key: String, v: Float) = changed(edit(key, scene.selectedId) { it.withNum(key, v) })
    fun setColor(key: String, v: Int) = changed(edit(key, scene.selectedId) { it.withColor(key, v) })
    fun clearImage(key: String) = changed(edit(key, scene.selectedId) { it.withImage(key, null) })
    fun setPanelOpacity(v: Float) = changed(scene.copy(panelOpacity = v))

    fun select(id: Int) {
        if (id != scene.selectedId) selectedBar = 0
        changed(scene.copy(selectedId = id))
    }

    fun addStar() = add(Mode.STAR, "Star", emptyMap())
    fun addSun() = add(Mode.STAR, "Sun", Registry.sunPreset)
    fun addBoxBars() = add(Mode.BARS, "Box bars", emptyMap())
    fun addFreeBars() = add(Mode.BARS, "Free bars", mapOf("bars.layout" to 1f, "bars.count" to 12f))

    /** An empty App UI with one icon in the middle, ready for a screenshot and more elements. */
    fun addAppUi() = add(Mode.UI, "App UI", mapOf("ui.count" to 0f, "ui.aspect" to 20f, "ui.width" to 80f))

    fun addSamsungNotes() = addSettings("Samsung Notes", UiTemplates.samsungNotes())

    private fun addSettings(base: String, settings: Settings) {
        val id = scene.nextId
        val obj = SceneObject(id, "$base $id", true, settings)
        selectedBar = 0
        changed(scene.copy(objects = scene.objects + obj, selectedId = id, nextId = id + 1))
    }

    fun setText(key: String, v: String) = changed(edit(key, scene.selectedId) { it.withText(key, v) })

    // ---- App UI elements (the selected element index shares selectedBar) ----

    private fun editSelected(f: (Settings) -> Settings) = changed(edit("", scene.selectedId, f))

    private fun elementCount(s: Settings) = s.num("ui.count").roundToInt().coerceIn(0, MAX_ELEMENTS)

    fun selectElement(index: Int) {
        val s = scene.selected?.settings ?: return
        selectedBar = index.coerceIn(0, max(0, elementCount(s) - 1))
    }

    /** Adds a new element of [kind] (see Registry.elementKinds) in the middle of the frame. */
    fun addElement(kind: Int) {
        val s = scene.selected?.settings ?: return
        val n = elementCount(s)
        if (n >= MAX_ELEMENTS) return
        val values = HashMap<String, Float>()
        values["ui.count"] = (n + 1).toFloat()
        values[BarLayout.key("el.kind", n)] = kind.toFloat()
        if (kind == 4) values[BarLayout.key("el.h", n)] = 4f // text a bit bigger to start with
        editSelected { it.withNums(values) }
        selectedBar = n
    }

    fun duplicateElement(i: Int) {
        val s = scene.selected?.settings ?: return
        val n = elementCount(s)
        if (i !in 0 until n || n >= MAX_ELEMENTS) return
        val x = s.num(BarLayout.key("el.x", i))
        val y = s.num(BarLayout.key("el.y", i))
        editSelected {
            it.copyIndex(i, n).withNums(
                mapOf("ui.count" to (n + 1).toFloat(), BarLayout.key("el.x", n) to x + 2f, BarLayout.key("el.y", n) to y + 4f)
            )
        }
        selectedBar = n
    }

    fun deleteElement(i: Int) {
        val s = scene.selected?.settings ?: return
        val n = elementCount(s)
        if (i !in 0 until n) return
        editSelected {
            it.remapIndices { idx -> if (idx == i) null else if (idx > i) idx - 1 else idx }
                .withNum("ui.count", (n - 1).toFloat())
        }
        selectedBar = (i - 1).coerceAtLeast(0)
    }

    /** +1 draws element [i] in front of the next one, -1 behind the previous one. */
    fun moveElement(i: Int, delta: Int) {
        val s = scene.selected?.settings ?: return
        val j = i + delta
        if (i !in 0 until elementCount(s) || j !in 0 until elementCount(s)) return
        editSelected { it.remapIndices { idx -> if (idx == i) j else if (idx == j) i else idx } }
        selectedBar = j
    }

    // ---- Auto-split: turn every separate part of the screenshot into a reacting piece ----

    var splitting by mutableStateOf(false)
        private set
    var splitNote by mutableStateOf<String?>(null)
        private set

    /**
     * Finds the icons, dots and words in the reference screenshot and makes one "Piece of screenshot" for each.
     * Earlier pieces are replaced; other elements (icons, shapes, text) are kept.
     */
    fun autoSplitScreenshot() {
        val sel = scene.selected ?: return
        val s = sel.settings
        val img = ImageStore.get(s.image("ui.ref"))
        if (img == null) { splitNote = "Choose a screenshot first."; return }
        val bmp = img.asAndroidBitmap()
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        try {
            bmp.getPixels(px, 0, w, 0, 0, w, h)
        } catch (e: Exception) {
            splitNote = "Couldn't read the screenshot's pixels."
            return
        }
        val detail = s.num("ui.splitDetail")
        val join = s.num("ui.splitJoin")
        val id = sel.id
        splitting = true
        splitNote = "Looking for parts…"
        viewModelScope.launch(Dispatchers.Default) {
            val pieces = try { ScreenshotSplitter.split(px, w, h, detail, join) } catch (e: Throwable) { emptyList() }
            withContext(Dispatchers.Main) {
                splitting = false
                applyPieces(id, pieces)
            }
        }
    }

    private fun applyPieces(id: Int, pieces: List<ScreenshotSplitter.Piece>) {
        val ob = scene.objects.firstOrNull { it.id == id } ?: return
        if (pieces.isEmpty()) {
            splitNote = "No separate parts found. Try a higher Detail."
            return
        }
        var s = ob.settings
        // Drop earlier pieces and renumber the remaining elements.
        val n = elementCount(s)
        val keep = (0 until n).filter { s.choice(BarLayout.key("el.kind", it)) != 5 }
        val newIndex = HashMap<Int, Int>()
        keep.forEachIndexed { ni, oi -> newIndex[oi] = ni }
        s = s.remapIndices { newIndex[it] }
        val first = keep.size
        val room = (MAX_ELEMENTS - first).coerceAtLeast(0)
        val list = pieces.take(room)
        // Bass on the left, treble on the right, like the Samsung template.
        val rank = list.indices.sortedBy { list[it].centerX }
        val freqOf = HashMap<Int, Float>()
        rank.forEachIndexed { r, idx -> freqOf[idx] = if (list.size > 1) 3f + 92f * r / (list.size - 1) else 50f }
        val nums = HashMap<String, Float>()
        val colors = HashMap<String, Int>()
        list.forEachIndexed { k, p ->
            val i = first + k
            fun key(name: String) = BarLayout.key(name, i)
            nums[key("el.kind")] = 5f
            nums[key("el.cropL")] = p.left
            nums[key("el.cropT")] = p.top
            nums[key("el.cropR")] = p.right
            nums[key("el.cropB")] = p.bottom
            nums[key("el.cover")] = 1f
            nums[key("el.follow")] = 5f
            nums[key("el.freq")] = freqOf[k] ?: 50f
            nums[key("el.pulse")] = 0.3f
            nums[key("el.beat")] = 0.15f
            colors[key("el.coverColor")] = p.coverArgb
        }
        nums["ui.count"] = (first + list.size).toFloat()
        s = s.withNums(nums).copy(colors = s.colors + colors)
        val updated = s
        changed(scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(settings = updated) else it }))
        selectedBar = first
        splitNote = "Made ${list.size} reacting pieces, bass on the left to treble on the right."
    }

    /** Makes the frame the same shape as the reference screenshot, so the screenshot isn't stretched. */
    fun matchFrameToScreenshot() {
        val s = scene.selected?.settings ?: return
        val img = ImageStore.get(s.image("ui.ref")) ?: return
        val aspect = (img.height.toFloat() / img.width * 100f).coerceIn(1f, 300f)
        editSelected { it.withNum("ui.aspect", aspect) }
    }

    // ---- Single bars ----

    fun selectBar(index: Int) {
        val s = scene.selected?.settings ?: return
        selectedBar = index.coerceIn(0, BarLayout.count(s) - 1)
    }

    /** Makes bar [index] follow the group settings again (and go back to its automatic place). */
    fun resetBar(index: Int) = changed(edit("", scene.selectedId) { it.withoutBar(index) })

    /** Every bar follows the group settings again. */
    fun resetAllBars() = changed(edit("", scene.selectedId) { s ->
        s.copy(
            nums = s.nums.filterKeys { !it.contains('#') },
            colors = s.colors.filterKeys { !it.contains('#') },
            images = s.images.filterKeys { !it.contains('#') },
        )
    })

    /** Puts every free bar back into the automatic even row. */
    fun rowAllBars() = changed(edit("", scene.selectedId) { s ->
        s.withoutNums(s.nums.keys.filter { it.startsWith("fb.x#") || it.startsWith("fb.y#") })
    })

    // ---- On-screen editing ----

    fun startEditMode() { editMode = true }
    fun stopEditMode() { editMode = false; drag = null }

    /** A tap in edit mode selects what is under the finger. */
    fun tapAt(x: Float, y: Float) {
        val hit = renderer.hitTest(scene, x, y, selectedBar) ?: return
        selectHit(hit)
    }

    fun dragStart(x: Float, y: Float) {
        val hit = renderer.hitTest(scene, x, y, selectedBar)
        drag = hit
        if (hit != null) selectHit(hit)
    }

    fun dragEnd() { drag = null }

    private fun selectHit(hit: Hit) {
        if (hit.id != scene.selectedId) {
            selectedBar = 0
            changed(scene.copy(selectedId = hit.id))
        }
        if (hit is Hit.FreeBar) selectedBar = hit.bar
        if (hit is Hit.UiElement) selectedBar = hit.element
        if (hit is Hit.PieceCorner) selectedBar = hit.element
    }

    /** Moves what was grabbed by a finger movement of ([dx], [dy]) pixels. */
    fun dragBy(dx: Float, dy: Float) {
        val hit = drag ?: return
        val px = dx / renderer.canvasW * 100f
        val py = dy / renderer.canvasH * 100f
        val ob = scene.objects.firstOrNull { it.id == hit.id } ?: return
        val s = ob.settings
        val updates = HashMap<String, Float>()
        fun move(key: String, base: Float, delta: Float) {
            val p = Registry.paramFor(key) as? Param.Num
            updates[key] = if (p == null) base + delta else (base + delta).coerceIn(p.min, p.max)
        }
        when (hit) {
            is Hit.StarCenter -> {
                move("star.x", s.num("star.x"), px)
                move("star.y", s.num("star.y"), py)
            }
            is Hit.BoxCorner -> {
                val k = BarLayout.CORNER_KEYS[hit.corner]
                move("${k}x", s.num("${k}x"), px)
                move("${k}y", s.num("${k}y"), py)
            }
            is Hit.BoxBody -> {
                // Shift the whole box, but only as far as every corner can go, so its shape is kept.
                var ax = px
                var ay = py
                for (k in BarLayout.CORNER_KEYS) {
                    ax = (s.num("${k}x") + ax).coerceIn(-50f, 150f) - s.num("${k}x")
                    ay = (s.num("${k}y") + ay).coerceIn(-50f, 150f) - s.num("${k}y")
                }
                for (k in BarLayout.CORNER_KEYS) {
                    updates["${k}x"] = s.num("${k}x") + ax
                    updates["${k}y"] = s.num("${k}y") + ay
                }
            }
            is Hit.UiElement -> {
                val i = hit.element
                val g = renderer.uiFrame(s)
                val d = g.unrotateDelta(dx, dy)
                if (s.choice(BarLayout.key("el.kind", i)) == 5) {
                    // Dragging a piece moves the cut-out box over the screenshot (its size stays the same).
                    val keys = listOf("el.cropL", "el.cropR", "el.cropT", "el.cropB").map { BarLayout.key(it, i) }
                    var mx = d.x / max(1f, g.w) * 100f
                    var my = d.y / max(1f, g.h) * 100f
                    mx = mx.coerceIn(-min(s.num(keys[0]), s.num(keys[1])), 100f - max(s.num(keys[0]), s.num(keys[1])))
                    my = my.coerceIn(-min(s.num(keys[2]), s.num(keys[3])), 100f - max(s.num(keys[2]), s.num(keys[3])))
                    updates[keys[0]] = s.num(keys[0]) + mx
                    updates[keys[1]] = s.num(keys[1]) + mx
                    updates[keys[2]] = s.num(keys[2]) + my
                    updates[keys[3]] = s.num(keys[3]) + my
                } else {
                    move(BarLayout.key("el.x", i), s.num(BarLayout.key("el.x", i)), d.x / max(1f, g.w) * 100f)
                    move(BarLayout.key("el.y", i), s.num(BarLayout.key("el.y", i)), d.y / max(1f, g.h) * 100f)
                }
            }
            is Hit.PieceCorner -> {
                // Dragging a corner of a piece resizes its cut-out box.
                val i = hit.element
                val g = renderer.uiFrame(s)
                val d = g.unrotateDelta(dx, dy)
                val mx = d.x / max(1f, g.w) * 100f
                val my = d.y / max(1f, g.h) * 100f
                val xKey = BarLayout.key(if (hit.corner == 0 || hit.corner == 3) "el.cropL" else "el.cropR", i)
                val yKey = BarLayout.key(if (hit.corner <= 1) "el.cropT" else "el.cropB", i)
                move(xKey, s.num(xKey), mx)
                move(yKey, s.num(yKey), my)
            }
            is Hit.UiFrame -> {
                move("ui.x", s.num("ui.x"), px)
                move("ui.y", s.num("ui.y"), py)
            }
            is Hit.FreeBar -> {
                val n = BarLayout.count(s)
                move("fb.x#${hit.bar}", BarLayout.x(s, hit.bar, n), px)
                move("fb.y#${hit.bar}", BarLayout.y(s, hit.bar), py)
            }
        }
        changed(scene.copy(objects = scene.objects.map {
            if (it.id == ob.id) it.copy(settings = it.settings.withNums(updates)) else it
        }))
    }

    private fun add(type: Mode, base: String, preset: Map<String, Float>) {
        val id = scene.nextId
        val obj = SceneObject(id, "$base $id", true, Settings(type, nums = preset))
        changed(scene.copy(objects = scene.objects + obj, selectedId = id, nextId = id + 1))
    }

    fun deleteSelected() {
        val id = scene.selectedId
        val rest = scene.objects.filter { it.id != id }
        changed(scene.copy(objects = rest, selectedId = rest.lastOrNull()?.id ?: 0))
    }

    fun duplicateSelected() {
        val src = scene.selected ?: return
        val id = scene.nextId
        val index = scene.objects.indexOfFirst { it.id == src.id }
        val list = scene.objects.toMutableList()
        list.add(index + 1, src.copy(id = id, name = "${src.name} copy"))
        changed(scene.copy(objects = list, selectedId = id, nextId = id + 1))
    }

    /** +1 draws the selected object in front of its neighbour, -1 behind it. */
    fun moveSelected(delta: Int) {
        val index = scene.objects.indexOfFirst { it.id == scene.selectedId }
        if (index < 0) return
        val to = index + delta
        if (to !in scene.objects.indices) return
        val list = scene.objects.toMutableList()
        val item = list.removeAt(index)
        list.add(to, item)
        changed(scene.copy(objects = list))
    }

    fun toggleVisible(id: Int) =
        changed(scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(visible = !it.visible) else it }))

    fun resetSelected() {
        val sel = scene.selected ?: return
        changed(scene.copy(objects = scene.objects.map {
            // a Bars object keeps its layout mode (box or free) when reset
            val keep = if (sel.settings.mode == Mode.BARS) mapOf("bars.layout" to sel.settings.num("bars.layout")) else emptyMap()
            if (it.id == sel.id) it.copy(settings = Settings(sel.settings.mode, nums = keep)) else it
        }))
    }

    /** Resets the background but keeps the audio-level contrast, which lives in the same settings. */
    fun resetBackground() = changed(scene.copy(
        background = Settings(nums = scene.background.nums.filterKeys { it == "bg.contrast" })
    ))

    fun importImage(key: String, uri: Uri) {
        val app = getApplication<Application>()
        val targetId = scene.selectedId
        imageError = null
        viewModelScope.launch(Dispatchers.IO) {
            val path = try {
                ImageStore.import(app, uri, key)
            } catch (e: Throwable) {
                null
            }
            withContext(Dispatchers.Main) {
                if (path == null) {
                    imageError = "Couldn't read that image. Try a PNG, JPG or WebP file."
                } else {
                    changed(edit(key, targetId) { it.withImage(key, path) })
                    if (path !in scene.imagePaths()) ImageStore.delete(path)
                }
            }
        }
    }

    // ---- Capturing audio from other apps ----

    fun createCaptureIntent(): Intent =
        getApplication<Application>().getSystemService(MediaProjectionManager::class.java)
            .createScreenCaptureIntent()

    fun startCapture(resultCode: Int, data: Intent) {
        player.pause()
        localNote = null
        val app = getApplication<Application>()
        val intent = Intent(app, CaptureService::class.java)
            .setAction(CaptureService.ACTION_START)
            .putExtra(CaptureService.EXTRA_CODE, resultCode)
            .putExtra(CaptureService.EXTRA_DATA, data)
        app.startForegroundService(intent)
    }

    fun stopCapture() {
        val app = getApplication<Application>()
        app.stopService(Intent(app, CaptureService::class.java))
    }

    fun reportCaptureProblem(text: String) {
        localNote = text
        captureNote = text
        captureNoteIsError = true
    }

    // ---- Per-frame update ----

    fun tick(dt: Float) {
        val cap = CaptureHub.isCapturing
        val feed: AudioFeed = if (cap) CaptureHub else player
        val bg = scene.background
        analyzer.levelContrast = bg.num("bg.contrast")
        val a = analysis
        if (!cap && a != null) {
            // An analyzed file: read the levels for the exact moment being heard (shifted by the timing slider).
            analyzer.fixedPeaks = if (bg.choice("bg.levelScale") == 1) a.peaks else null
            a.valuesAt(player.positionSec + bg.num("bg.timing") / 1000.0, frameBuffer)
            analyzer.updateFromFrame(frameBuffer, player.isPlaying, dt)
        } else {
            analyzer.fixedPeaks = null
            analyzer.update(feed, dt)
        }

        // Loop: start the song again when it ends.
        val uri = currentUri
        if (!cap && uri != null && player.isFinished && player.error == null && bg.flag("bg.loop")) {
            player.start(uri)
        }
        renderer.update(scene, analyzer, dt)

        if (cap && player.isPlaying) player.pause() // never play a file and capture at the same time
        val playing = player.isPlaying
        if (playing != isPlaying) isPlaying = playing
        if (cap != capturing) capturing = cap

        ticks++
        if (ticks % 10 == 0) {
            positionMs = player.positionMs
            durationMs = player.durationMs
            val e = player.error
            if (e != errorText) errorText = e

            val hubError = CaptureHub.error
            val note: String?
            val isError: Boolean
            when {
                hubError != null -> { note = hubError; isError = true }
                localNote != null -> { note = localNote; isError = true }
                cap && CaptureHub.silentMs() > 4000 -> {
                    note = "No sound heard yet. Start playing music in another app. " +
                        "Some apps and protected (DRM) content can't be captured."
                    isError = false
                }
                cap -> {
                    note = "Capturing other apps. Switch to a music or video app and play something."
                    isError = false
                }
                else -> { note = null; isError = false }
            }
            if (note != captureNote) captureNote = note
            if (isError != captureNoteIsError) captureNoteIsError = isError
        }
        frameTick.intValue = ticks
    }

    private fun queryName(uri: Uri): String? =
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment

    override fun onCleared() {
        handler.removeCallbacks(saveRunnable)
        SettingsStore.save(getApplication<Application>(), scene)
        player.stop()
        analysisJob++
        analysisExecutor.shutdown()
    }
}
