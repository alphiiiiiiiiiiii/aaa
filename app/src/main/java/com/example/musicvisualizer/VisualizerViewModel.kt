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

/** The image-picker slot that opens a picture in the Trace tool instead of setting an object's image. */
const val TRACE_SLOT = "trace.src"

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

    fun openFile(uri: Uri) {
        stopCapture()
        currentUri = uri
        fileName = queryName(uri)
        errorText = null
        positionMs = 0L
        player.start(uri)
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
        changed(scene.copy(selectedId = id, selectedGroupId = 0))
    }

    fun addSun() = add(Mode.STAR, "Sun", Registry.sunPreset)
    fun addBoxBars() = add(Mode.BARS, "Box bars", emptyMap())

    private fun addSettings(base: String, settings: Settings) {
        val id = scene.nextId
        val obj = SceneObject(id, "$base $id", true, settings)
        selectedBar = 0
        changed(scene.copy(objects = scene.objects + obj, selectedId = id, selectedGroupId = 0, nextId = id + 1))
    }

    // ---- Names and groups ----

    fun renameObject(id: Int, name: String) {
        val clean = name.trim().ifEmpty { return }
        changed(scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(name = clean) else it }))
    }

    fun renameGroup(id: Int, name: String) {
        val clean = name.trim().ifEmpty { return }
        changed(scene.copy(groups = scene.groups.map { if (it.id == id) it.copy(name = clean) else it }))
    }

    /** Objects ticked while choosing what goes into a new group; null when not choosing. */
    var groupPick by mutableStateOf<Set<Int>?>(null)
        private set

    fun startGroupPick() {
        groupPick = scene.selected?.let { setOf(it.id) } ?: emptySet()
    }

    fun cancelGroupPick() { groupPick = null }

    fun togglePick(id: Int) {
        val cur = groupPick ?: return
        groupPick = if (id in cur) cur - id else cur + id
    }

    /** Makes a group of the ticked objects. They move together to where the front-most of them was. */
    fun makeGroup() {
        val pick = groupPick ?: return
        groupPick = null
        if (pick.isEmpty()) return
        val gid = scene.nextId
        val members = scene.objects.filter { it.id in pick }.map { it.copy(groupId = gid) }
        val frontIndex = scene.objects.indexOfLast { it.id in pick }
        val before = scene.objects.take(frontIndex + 1).filter { it.id !in pick }
        val after = scene.objects.drop(frontIndex + 1)
        val list = before + members + after
        val used = list.map { it.groupId }.toSet()
        changed(
            scene.copy(
                objects = list,
                groups = scene.groups.filter { it.id in used } + SceneGroup(gid, "Group $gid"),
                selectedGroupId = gid,
                nextId = gid + 1
            )
        )
    }

    fun selectGroup(id: Int) = changed(scene.copy(selectedGroupId = id))

    fun ungroup(id: Int) = changed(
        scene.copy(
            objects = scene.objects.map { if (it.groupId == id) it.copy(groupId = 0) else it },
            groups = scene.groups.filter { it.id != id },
            selectedGroupId = 0
        )
    )

    fun toggleGroupVisible(id: Int) =
        changed(scene.copy(groups = scene.groups.map { if (it.id == id) it.copy(visible = !it.visible) else it }))

    fun deleteGroup(id: Int) {
        val rest = scene.objects.filter { it.groupId != id }
        changed(
            scene.copy(
                objects = rest, groups = scene.groups.filter { it.id != id }, selectedGroupId = 0,
                selectedId = if (rest.any { it.id == scene.selectedId }) scene.selectedId else (rest.lastOrNull()?.id ?: 0)
            )
        )
    }

    /** Copies the whole group (a new group with copies of every member) just in front of it. */
    fun duplicateGroup(id: Int) {
        val g = scene.group(id) ?: return
        var next = scene.nextId
        val gid = next++
        val copies = scene.members(id).map { it.copy(id = next++, groupId = gid) }
        val last = scene.objects.indexOfLast { it.groupId == id }
        val list = scene.objects.toMutableList()
        list.addAll(last + 1, copies)
        changed(
            scene.copy(
                objects = list, groups = scene.groups + SceneGroup(gid, "${g.name} copy", g.visible),
                selectedGroupId = gid, nextId = next
            )
        )
    }

    /**
     * Layers as moving units: a whole group, or one ungrouped object. Inside a group, members move among
     * themselves only, so groups always stay together.
     */
    private fun moveUnit(ids: Set<Int>, delta: Int) {
        val objs = scene.objects
        val first = objs.indexOfFirst { it.id in ids }
        val last = objs.indexOfLast { it.id in ids }
        if (first < 0) return
        val inGroup = ids.size == 1 && objs[first].groupId != 0
        val neighbourIndex = if (delta > 0) last + 1 else first - 1
        if (neighbourIndex !in objs.indices) return
        val neighbour = objs[neighbourIndex]
        if (inGroup && neighbour.groupId != objs[first].groupId) return
        // the neighbour unit: its whole group, unless we move inside a group
        val nIds = if (!inGroup && neighbour.groupId != 0) {
            objs.filter { it.groupId == neighbour.groupId }.map { it.id }.toSet()
        } else setOf(neighbour.id)
        val block = objs.subList(first, last + 1)
        val nFirst = objs.indexOfFirst { it.id in nIds }
        val nLast = objs.indexOfLast { it.id in nIds }
        val nBlock = objs.subList(nFirst, nLast + 1)
        val list = if (delta > 0) {
            objs.take(first) + nBlock + block + objs.drop(nLast + 1)
        } else {
            objs.take(nFirst) + block + nBlock + objs.drop(last + 1)
        }
        changed(scene.copy(objects = list))
    }

    fun moveGroup(id: Int, delta: Int) = moveUnit(scene.members(id).map { it.id }.toSet(), delta)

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
    fun stopEditMode() { editMode = false; drag = null; dragGroup = 0 }

    /** The group being dragged as a whole (when a group is selected and one of its members is grabbed). */
    private var dragGroup = 0

    private fun groupOfHit(hit: Hit): Int {
        val g = scene.selectedGroupId
        return if (g != 0 && scene.objects.any { it.id == hit.id && it.groupId == g }) g else 0
    }

    /** A tap in edit mode selects what is under the finger. */
    fun tapAt(x: Float, y: Float) {
        val hit = renderer.hitTest(scene, x, y, selectedBar) ?: return
        if (groupOfHit(hit) != 0) return // the group stays selected
        selectHit(hit)
    }

    fun dragStart(x: Float, y: Float) {
        val hit = renderer.hitTest(scene, x, y, selectedBar)
        drag = hit
        dragGroup = if (hit != null) groupOfHit(hit) else 0
        if (hit != null && dragGroup == 0) selectHit(hit)
    }

    fun dragEnd() { drag = null; dragGroup = 0 }

    private fun selectHit(hit: Hit) {
        if (hit.id != scene.selectedId || scene.selectedGroupId != 0) {
            selectedBar = 0
            changed(scene.copy(selectedId = hit.id, selectedGroupId = 0))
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
        if (dragGroup != 0) {
            // Move every member of the selected group together.
            changed(scene.copy(objects = scene.objects.map {
                if (it.groupId == dragGroup) it.copy(settings = it.settings.withNums(Placement.offset(it.settings, px, py))) else it
            }))
            return
        }
        val ob = scene.objects.firstOrNull { it.id == hit.id } ?: return
        val s = ob.settings
        val updates = HashMap<String, Float>()
        fun move(key: String, base: Float, delta: Float) {
            val p = Registry.paramFor(key) as? Param.Num
            updates[key] = if (p == null) base + delta else (base + delta).coerceIn(p.min, p.max)
        }
        when (hit) {
            is Hit.StarCenter, is Hit.BoxBody, is Hit.UiFrame -> updates.putAll(Placement.offset(s, px, py))
            is Hit.BoxCorner -> {
                val k = BarLayout.CORNER_KEYS[hit.corner]
                move("${k}x", s.num("${k}x"), px)
                move("${k}y", s.num("${k}y"), py)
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

    private fun add(type: Mode, base: String, preset: Map<String, Float>) =
        addSettings(base, Settings(type, nums = preset))

    fun deleteSelected() {
        val id = scene.selectedId
        val rest = scene.objects.filter { it.id != id }
        val used = rest.map { it.groupId }.toSet()
        changed(scene.copy(objects = rest, groups = scene.groups.filter { it.id in used }, selectedId = rest.lastOrNull()?.id ?: 0))
    }

    fun duplicateSelected() {
        val src = scene.selected ?: return
        val id = scene.nextId
        val index = scene.objects.indexOfFirst { it.id == src.id }
        val list = scene.objects.toMutableList()
        list.add(index + 1, src.copy(id = id, name = "${src.name} copy")) // stays in the same group
        changed(scene.copy(objects = list, selectedId = id, nextId = id + 1))
    }

    /** +1 draws the selected object in front of its neighbour, -1 behind it. */
    fun moveSelected(delta: Int) = moveUnit(setOf(scene.selectedId), delta)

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
        if (key == TRACE_SLOT) {
            imageError = null
            viewModelScope.launch(Dispatchers.IO) {
                val path = try { ImageStore.import(app, uri, key) } catch (e: Throwable) { null }
                withContext(Dispatchers.Main) {
                    if (path == null) imageError = "Couldn't read that image. Try a PNG, JPG or WebP file." else startTrace(path)
                }
            }
            return
        }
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

    // ---- Trace tool: trace a thing in a screenshot, snap to its edge, add it as an object ----

    /** The picture being traced, or null when the Trace tool is closed. */
    var trace by mutableStateOf<TraceSession?>(null)
        private set
    var traceBusy by mutableStateOf(false)
        private set
    var traceNote by mutableStateOf("")
        private set

    private fun startTrace(path: String) {
        traceNote = "Opening the picture…"
        viewModelScope.launch(Dispatchers.Default) {
            val session = try {
                val bmp = android.graphics.BitmapFactory.decodeFile(path)?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                if (bmp == null) null else {
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    TraceSession(path, bmp.width, bmp.height, px, bmp)
                }
            } catch (e: Throwable) { null }
            withContext(Dispatchers.Main) {
                if (session == null) {
                    ImageStore.delete(path)
                    imageError = "Couldn't open that picture for tracing."
                } else {
                    trace = session
                    traceNote = "Draw around the thing with the S Pen. Two fingers zoom and move."
                }
            }
        }
    }

    /** Trace tool settings: AI snap on/off and the colour tolerance used by the colour snap. Not saved. */
    var traceAi by mutableStateOf(true)
    var traceTolerance by mutableStateOf(30f)

    /** AI result for the current trace, kept so "Snap again" with brush fixes doesn't run the AI again. */
    private var aiConf: FloatArray? = null

    /** Snaps the trace ([xs], [ys] in picture pixels; null = the last one again) to the thing's edge. */
    fun traceSnap(xs: FloatArray?, ys: FloatArray?) {
        val t = trace ?: return
        if (traceBusy) return
        if (xs != null && ys != null) {
            if (xs.size < 8) { traceNote = "That line is too short. Draw all the way around the thing."; return }
            t.traceX = xs
            t.traceY = ys
            aiConf = null
        }
        val tx = t.traceX ?: run { traceNote = "Draw around the thing first."; return }
        val ty = t.traceY ?: return
        traceBusy = true
        traceNote = if (traceAi) "Finding the thing (AI)…" else "Finding the edge…"
        val labels = t.labels.copyOf()
        val cached = aiConf
        when {
            !traceAi -> colourSnap(t, tx, ty, labels, null)
            cached != null -> aiSnap(t, tx, ty, labels, cached)
            else -> {
                val box = OutlineSnapper.traceBox(tx, ty, t.w, t.h)
                AiSegmenter.segment(t.pixels, t.w, t.h, box[0], box[1], box[2], box[3]) { conf, why ->
                    if (trace !== t) { traceBusy = false; return@segment }
                    if (conf == null) colourSnap(t, tx, ty, labels, why) else {
                        aiConf = conf
                        aiSnap(t, tx, ty, labels, conf)
                    }
                }
            }
        }
    }

    private fun aiSnap(t: TraceSession, tx: FloatArray, ty: FloatArray, labels: ByteArray, conf: FloatArray) {
        viewModelScope.launch(Dispatchers.Default) {
            val mask = try { OutlineSnapper.fromConfidence(conf, t.w, t.h, tx, ty, labels) } catch (e: Throwable) { null }
            withContext(Dispatchers.Main) {
                if (mask == null) colourSnap(t, tx, ty, labels, "The AI found no thing inside the line; colour snap used.")
                else applySnap(t, mask, "Snapped (AI). Fix it with Add / Remove, then tap Add as object.")
            }
        }
    }

    private fun colourSnap(t: TraceSession, tx: FloatArray, ty: FloatArray, labels: ByteArray, why: String?) {
        val tol = traceTolerance
        viewModelScope.launch(Dispatchers.Default) {
            val mask = try { OutlineSnapper.snap(t.pixels, t.w, t.h, tx, ty, labels, tol) } catch (e: Throwable) { null }
            withContext(Dispatchers.Main) {
                if (mask == null) {
                    traceBusy = false
                    traceNote = "Couldn't find an edge. Try drawing a bit closer to the thing."
                } else {
                    applySnap(t, mask, (why?.let { "$it " } ?: "") + "Snapped by colour. Change Tolerance and Snap again if needed.")
                }
            }
        }
    }

    private fun applySnap(t: TraceSession, mask: ByteArray, note: String) {
        traceBusy = false
        if (trace !== t) return
        t.pushUndo()
        t.setMask(mask)
        traceNote = note
    }

    fun traceBrushStart() { trace?.pushUndo() }

    fun traceBrush(x0: Float, y0: Float, x1: Float, y1: Float, r: Float, add: Boolean) {
        trace?.brushLine(x0, y0, x1, y1, r, add)
    }

    fun traceUndo() { trace?.undo() }

    fun traceCancel() {
        val t = trace ?: return
        trace = null
        ImageStore.delete(t.srcPath)
    }

    /** Cuts the thing out as a transparent picture and adds it as a new object (a Star with that picture). */
    fun traceFinish() {
        val t = trace ?: return
        if (traceBusy) return
        traceBusy = true
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.Default) {
            val path = try { t.cutout()?.let { ImageStore.save(app, it, "cutout") } } catch (e: Throwable) { null }
            withContext(Dispatchers.Main) {
                traceBusy = false
                if (path == null) {
                    traceNote = "Nothing is selected yet. Draw around the thing first."
                    return@withContext
                }
                trace = null
                ImageStore.delete(t.srcPath)
                addSettings("Cutout", Settings(Mode.STAR, nums = Registry.cutoutPreset, images = mapOf("star.image" to path)))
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
