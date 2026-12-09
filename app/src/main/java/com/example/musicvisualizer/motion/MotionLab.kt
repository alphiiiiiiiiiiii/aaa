package com.example.musicvisualizer.motion

import android.content.Context
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Motion lab: plays a [MotionScene] on screen with its own clock (0..duration, looping), feeds it the music,
 * and keeps the numbers for the Debug overlay. Lives in the ViewModel so it survives screen rotation.
 */
class MotionLab {
    /** Which entry of [Scenes.all] is loaded. */
    var sceneIndex by mutableStateOf(0)
        private set
    var scene: ClipScene by mutableStateOf(Scenes.all[0].build())
        private set
    val audio = MotionAudio()
    val timer = EngineTimer()
    /** Bumped when clips are hidden/shown/soloed, so the timeline redraws. */
    val clipsVersion = mutableIntStateOf(0)

    fun selectScene(i: Int) {
        sceneIndex = i
        scene = Scenes.all[i].build()
        seek(0.0)
    }

    fun toggleVisible(c: Clip) { c.visible = !c.visible; scene.reset(); clipsVersion.intValue++ }
    fun toggleSolo(c: Clip) { scene.solo = if (scene.solo === c) null else c; scene.reset(); clipsVersion.intValue++ }
    fun showAll() { scene.clips.forEach { it.visible = true }; scene.solo = null; scene.reset(); clipsVersion.intValue++ }

    /** Scene time in seconds. */
    var t = 0.0
        private set
    var playing by mutableStateOf(true)
    /** Bumped every frame so the preview redraws. */
    val frame = mutableIntStateOf(0)
    /** For the timeline slider (updated a few times a second, not every frame). */
    var shownTime by mutableStateOf(0f)

    var showDebug by mutableStateOf(false)
    var showUi by mutableStateOf(true)
    var exportProgress by mutableStateOf<Float?>(null)
    var exportNote by mutableStateOf<String?>(null)

    /** Where in the song the scene starts (seconds); set when the lab opens. */
    var songStartSec = 0.0

    // ---- Debug overlay numbers ----
    var fps = 0f; private set
    var drawMs = 0f
    private var ticks = 0
    private var lastCpuMs = 0L
    private var lastWallMs = 0L
    var cpuPercent = 0f; private set
    var ramMb = 0f; private set
    var thermal = "?"; private set

    fun seek(to: Double) {
        t = to.coerceIn(0.0, scene.durationSec)
        scene.reset()
        shownTime = t.toFloat()
        frame.intValue++
    }

    /**
     * One display frame. [songTime] = exact scene time from the playing song (null = run our own clock).
     * [fill] puts the current music into [audio]. Returns true when the scene looped back to the start.
     */
    fun tick(dt: Float, songTime: Double?, fill: (MotionAudio, Double) -> Unit): Boolean {
        var looped = false
        fps = if (fps == 0f) 1f / dt else fps * 0.9f + (1f / dt) * 0.1f
        if (playing) {
            val next = songTime ?: (t + dt)
            if (next >= scene.durationSec || next < t - 0.5) {
                // Looped (or the song jumped back): start the simulation parts over.
                looped = next >= scene.durationSec
                t = if (looped) 0.0 else next
                scene.reset()
            } else t = next
            fill(audio, t)
            scene.step(t, dt, audio)
        } else {
            audio.beatHit = false
        }
        ticks++
        if (ticks % 6 == 0) shownTime = t.toFloat()
        frame.intValue++
        return looped
    }

    /** Refreshes RAM / CPU / heat about twice a second (cheap system calls). */
    fun sampleSystem(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWallMs < 500) return
        val cpu = Process.getElapsedCpuTime()
        if (lastWallMs != 0L) {
            val cores = Runtime.getRuntime().availableProcessors()
            cpuPercent = (cpu - lastCpuMs) * 100f / ((now - lastWallMs) * cores)
        }
        lastCpuMs = cpu; lastWallMs = now
        val rt = Runtime.getRuntime()
        ramMb = ((rt.totalMemory() - rt.freeMemory()) + Debug.getNativeHeapAllocatedSize()) / 1_048_576f
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        thermal = when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "cool"
            PowerManager.THERMAL_STATUS_LIGHT -> "warm"
            PowerManager.THERMAL_STATUS_MODERATE -> "hot"
            PowerManager.THERMAL_STATUS_SEVERE -> "very hot (throttling)"
            else -> "critical"
        }
    }
}
