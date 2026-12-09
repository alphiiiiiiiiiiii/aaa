@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.musicvisualizer

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun VisualizerScreen(vm: VisualizerViewModel) {
    val view = LocalView.current
    val density = LocalDensity.current
    LaunchedEffect(density) { vm.renderer.touchRadius = with(density) { 28.dp.toPx() } }
    var showControls by remember { mutableStateOf(true) }
    var pendingSlot by rememberSaveable { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openFile(uri)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val slot = pendingSlot
        if (uri != null && slot != null) vm.importImage(slot, uri)
        pendingSlot = null
    }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            vm.startCapture(result.resultCode, data)
        } else {
            vm.reportCaptureProblem("Screen-capture permission was declined, so other apps can't be captured.")
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            projectionLauncher.launch(vm.createCaptureIntent())
        } else {
            vm.reportCaptureProblem("Audio permission was declined, so other apps can't be captured.")
        }
    }

    // One tick per display frame drives the analyzer, the animation and the redraw.
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 1f / 60f else ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
                last = now
                vm.tick(dt)
            }
        }
    }

    DisposableEffect(vm.isPlaying, vm.capturing) {
        view.keepScreenOn = vm.isPlaying || vm.capturing
        onDispose { view.keepScreenOn = false }
    }

    val onPickImage: (String) -> Unit = { key ->
        pendingSlot = key
        imagePicker.launch(arrayOf("image/*"))
    }
    val onOpenFile: () -> Unit = { filePicker.launch(arrayOf("audio/*")) }
    val onToggleCapture: () -> Unit = {
        if (vm.capturing) {
            vm.stopCapture()
        } else {
            val perms = if (Build.VERSION.SDK_INT >= 33) {
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            } else {
                arrayOf(Manifest.permission.RECORD_AUDIO)
            }
            permissionLauncher.launch(perms)
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding()
    ) {
        val traceSession = vm.trace
        if (traceSession != null) {
            TraceEditor(vm, traceSession)
            return@BoxWithConstraints
        }

        // The visualizer always fills the whole screen; the panel floats on top of it.
        // Normally a tap hides/shows the panel. In edit mode a tap selects and a drag moves things instead.
        val editing = vm.editMode
        val gestures = if (editing) {
            Modifier
                .pointerInput("edit-tap") { detectTapGestures(onTap = { vm.tapAt(it.x, it.y) }) }
                .pointerInput("edit-drag") {
                    detectDragGestures(
                        onDragStart = { vm.dragStart(it.x, it.y) },
                        onDragEnd = { vm.dragEnd() },
                        onDragCancel = { vm.dragEnd() },
                        onDrag = { change, amount ->
                            change.consume()
                            vm.dragBy(amount.x, amount.y)
                        }
                    )
                }
        } else {
            Modifier.pointerInput("toggle-panel") { detectTapGestures(onTap = { showControls = !showControls }) }
        }
        Box(
            Modifier
                .fillMaxSize()
                .then(gestures)
        ) {
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                vm.frameTick.intValue // read so this canvas redraws every frame
                vm.renderer.draw(this, vm.scene, editing, vm.selectedBar)
            }
        }

        if (showControls) {
            val placement = if (maxWidth > maxHeight) {
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(380.dp)
                    .fillMaxHeight()
            } else {
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.55f)
            }
            Column(
                placement
                    .padding(8.dp)
                    .imePadding()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PanelStyle.PanelBg.copy(alpha = vm.scene.panelOpacity))
                    .border(1.dp, PanelStyle.Hairline, RoundedCornerShape(16.dp))
                    .pointerInput(Unit) { detectTapGestures(onTap = { }) }
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                PanelBody(vm, onOpenFile, onToggleCapture, onPickImage) {
                    vm.startEditMode()
                    showControls = false
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        if (editing) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(8.dp)
                    .clip(PanelStyle.Pill)
                    .background(PanelStyle.Raised.copy(alpha = 0.94f))
                    .border(1.dp, PanelStyle.ControlBorder, PanelStyle.Pill)
                    .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val what = vm.scene.selectedGroup?.name ?: vm.scene.selected?.name
                Text(
                    "Editing" + (what?.let { " · $it" } ?: "") + "   drag to move, tap to select",
                    color = PanelStyle.Text, fontSize = PanelStyle.Small
                )
                SmallButton(if (showControls) "Hide panel" else "Panel") { showControls = !showControls }
                SmallButton("Done", selected = true) { vm.stopEditMode(); showControls = true }
            }
        }
    }
}
