@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Intent
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.background
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    val editor: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GlassTheme { App(editor) } }
    }
}

@Composable
fun App(vm: EditorViewModel) {
    val haze = remember { HazeState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        if (it.isNotEmpty()) vm.import(it)
    }
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }

    Box(Modifier.fillMaxSize()) {
        GlassBackdrop(haze)
        CompositionLocalProvider(LocalHaze provides haze, LocalContentColor provides Color.White) {
            Box(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp)) {
                if (vm.timeline.clips.isEmpty() && vm.history.past.isEmpty()) Home(vm, pick) else Editor(vm, pick)
            }
        }
    }
}

@Composable
private fun Home(vm: EditorViewModel, pick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.glass(32).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("GlassCut", fontSize = 36.sp, fontWeight = FontWeight.Light)
            Spacer(Modifier.height(8.dp))
            Text("Open-source video editor", color = Color(0xFFBBBBBB))
            Spacer(Modifier.height(28.dp))
            Button(onClick = pick, modifier = Modifier.testTag("new")) {
                Icon(Icons.Filled.Add, null)
                Spacer(Modifier.width(8.dp))
                Text("New project")
            }
            val opener = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
                if (it != null) vm.importProject(it)
            }
            TextButton({ opener.launch("application/zip") }, Modifier.testTag("importProject")) {
                Text("Open project file")
            }
            vm.message?.let { Spacer(Modifier.height(12.dp)); Text(it) }
        }
        vm.drafts.forEachIndexed { i, draft ->
            Row(
                Modifier.fillMaxWidth().glass().clickable { vm.openDraft(draft) }
                    .padding(start = 16.dp, top = 8.dp, bottom = 8.dp).testTag("draft$i"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(draft.savedAt)))
                    Text(
                        "${draft.timeline.clips.size} clips, ${clock(draft.timeline.durationMs)}",
                        color = Color(0xFFBBBBBB), fontSize = 12.sp,
                    )
                }
                IconButton({ vm.deleteDraft(draft.id) }, Modifier.testTag("deleteDraft$i")) {
                    Icon(Icons.Filled.Delete, "Delete project")
                }
            }
        }
    }
}

@Composable
private fun Editor(vm: EditorViewModel, pick: () -> Unit) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    val song = remember { ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE } }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) vm.setMusic(it)
    }
    var playing by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(1) }
    val timeline = vm.timeline

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) =
                player.matchClip(vm.timeline, player.currentMediaItemIndex)
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release(); song.release() }
    }
    LaunchedEffect(timeline.music) {
        song.clearMediaItems()
        timeline.music?.let { song.setMediaItem(MediaItem.fromUri(it)); song.prepare() }
    }
    LaunchedEffect(playing) {
        if (playing && song.mediaItemCount > 0) {
            if (song.duration > 0) song.seekTo(vm.playheadMs % song.duration)
            song.play()
        } else song.pause()
    }
    LaunchedEffect(timeline) {
        player.pause()
        player.setMediaItems(timeline.clips.map { it.toMediaItem() })
        player.prepare()
        player.seekToTimeline(timeline, vm.playheadMs)
    }
    LaunchedEffect(playing) {
        while (playing) {
            val i = player.currentMediaItemIndex
            vm.timeline.clips.getOrNull(i)?.let {
                val source = it.startMs + player.currentPosition
                vm.playheadMs = vm.timeline.startOf(i) + it.localAt(source)
                val rate = PlaybackParameters(it.speedAt(source), it.pitch)
                if (player.playbackParameters != rate) player.playbackParameters = rate
                val quiet = if (it.soundFade) {
                    fadeDarkness(vm.playheadMs - vm.timeline.startOf(i), it.durationMs)
                } else 0f
                player.volume = if (it.muted) 0f else it.volume.coerceAtMost(1f) * (1f - quiet)
            }
            delay(33)
        }
    }
    val seek = { ms: Long ->
        player.pause()
        vm.playheadMs = ms
        player.seekToTimeline(vm.timeline, ms)
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().glass().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ player.pause(); vm.close() }, Modifier.testTag("home")) {
                Icon(Icons.Filled.Home, "Projects")
            }
            IconButton(vm::undo, Modifier.testTag("undo"), enabled = vm.history.past.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Filled.Undo, "Undo")
            }
            IconButton(vm::redo, Modifier.testTag("redo"), enabled = vm.history.future.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Filled.Redo, "Redo")
            }
            Spacer(Modifier.weight(1f))
            if (vm.exporting) CircularProgressIndicator(Modifier.size(24.dp).testTag("exporting"), strokeWidth = 2.dp)
            Button(
                onClick = { player.pause(); vm.exportVideo() },
                modifier = Modifier.padding(end = 4.dp).testTag("export"),
                enabled = timeline.clips.isNotEmpty() && !vm.exporting,
            ) { Text("Export") }
        }
        Box(Modifier.fillMaxWidth().weight(1f).glass().padding(8.dp)) {
            Preview(player, timeline, vm.playheadMs, Modifier.fillMaxSize())
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("busy"))
        vm.message?.let { message ->
            Row(Modifier.fillMaxWidth().glass(12).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(message, Modifier.weight(1f).padding(vertical = 10.dp).testTag("message"))
                vm.lastExport?.let { video ->
                    TextButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType("video/mp4")
                                .putExtra(Intent.EXTRA_STREAM, video)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, "Share video"))
                        },
                        modifier = Modifier.testTag("share"),
                    ) { Text("Share") }
                }
            }
        }
        Column(Modifier.fillMaxWidth().glass().padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        if (playing) player.pause() else {
                            if (vm.playheadMs >= vm.timeline.durationMs - 100) seek(0)
                            player.matchClip(vm.timeline, player.currentMediaItemIndex)
                            player.play()
                        }
                    },
                    modifier = Modifier.testTag("play"),
                ) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play") }
                Text("${clock(vm.playheadMs)} / ${clock(timeline.durationMs)}", Modifier.testTag("time"))
                Spacer(Modifier.weight(1f))
                TextButton({ seek((vm.playheadMs - 50).coerceAtLeast(0)) }, Modifier.testTag("back")) { Text("-.05") }
                TextButton({ seek((vm.playheadMs + 50).coerceAtMost(vm.timeline.durationMs)) }, Modifier.testTag("forward")) { Text("+.05") }
                TextButton({ zoom = ZOOMS[(ZOOMS.indexOf(zoom) + 1) % ZOOMS.size] }, Modifier.testTag("zoomTimeline")) { Text("${zoom}x") }
                IconButton(pick, Modifier.testTag("add")) { Icon(Icons.Filled.Add, "Add video") }
            }
            Slider(
                value = vm.playheadMs.toFloat(),
                onValueChange = { seek(it.toLong()) },
                valueRange = 0f..timeline.durationMs.coerceAtLeast(1).toFloat(),
                modifier = Modifier.testTag("scrub"),
            )
            if (timeline.beats.isNotEmpty()) {
                Canvas(Modifier.fillMaxWidth().height(8.dp).padding(horizontal = 10.dp).testTag("beats")) {
                    timeline.beats.forEach {
                        val x = size.width * it / timeline.durationMs.coerceAtLeast(1)
                        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                timeline.clips.forEachIndexed { i, clip ->
                    key(clip.id) {
                        ClipTile(
                            clip, clip.id == vm.selectedId, "clip$i", zoom,
                            onDrag = { startBy, endBy -> vm.drag(clip.id, startBy, endBy) },
                            onMove = { by -> vm.moveTo(clip.id, i + by) },
                        ) {
                            vm.select(clip.id)
                            player.seekToTimeline(vm.timeline, vm.playheadMs)
                        }
                    }
                }
            }
        }
        Tools(vm) { if (timeline.music == null) musicPicker.launch("audio/*") else vm.setMusic(null) }
    }
}

@Composable
private fun Tools(vm: EditorViewModel, onMusic: () -> Unit) {
    var panel by remember { mutableStateOf("") }
    val clip = vm.selected
    fun toggle(name: String) { panel = if (panel == name) "" else name }
    Column(Modifier.fillMaxWidth().glass().padding(vertical = 6.dp)) {
        if (clip != null) when (panel) {
            "speed" -> Panel {
                listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f).forEach { s ->
                    Chip("speed$s", "${s}x", clip.speed == s) { vm.setSpeed(s) }
                }
            }
            "curve" -> Column(Modifier.padding(horizontal = 12.dp)) {
                val points = clip.curve.ifEmpty { List(5) { clip.speed } }
                points.forEachIndexed { i, value ->
                    Adjust("curve$i", "Point ${i + 1}", value, 0.25f..4f) { v ->
                        vm.edit { it.copy(curve = points.toMutableList().apply { set(i, v) }) }
                    }
                }
                TextButton({ vm.edit { it.copy(curve = emptyList()) } }, Modifier.testTag("noCurve")) { Text("Remove curve") }
            }
            "voice" -> Panel {
                listOf(0.7f to "Deep", 1f to "Normal", 1.5f to "High").forEach { (pitch, label) ->
                    Chip("pitch$pitch", label, clip.pitch == pitch) { vm.edit { it.copy(pitch = pitch) } }
                }
            }
            "beats" -> Panel {
                Chip("beat", "Mark or unmark here", false) { vm.toggleBeat() }
                Chip("autoBeats", "Find in music", false) { vm.findMusicBeats() }
            }
            "volume" -> Panel {
                listOf(0, 25, 50, 100, 200).forEach { v ->
                    Chip("volume$v", "$v%", clip.volume == v / 100f) { vm.edit { it.copy(volume = v / 100f) } }
                }
            }
            "filter" -> Panel {
                listOf("none" to "None", "mono" to "Mono", "warm" to "Warm", "cool" to "Cool", "invert" to "Invert")
                    .forEach { (key, label) ->
                        Chip("filter-$key", label, clip.filter == key) { vm.edit { it.copy(filter = key) } }
                    }
            }
            "adjust" -> Column(Modifier.padding(horizontal = 12.dp)) {
                Adjust("brightness", "Light", clip.brightness) { v -> vm.edit { it.copy(brightness = v) } }
                Adjust("contrast", "Contrast", clip.contrast) { v -> vm.edit { it.copy(contrast = v) } }
                Adjust("saturation", "Colour", clip.saturation) { v -> vm.edit { it.copy(saturation = v) } }
            }
            "text" -> Column {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    var words by remember(clip.id, clip.text) { mutableStateOf(clip.text) }
                    val focus = LocalFocusManager.current
                    OutlinedTextField(words, { words = it }, Modifier.weight(1f).testTag("words"), singleLine = true)
                    TextButton({ focus.clearFocus(); vm.edit { it.copy(text = words) } }, Modifier.testTag("setText")) { Text("Apply") }
                }
                Panel {
                    listOf("Small", "Medium", "Large").forEachIndexed { i, label ->
                        Chip("textSize$i", label, clip.textSize == i) { vm.edit { it.copy(textSize = i) } }
                    }
                    listOf("top" to "Top", "middle" to "Middle", "bottom" to "Bottom").forEach { (key, label) ->
                        Chip("place-$key", label, clip.textPlace == key) { vm.edit { it.copy(textPlace = key) } }
                    }
                    listOf("white" to "White", "black" to "Black", "yellow" to "Yellow", "red" to "Red").forEach { (key, label) ->
                        Chip("color-$key", label, clip.textColor == key) { vm.edit { it.copy(textColor = key) } }
                    }
                    Chip("textFadeIn", "Fade in", clip.textFadeIn) { vm.edit { it.copy(textFadeIn = !it.textFadeIn) } }
                }
            }
            "crop" -> Column(Modifier.padding(horizontal = 12.dp)) {
                Adjust("cropLeft", "Left", clip.cropLeft, 0f..0.45f) { v -> vm.edit { it.copy(cropLeft = v) } }
                Adjust("cropRight", "Right", clip.cropRight, 0f..0.45f) { v -> vm.edit { it.copy(cropRight = v) } }
                Adjust("cropTop", "Top", clip.cropTop, 0f..0.45f) { v -> vm.edit { it.copy(cropTop = v) } }
                Adjust("cropBottom", "Bottom", clip.cropBottom, 0f..0.45f) { v -> vm.edit { it.copy(cropBottom = v) } }
            }
            "quality" -> Column {
                Panel {
                    listOf(0 to "Source fps", 24 to "24", 30 to "30", 60 to "60").forEach { (fps, label) ->
                        Chip("fps$fps", label, vm.timeline.fps == fps) { vm.setFps(fps) }
                    }
                }
                Panel {
                    listOf(0f to "Auto", 0.5f to "0.5 Mbps", 8f to "8 Mbps", 20f to "20 Mbps").forEach { (rate, label) ->
                        Chip("rate$rate", label, vm.timeline.bitrateMbps == rate) { vm.setBitrate(rate) }
                    }
                }
            }
            "canvas" -> Column {
                Panel {
                    listOf("original", "9:16", "1:1", "16:9").forEach { r ->
                        Chip("ratio$r", r, vm.timeline.ratio == r) { vm.setRatio(r) }
                    }
                }
                Panel {
                    listOf(0 to "Source size", 480 to "480p", 720 to "720p", 1080 to "1080p", 2160 to "4K")
                        .forEach { (size, label) ->
                            Chip("size$size", label, vm.timeline.resolution == size) { vm.setResolution(size) }
                        }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Tool("split", "Split", Icons.Filled.ContentCut, vm::split)
            Tool("trimStart", "Cut left", Icons.AutoMirrored.Filled.ArrowBack, vm::trimStart)
            Tool("trimEnd", "Cut right", Icons.AutoMirrored.Filled.ArrowForward, vm::trimEnd)
            Tool("delete", "Delete", Icons.Filled.Delete, vm::delete)
            Tool("speed", "Speed", Icons.Filled.Speed) { toggle("speed") }
            Tool("curve", "Curve", Icons.Filled.Timeline) { toggle("curve") }
            Tool("voice", "Voice", Icons.Filled.RecordVoiceOver) { toggle("voice") }
            Tool("beats", "Beats", Icons.Filled.Flag) { toggle("beats") }
            Tool("mute", if (clip?.muted == true) "Unmute" else "Mute",
                if (clip?.muted == true) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                vm::toggleMute)
            Tool("volume", "Volume", Icons.Filled.Tune) { toggle("volume") }
            Tool("music", if (vm.timeline.music == null) "Music" else "No music", Icons.Filled.MusicNote, onMusic)
            Tool("text", "Text", Icons.Filled.TextFields) { toggle("text") }
            Tool("filter", "Filter", Icons.Filled.Style) { toggle("filter") }
            Tool("adjust", "Adjust", Icons.Filled.Brightness6) { toggle("adjust") }
            Tool("fade", if (clip?.fade == true) "No fade" else "Fade", Icons.Filled.Gradient) {
                vm.edit { it.copy(fade = !it.fade) }
            }
            Tool("soundFade", if (clip?.soundFade == true) "No sound fade" else "Sound fade", Icons.Filled.GraphicEq) {
                vm.edit { it.copy(soundFade = !it.soundFade) }
            }
            Tool("extract", "Extract audio", Icons.Filled.Audiotrack, vm::extractSound)
            Tool("crop", "Crop", Icons.Filled.Crop) { toggle("crop") }
            Tool("zoom", if (clip?.zoom == true) "No zoom" else "Zoom", Icons.Filled.ZoomIn) {
                vm.edit { it.copy(zoom = !it.zoom) }
            }
            Tool("rotate", "Rotate", Icons.Filled.Rotate90DegreesCw) {
                vm.edit { it.copy(rotation = (it.rotation + 270) % 360) }
            }
            Tool("flip", "Flip", Icons.Filled.Flip) { vm.edit { it.copy(flipped = !it.flipped) } }
            Tool("freeze", "Freeze", Icons.Filled.AcUnit, vm::freeze)
            Tool("canvas", "Canvas", Icons.Filled.AspectRatio) { toggle("canvas") }
            Tool("cover", "Cover", Icons.Filled.Image, vm::cover)
            Tool("package", "Save project", Icons.Filled.Archive, vm::packageProject)
            Tool("quality", "Quality", Icons.Filled.HighQuality) { toggle("quality") }
            Tool("duplicate", "Copy", Icons.Filled.ContentCopy, vm::duplicate)
            Tool("moveLeft", "Move left", Icons.Filled.SkipPrevious) { vm.move(-1) }
            Tool("moveRight", "Move right", Icons.Filled.SkipNext) { vm.move(1) }
        }
    }
}

@Composable
private fun Panel(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
    Arrangement.spacedBy(6.dp),
    content = content,
)

@Composable
private fun Chip(tag: String, label: String, selected: Boolean, onClick: () -> Unit) =
    FilterChip(selected, onClick, { Text(label) }, Modifier.testTag(tag))

/** A -1..1 slider that applies when the finger lifts, so one drag is one undo step. */
@Composable
private fun Adjust(
    tag: String,
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float> = -0.8f..0.8f,
    onChange: (Float) -> Unit,
) {
    var shown by remember(value) { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(70.dp), fontSize = 12.sp)
        Slider(
            value = shown,
            onValueChange = { shown = it },
            onValueChangeFinished = { onChange(shown) },
            valueRange = range,
            modifier = Modifier.height(32.dp).testTag(tag).semantics {
                setProgress { shown = it; onChange(it); true }
            },
        )
    }
}

@Composable
private fun Tool(tag: String, label: String, icon: ImageVector, onClick: () -> Unit) {
    Column(
        Modifier.testTag(tag).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
            .width(72.dp).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null)
        Text(label, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun ClipTile(
    clip: Clip,
    selected: Boolean,
    tag: String,
    zoom: Int,
    onDrag: (Long, Long) -> Unit,
    onMove: (Int) -> Unit,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val frame by produceState<ImageBitmap?>(null, clip.uri, clip.startMs) {
        value = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, Uri.parse(clip.uri))
                r.getFrameAtTime((clip.startMs + 100) * 1000)?.asImageBitmap()
            } catch (e: RuntimeException) {
                null
            } finally {
                r.release()
            }
        }
    }
    val width = ((clip.durationMs / 40).toInt().coerceIn(56, 240) * zoom).dp
    val widthPx = with(LocalDensity.current) { width.toPx() }
    val drag by rememberUpdatedState(onDrag)
    val move by rememberUpdatedState(onMove)
    var lifted by remember { mutableStateOf(0f) }
    Box(
        Modifier
            .offset { IntOffset(lifted.roundToInt(), 0) }
            // Hold a clip, then slide it to a new place.
            .pointerInput(widthPx) {
                detectDragGesturesAfterLongPress(
                    onDragEnd = { val by = (lifted / widthPx).roundToInt(); lifted = 0f; if (by != 0) move(by) },
                    onDragCancel = { lifted = 0f },
                ) { change, amount -> change.consume(); lifted += amount.x }
            }
            .width(width)
            .height(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color.Gray, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
    ) {
        frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (selected) listOf(true, false).forEach { left ->
            // Pull an edge to trim, or to bring back what was trimmed.
            val sourcePerPx = (clip.endMs - clip.startMs) / widthPx
            var pulled by remember { mutableStateOf(0f) }
            val perPx by rememberUpdatedState(sourcePerPx)
            Box(
                Modifier
                    .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                    .width(16.dp).fillMaxHeight()
                    .background(Color.White.copy(alpha = 0.8f))
                    .testTag(if (left) "handleLeft" else "handleRight")
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { pulled = 0f; android.util.Log.d("Drag", "start left=$left at=$it width=$widthPx") },
                            onDragCancel = { android.util.Log.d("Drag", "cancel left=$left") },
                            onDragEnd = {
                                val by = (pulled * perPx).toLong()
                                android.util.Log.d("Drag", "end left=$left pulled=$pulled perPx=$perPx by=$by")
                                if (left) drag(by, 0) else drag(0, by)
                            },
                        ) { change, amount -> change.consume(); pulled += amount }
                    },
            )
        }
        Text(
            "${"%.1f".format(clip.durationMs / 1000f)}s" +
                if (clip.curve.isNotEmpty()) " curve" else if (clip.speed != 1f) " ${clip.speed}x" else "",
            Modifier.align(Alignment.BottomStart).glass(6).padding(horizontal = 4.dp),
            fontSize = 10.sp,
        )
    }
}

private fun ExoPlayer.matchClip(timeline: Timeline, index: Int) {
    val clip = timeline.clips.getOrNull(index) ?: return
    playbackParameters = PlaybackParameters(clip.speedAt(clip.startMs), clip.pitch)
    volume = if (clip.muted) 0f else clip.volume.coerceAtMost(1f)
}

private fun ExoPlayer.seekToTimeline(timeline: Timeline, positionMs: Long) {
    val i = timeline.indexAt(positionMs)
    if (i < 0) return
    val clip = timeline.clips[i]
    matchClip(timeline, i)
    val local = clip.sourceAt(positionMs - timeline.startOf(i)) - clip.startMs
    seekTo(i, local.coerceIn(0, (clip.endMs - clip.startMs - 1).coerceAtLeast(0)))
}

private val ZOOMS = listOf(1, 2, 5, 10, 30)

private fun clock(ms: Long) = "%d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)
