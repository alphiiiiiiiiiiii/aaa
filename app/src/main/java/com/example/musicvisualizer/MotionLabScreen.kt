package com.example.musicvisualizer

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.musicvisualizer.motion.Clip
import com.example.musicvisualizer.motion.MotionExporter
import com.example.musicvisualizer.motion.Scenes
import com.example.musicvisualizer.motion.Stage
import kotlin.math.roundToInt

private val SUB = Color(0xFFB8B8C0)

/**
 * Motion lab: the scene plays on a fixed 16:9 stage (1920 x 1080) that is scaled to fit, so rotating the tablet never
 * moves anything. Below it: transport, scene picker, and the Timeline with one row per object (hide / solo / seek).
 * Tap the picture to hide/show the controls.
 */
@Composable
fun MotionLabScreen(vm: VisualizerViewModel) {
    val lab = vm.lab
    val context = LocalContext.current
    val view = LocalView.current

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // One tick per display frame: clock, music, simulation.
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 1f / 60f else ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
                last = now
                val looped = lab.tick(dt, vm.labSongTime()) { audio, t ->
                    if (vm.isPlaying || vm.capturing) audio.copyFrom(vm.analyzer) else audio.synthetic(t)
                }
                if (looped) vm.labSeek(0.0) // put the song back at the scene's start too
                if (lab.showDebug) lab.sampleSystem(context)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .pointerInput(Unit) { detectTapGestures(onTap = { lab.showUi = !lab.showUi }) }
            ) {
                lab.frame.intValue // redraw every frame
                val timer = if (lab.showDebug) lab.timer.also { it.clear() } else null
                val t0 = System.nanoTime()
                drawIntoCanvas { c ->
                    val nc = c.nativeCanvas
                    nc.save()
                    Stage.fit(nc, size.width.toInt(), size.height.toInt())
                    lab.scene.draw(nc, lab.t, lab.audio, timer)
                    nc.restore()
                }
                lab.drawMs = lab.drawMs * 0.9f + (System.nanoTime() - t0) / 1_000_000f * 0.1f
            }
            if (lab.showDebug) DebugOverlay(vm, Modifier.align(Alignment.TopStart).padding(8.dp))
        }

        if (lab.showUi) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF15151B))
                    .padding(8.dp)
            ) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SmallButton("✕ Close") { vm.closeMotionLab() }
                    SmallButton(if (lab.playing) "Pause" else "Play") { vm.labTogglePlay() }
                    SmallButton("Restart") { vm.labSeek(0.0) }
                    Scenes.all.forEachIndexed { i, e ->
                        SmallButton((if (i == lab.sceneIndex) "● " else "") + e.title) { vm.labSelectScene(i) }
                    }
                    SmallButton(if (lab.showDebug) "Debug: on" else "Debug: off") { lab.showDebug = !lab.showDebug }
                    val p = lab.exportProgress
                    SmallButton(if (p != null) "Exporting ${(p * 100).roundToInt()}%" else "Export MP4", enabled = p == null) {
                        startExport(vm, context)
                    }
                }
                Text(musicNote(vm), color = SUB, fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("%.1f / %.0f s".format(lab.shownTime, lab.scene.durationSec), color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(end = 6.dp))
                    Slider(
                        value = lab.shownTime,
                        onValueChange = { vm.labSeek(it.toDouble()) },
                        valueRange = 0f..lab.scene.durationSec.toFloat(),
                        modifier = Modifier.weight(1f).height(28.dp)
                    )
                }
                Timeline(vm)
                lab.exportNote?.let { Text(it, color = SUB, fontSize = 11.sp) }
                CrashNote()
            }
        }
    }
}

/**
 * Timeline: one row per object (clip). Eye = hide/show, S = solo (see it alone), the bar shows when the object is
 * on screen; tap a bar to jump there. Rows read top-to-front: the last row is drawn on top.
 */
@Composable
private fun Timeline(vm: VisualizerViewModel) {
    val lab = vm.lab
    lab.clipsVersion.intValue
    var open by remember { mutableStateOf(true) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallButton(if (open) "Timeline ▾" else "Timeline ▸") { open = !open }
        val solo = lab.scene.solo
        Text(
            if (solo != null) "Solo: ${solo.name}  (tap S again to see everything)" else "${lab.scene.clips.size} objects",
            color = SUB, fontSize = 11.sp
        )
        SmallButton("Show all") { lab.showAll() }
    }
    if (!open) return
    Column(Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
        lab.scene.clips.forEach { clip -> ClipRow(vm, clip) }
    }
}

@Composable
private fun ClipRow(vm: VisualizerViewModel, clip: Clip) {
    val lab = vm.lab
    val dur = lab.scene.durationSec.toFloat()
    val soloed = lab.scene.solo === clip
    val dim = !clip.visible || (lab.scene.solo != null && !soloed)
    Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Chip(if (clip.visible) "👁" else "–", clip.visible) { lab.toggleVisible(clip) }
        Chip("S", soloed) { lab.toggleSolo(clip) }
        Column(Modifier.width(190.dp).padding(start = 4.dp)) {
            Text(clip.name, color = if (dim) Color(0xFF6E6E78) else Color.White, fontSize = 11.sp, maxLines = 1)
            Text(clip.engine, color = Color(0xFF7C7C88), fontSize = 8.sp, maxLines = 1)
        }
        Canvas(
            Modifier
                .weight(1f)
                .height(16.dp)
                .pointerInput(dur) { detectTapGestures(onTap = { vm.labSeek((it.x / size.width * dur).toDouble()) }) }
        ) {
            lab.frame.intValue // move the playhead
            drawRect(Color(0xFF24242C))
            val x0 = (clip.start.toFloat() / dur).coerceIn(0f, 1f) * size.width
            val x1 = (clip.end.toFloat() / dur).coerceIn(0f, 1f) * size.width
            drawRect(if (dim) Color(0xFF3A3A48) else Color(0xFF7E8CE0), Offset(x0, 2f), Size((x1 - x0).coerceAtLeast(2f), size.height - 4f))
            val px = (lab.t.toFloat() / dur).coerceIn(0f, 1f) * size.width
            drawLine(Color.White, Offset(px, 0f), Offset(px, size.height), strokeWidth = 2f)
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(end = 3.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (on) Color(0x6690CAF9) else Color(0x14FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = Color.White, fontSize = 10.sp) }
}

/** Shows the last crash (if the app crashed before), so it can be reported; "Clear" hides it. */
@Composable
private fun CrashNote() {
    val context = LocalContext.current
    var text by remember { mutableStateOf(com.example.musicvisualizer.motion.CrashLog.read(context)) }
    val t = text ?: return
    Column(Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x33FF5252)).padding(6.dp)) {
        Text("The app crashed last time. Screenshot this and send it to Claude:", color = Color.White, fontSize = 11.sp)
        Text(t, color = Color(0xFFFFCDD2), fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        SmallButton("Clear") { com.example.musicvisualizer.motion.CrashLog.clear(context); text = null }
    }
}

private fun musicNote(vm: VisualizerViewModel): String {
    val lab = vm.lab
    val want = lab.scene.songStartSec
    return when {
        vm.capturing -> "Music: captured from other apps"
        vm.fileName != null -> "Music: ${vm.fileName} from %d:%04.1f".format((lab.songStartSec / 60).toInt(), lab.songStartSec % 60) +
            if (want != null) "  (this scene is timed to its own song: open that song for the cuts to land on the music)" else ""
        want != null -> "Music: built-in test beat. This scene is timed to a song: open it on the main screen first, then come back."
        else -> "Music: built-in test beat (open a song on the main screen to use it)"
    }
}

@Composable
private fun DebugOverlay(vm: VisualizerViewModel, modifier: Modifier) {
    val lab = vm.lab
    lab.frame.intValue // refresh with the picture
    val lines = buildString {
        append("FPS %.0f   frame %.1f ms   draw %.1f ms\n".format(lab.fps, 1000f / lab.fps.coerceAtLeast(1f), lab.drawMs))
        append("RAM %.0f MB   CPU %.0f%%   heat: %s\n".format(lab.ramMb, lab.cpuPercent, lab.thermal))
        lab.timer.ms.forEach { (k, v) -> append("%-28s %.2f ms\n".format(k.take(28), v)) }
    }
    Text(
        lines, color = Color(0xFFB2FF59), fontSize = 10.sp, fontFamily = FontFamily.Monospace,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xAA000000)).padding(8.dp)
    )
}

private fun startExport(vm: VisualizerViewModel, context: android.content.Context) {
    val lab = vm.lab
    if (lab.exportProgress != null) return
    lab.exportProgress = 0f
    if (lab.playing) vm.labTogglePlay() // pause the preview (and song) so the export gets the whole CPU
    lab.exportNote = "Rendering 1920×1080, 30 fps… the preview is paused while it renders."
    val main = Handler(Looper.getMainLooper())
    val scene = Scenes.all[lab.sceneIndex].build().also { it.copyVisibility(lab.scene) }
    val analysis = if (vm.fileName != null && !vm.capturing) vm.songAnalysis else null
    val start = lab.songStartSec
    val app = context.applicationContext
    Thread {
        try {
            var lastShown = -1
            MotionExporter.export(app, scene, analysis, start) { p ->
                val pct = (p * 100).toInt()
                if (pct != lastShown) { lastShown = pct; main.post { lab.exportProgress = p } }
            }
            main.post {
                lab.exportProgress = null
                lab.exportNote = "Saved to Movies/MusicVisualizer. " + if (analysis != null)
                    "In KineMaster, put the song under it starting at %d:%04.1f so it lines up.".format((start / 60).toInt(), start % 60)
                else "It used the built-in test beat; open a song (and let it finish analyzing) to make it react to your music."
            }
        } catch (e: Throwable) {
            main.post { lab.exportProgress = null; lab.exportNote = "Export failed: ${e.message ?: e.javaClass.simpleName}" }
        }
    }.start()
}
