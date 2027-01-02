package dev.glasscut.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.File

private val NEEDED = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

/** Record yourself while the script scrolls past; the recording becomes a new project. */
@Composable
fun Teleprompter(vm: EditorViewModel, close: () -> Unit) {
    val context = LocalContext.current
    fun granted() = NEEDED.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var allowed by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = granted()
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(NEEDED) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (allowed) Recorder(vm, close) else {
            TopBar(close) {}
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Button({ ask.launch(NEEDED) }) { Text("Allow camera and microphone") }
            }
        }
    }
}

@Composable
private fun TopBar(close: () -> Unit, end: @Composable () -> Unit) = Box(Modifier.fillMaxWidth().height(48.dp)) {
    IconButton(close, Modifier.align(Alignment.CenterStart).testTag("prompterBack")) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
    }
    Text("Teleprompter", Modifier.align(Alignment.Center), fontWeight = FontWeight.Bold)
    Box(Modifier.align(Alignment.CenterEnd)) { end() }
}

@Composable
private fun ColumnScope.Recorder(vm: EditorViewModel, close: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val saved = remember { context.getSharedPreferences("prompter", Context.MODE_PRIVATE) }
    var script by remember { mutableStateOf(saved.getString("script", "") ?: "") }
    var speed by remember { mutableStateOf(saved.getFloat("speed", 40f)) }
    var size by remember { mutableStateOf(saved.getFloat("size", 28f)) }
    var ready by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(true) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var seconds by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf<String?>(null) }
    val controller = remember {
        LifecycleCameraController(context).apply { setEnabledUseCases(CameraController.VIDEO_CAPTURE) }
    }
    DisposableEffect(controller) {
        controller.bindToLifecycle(owner)
        controller.initializationFuture.addListener({
            if (!controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) front = false
            ready = true
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            recording?.stop()
            controller.unbind()
            view.keepScreenOn = false
        }
    }
    LaunchedEffect(ready, front) {
        if (ready) {
            controller.cameraSelector =
                if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        }
    }
    val scroll = rememberScrollState()
    val rolling = recording != null
    LaunchedEffect(rolling) {
        if (!rolling) return@LaunchedEffect
        scroll.scrollTo(0)
        seconds = 0
        val began = SystemClock.elapsedRealtime()
        var last = began
        var left = 0f
        while (true) {
            delay(50)
            // Measured by the real clock, so a slow phone scrolls at the same speed. Speed is in dp a second.
            val now = SystemClock.elapsedRealtime()
            left += speed * view.resources.displayMetrics.density * (now - last) / 1000
            last = now
            left -= scroll.scrollBy(left)
            seconds = ((now - began) / 1000).toInt()
        }
    }

    fun stop() {
        recording?.stop()
    }

    fun start() {
        val file = File(context.filesDir, "prompter_${System.currentTimeMillis()}.mp4")
        failed = null
        view.keepScreenOn = true
        recording = controller.startRecording(
            FileOutputOptions.Builder(file).build(),
            AudioConfig.create(true),
            ContextCompat.getMainExecutor(context),
        ) { event ->
            if (event is VideoRecordEvent.Finalize) {
                recording = null
                view.keepScreenOn = false
                if (file.length() > 0 && !event.hasError()) vm.import(listOf(Uri.fromFile(file)), close)
                else {
                    file.delete()
                    failed = "Recording failed (code ${event.error})"
                }
            }
        }
    }

    BackHandler { if (rolling) stop() else close() }
    TopBar({ if (rolling) stop() else close() }) {
        IconButton({ front = !front }, Modifier.testTag("prompterFlip"), enabled = ready && !rolling) {
            Icon(Icons.Filled.Cameraswitch, "Switch camera")
        }
    }
    Box(Modifier.fillMaxWidth().weight(1f)) {
        AndroidView({
            PreviewView(it).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                this.controller = controller
            }
        }, Modifier.fillMaxSize().testTag("prompterCamera"))
        if (script.isNotBlank()) {
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.55f).background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 16.dp).verticalScroll(scroll).testTag("prompterScroll"),
            ) {
                Text(
                    script, Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 240.dp),
                    fontSize = size.sp, lineHeight = (size * 1.35f).sp, textAlign = TextAlign.Center,
                )
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().glass(20).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!rolling) {
            OutlinedTextField(
                script, { script = it; saved.edit().putString("script", it).apply() },
                Modifier.fillMaxWidth().testTag("prompterScript"), label = { Text("Your script") }, maxLines = 3,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Speed", Modifier.width(52.dp), fontSize = 12.sp)
                Slider(
                    speed, { speed = it; saved.edit().putFloat("speed", it).apply() },
                    Modifier.weight(1f).testTag("prompterSpeed"), valueRange = 10f..120f,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Size", Modifier.width(52.dp), fontSize = 12.sp)
                Slider(
                    size, { size = it; saved.edit().putFloat("size", it).apply() },
                    Modifier.weight(1f).testTag("prompterSize"), valueRange = 16f..48f,
                )
            }
        } else Text("%d:%02d".format(seconds / 60, seconds % 60), Modifier.testTag("prompterTime"))
        failed?.let { Text(it, fontSize = 13.sp) }
        Button(
            { if (rolling) stop() else start() },
            Modifier.fillMaxWidth().testTag("prompterRecord"), enabled = ready && !vm.busy,
        ) { Text(if (rolling) "Stop" else "Record") }
    }
}
