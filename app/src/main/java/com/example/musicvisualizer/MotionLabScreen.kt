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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.musicvisualizer.motion.MotionExporter
import com.example.musicvisualizer.motion.MotionToggles
import com.example.musicvisualizer.motion.DemoScene
import com.example.musicvisualizer.motion.copyFrom
import kotlin.math.roundToInt

/**
 * Motion lab: a full-screen preview of the 20-second demo scene that uses every motion engine.
 * Tap the picture to hide/show the controls. Engines can be switched off one by one to feel what each adds.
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

    Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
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
                lab.scene.draw(c.nativeCanvas, size.width.toInt(), size.height.toInt(), lab.t, lab.audio, timer)
            }
            lab.drawMs = lab.drawMs * 0.9f + (System.nanoTime() - t0) / 1_000_000f * 0.1f
        }

        if (lab.showDebug) DebugOverlay(vm, Modifier.align(Alignment.TopStart).padding(8.dp))

        if (lab.showUi) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xD90E0E12))
                    .padding(10.dp)
            ) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SmallButton("✕ Close lab") { vm.closeMotionLab() }
                    SmallButton(if (lab.playing) "Pause" else "Play") { vm.labTogglePlay() }
                    SmallButton("Restart") { vm.labSeek(0.0) }
                    SmallButton(if (lab.showDebug) "Debug: on" else "Debug: off") { lab.showDebug = !lab.showDebug }
                    val p = lab.exportProgress
                    SmallButton(if (p != null) "Exporting ${(p * 100).roundToInt()}%" else "Export MP4", enabled = p == null) {
                        startExport(vm, context)
                    }
                    Text(musicNote(vm), color = Color(0xFFB8B8C0), fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("%.1f s".format(lab.shownTime), color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                    Slider(
                        value = lab.shownTime,
                        onValueChange = { vm.labSeek(it.toDouble()) },
                        valueRange = 0f..lab.scene.durationSec.toFloat(),
                        modifier = Modifier.weight(1f)
                    )
                }
                ToggleRow(lab.toggles) { lab.frame.intValue++ }
                lab.exportNote?.let { Text(it, color = Color(0xFFB8B8C0), fontSize = 11.sp) }
            }
        }
    }
}

private fun musicNote(vm: VisualizerViewModel): String = when {
    vm.capturing -> "Music: captured from other apps"
    vm.fileName != null -> "Music: ${vm.fileName} from %.0f s".format(vm.lab.songStartSec)
    else -> "Music: built-in test beat (open a song on the main screen to use it)"
}

@Composable
private fun ToggleRow(tg: MotionToggles, changed: () -> Unit) {
    // Each chip switches one engine on/off.
    val items = listOf<Triple<String, () -> Boolean, (Boolean) -> Unit>>(
        Triple("Light rays", { tg.lightRays }, { tg.lightRays = it }),
        Triple("Particles", { tg.particles }, { tg.particles = it }),
        Triple("Physics", { tg.physics }, { tg.physics = it }),
        Triple("Waves", { tg.waves }, { tg.waves = it }),
        Triple("3D camera", { tg.camera3d }, { tg.camera3d = it }),
        Triple("Chaos", { tg.chaos }, { tg.chaos = it }),
        Triple("Text", { tg.text }, { tg.text = it }),
        Triple("Glow", { tg.glow }, { tg.glow = it }),
        Triple("Color grade", { tg.grade }, { tg.grade = it }),
        Triple("Film finish", { tg.film }, { tg.film = it }),
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (label, get, set) ->
            val on = get()
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (on) Color(0x6690CAF9) else Color(0x14FFFFFF))
                    .clickable { set(!on); changed() }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) { Text(label, color = if (on) Color.White else Color(0xFF8A8A92), fontSize = 12.sp) }
        }
    }
}

@Composable
private fun DebugOverlay(vm: VisualizerViewModel, modifier: Modifier) {
    val lab = vm.lab
    lab.frame.intValue // refresh with the picture
    val lines = buildString {
        append("FPS %.0f   frame %.1f ms   draw %.1f ms\n".format(lab.fps, 1000f / lab.fps.coerceAtLeast(1f), lab.drawMs))
        append("RAM %.0f MB   CPU %.0f%%   heat: %s\n".format(lab.ramMb, lab.cpuPercent, lab.thermal))
        lab.timer.ms.forEach { (k, v) -> append("%-30s %.2f ms\n".format(k, v)) }
    }
    Text(
        lines, color = Color(0xFFB2FF59), fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xAA000000)).padding(8.dp)
    )
}

private fun startExport(vm: VisualizerViewModel, context: android.content.Context) {
    val lab = vm.lab
    if (lab.exportProgress != null) return
    lab.exportProgress = 0f
    lab.exportNote = "Rendering 1920×1080, 30 fps… you can keep watching, but it renders faster if you pause."
    val main = Handler(Looper.getMainLooper())
    val toggles = MotionToggles().also { it.copyFrom(lab.toggles) }
    val analysis = if (vm.fileName != null && !vm.capturing) vm.songAnalysis else null
    val start = lab.songStartSec
    val app = context.applicationContext
    Thread {
        try {
            var lastShown = -1
            MotionExporter.export(app, DemoScene(toggles), analysis, start) { p ->
                val pct = (p * 100).toInt()
                if (pct != lastShown) { lastShown = pct; main.post { lab.exportProgress = p } }
            }
            main.post {
                lab.exportProgress = null
                lab.exportNote = "Saved to Movies/MusicVisualizer. " + if (analysis != null)
                    "In KineMaster, put the song under it starting at %.1f s so it lines up.".format(start)
                else "It used the built-in test beat; open and analyze a song first to make it react to your music."
            }
        } catch (e: Throwable) {
            main.post { lab.exportProgress = null; lab.exportNote = "Export failed: ${e.message ?: e.javaClass.simpleName}" }
        }
    }.start()
}
