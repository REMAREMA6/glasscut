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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
                var capture by remember { mutableStateOf<Uri?>(null) }
                var photo by remember { mutableStateOf<Uri?>(null) }
                var pieces by remember { mutableStateOf(emptyList<Uri>()) }
                var prompting by remember { mutableStateOf(false) }
                val video = capture
                val picture = photo
                if (video != null) FrameCapture(vm, video) { capture = null; vm.clearMessage() }
                else if (picture != null) PhotoEditor(vm, picture) { photo = null; vm.clearMessage() }
                else if (pieces.isNotEmpty()) Collage(vm, pieces) { pieces = emptyList(); vm.clearMessage() }
                else if (prompting) Teleprompter(vm) { prompting = false; vm.clearMessage() }
                else if (vm.timeline.clips.isEmpty() && vm.history.past.isEmpty()) {
                    Home(vm, pick, { capture = it }, { photo = it }, { pieces = it }, { prompting = true })
                } else Editor(vm, pick)
            }
        }
    }
}

@Composable
private fun Home(
    vm: EditorViewModel,
    pick: () -> Unit,
    capture: (Uri) -> Unit,
    photo: (Uri) -> Unit,
    collage: (List<Uri>) -> Unit,
    prompt: () -> Unit,
) {
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) vm.importProject(it)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Create", Modifier.align(Alignment.CenterHorizontally), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Column(
            Modifier.fillMaxWidth().height(180.dp).glass(16).clickable(onClick = pick).testTag("new"),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.ContentCut, null, Modifier.size(44.dp))
            Spacer(Modifier.height(12.dp))
            Text("New Video", fontSize = 18.sp)
        }
        HomeTools(vm, capture, photo, collage, prompt)
        Templates(vm)
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("busy"))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Projects", Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.Bold)
            IconButton({ opener.launch("application/zip") }, Modifier.testTag("importProject")) {
                Icon(Icons.Filled.FolderOpen, "Open project file")
            }
        }
        vm.message?.let { Text(it) }
        vm.locked?.let { file ->
            var password by remember(file) { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    password, { password = it }, Modifier.weight(1f).testTag("unlockPassword"),
                    label = { Text("Project password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                TextButton({ vm.importProject(file, password) }, Modifier.testTag("unlock")) { Text("Open") }
            }
        }
        vm.drafts.forEachIndexed { i, draft ->
            Row(
                Modifier.fillMaxWidth().glass(12).clickable { vm.openDraft(draft) }.padding(8.dp).testTag("draft$i"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val first = draft.timeline.clips.firstOrNull()
                Box(Modifier.size(70.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1C1C1C))) {
                    first?.let { frameAt(it.uri, it.startMs + 100) }?.let {
                        Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Text(clock(draft.timeline.durationMs), Modifier.align(Alignment.BottomStart).padding(3.dp), fontSize = 10.sp)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(draft.savedAt)))
                    Text("${draft.timeline.clips.size} clips", color = Color(0xFFBBBBBB), fontSize = 12.sp)
                }
                IconButton({ vm.deleteDraft(draft.id) }, Modifier.testTag("deleteDraft$i")) {
                    Icon(Icons.Filled.Delete, "Delete project")
                }
            }
        }
    }
}

@Composable
private fun frameAt(uri: String, ms: Long): ImageBitmap? {
    val context = LocalContext.current
    val frame by produceState<ImageBitmap?>(null, uri, ms) {
        value = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, Uri.parse(uri))
                r.getFrameAtTime(ms * 1000)?.asImageBitmap()
            } catch (e: RuntimeException) {
                null
            } finally {
                r.release()
            }
        }
    }
    return frame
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
    var zoom by remember { mutableStateOf(1f) }
    var sheet by remember { mutableStateOf("") }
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
            if (song.duration > 0) song.seekTo((vm.timeline.musicFromMs + vm.playheadMs) % song.duration)
            song.play()
            while (true) {
                song.volume = vm.timeline.musicSound()?.levelAt(vm.playheadMs)?.coerceIn(0f, 1f) ?: 1f
                delay(33)
            }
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
                player.volume = if (it.muted) 0f else (it.volume * pointLevel(it.volumePoints, vm.playheadMs - vm.timeline.startOf(i))).coerceAtMost(1f) * (1f - quiet)
            }
            delay(33)
        }
    }
    // Effects and recordings play in step with the video.
    LaunchedEffect(playing, timeline.sounds) {
        if (!playing) return@LaunchedEffect
        val from = vm.playheadMs
        timeline.sounds.filter { from < it.startMs + it.durationMs }.forEach { sound ->
            launch {
                val one = ExoPlayer.Builder(context).build()
                try {
                    one.setMediaItem(MediaItem.fromUri(sound.uri))
                    one.prepare()
                    var into = (from - sound.startMs).coerceAtLeast(0)
                    one.seekTo(sound.fromMs + into)
                    if (from < sound.startMs) delay(sound.startMs - from)
                    one.play()
                    while (into < sound.durationMs) {
                        one.volume = sound.levelAt(into).coerceIn(0f, 1f)
                        delay(33)
                        into += 33
                    }
                } finally {
                    one.release()
                }
            }
        }
    }
    val seek = { ms: Long ->
        player.pause()
        vm.playheadMs = ms
        player.seekToTimeline(vm.timeline, ms)
    }

    fun open(name: String) { player.pause(); sheet = name }
    BackHandler { if (sheet.isNotEmpty()) sheet = "" else { player.pause(); vm.close() } }

    Column(Modifier.fillMaxSize()) {
        // Top: back, video ratio, project menu, export.
        Box(Modifier.fillMaxWidth().height(48.dp)) {
            IconButton({ player.pause(); vm.close() }, Modifier.align(Alignment.CenterStart).testTag("home")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Projects")
            }
            TextButton({ open("canvas") }, Modifier.align(Alignment.Center).testTag("canvas")) {
                Icon(Icons.Filled.AspectRatio, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (timeline.ratio == "original") "Original" else timeline.ratio)
            }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                if (vm.exporting) CircularProgressIndicator(Modifier.size(24.dp).testTag("exporting"), strokeWidth = 2.dp)
                IconButton({ open("project") }, Modifier.testTag("project")) { Icon(Icons.Filled.MoreHoriz, "Project") }
                Button(
                    onClick = { open("export") },
                    modifier = Modifier.width(56.dp).testTag("export"),
                    enabled = timeline.clips.isNotEmpty() && !vm.exporting,
                    contentPadding = PaddingValues(0.dp),
                    shape = RoundedCornerShape(8.dp),
                ) { Icon(Icons.Filled.IosShare, "Export") }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Preview(player, timeline, vm.playheadMs, Modifier.fillMaxSize())
            vm.message?.let { Message(vm, it, Modifier.align(Alignment.BottomCenter)) }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("busy"))
        // Time on the left, play in the middle, undo and redo on the right.
        Box(Modifier.fillMaxWidth().height(48.dp)) {
            Text(
                "${clock(vm.playheadMs)} / ${clock(timeline.durationMs)}",
                Modifier.align(Alignment.CenterStart).testTag("time"), fontSize = 12.sp,
            )
            Row(Modifier.align(Alignment.Center)) {
                IconButton({ seek(timeline.cuts().lastOrNull { it < vm.playheadMs } ?: 0) }, Modifier.testTag("prevCut")) {
                    Icon(Icons.Filled.SkipPrevious, "Previous clip")
                }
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
                IconButton({ seek(timeline.cuts().firstOrNull { it > vm.playheadMs } ?: timeline.durationMs) }, Modifier.testTag("nextCut")) {
                    Icon(Icons.Filled.SkipNext, "Next clip")
                }
            }
            Row(Modifier.align(Alignment.CenterEnd)) {
                IconButton(vm::undo, Modifier.size(40.dp).testTag("undo"), enabled = vm.history.past.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Undo")
                }
                IconButton(vm::redo, Modifier.size(40.dp).testTag("redo"), enabled = vm.history.future.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Redo, "Redo")
                }
            }
        }
        // The timeline and toolbar; a sheet opens over them.
        Box {
            Column {
                Tracks(
                    vm, zoom, seek = seek, onZoom = { zoom = (zoom * it).coerceIn(0.2f, 30f) }, pick = pick,
                    open = ::open,
                ) { player.seekToTimeline(vm.timeline, vm.playheadMs) }
                Toolbar(vm, ::open)
            }
            if (sheet.isNotEmpty()) {
                Sheet(vm, sheet, Modifier.align(Alignment.BottomCenter), musicPicker = { musicPicker.launch("audio/*") }) { sheet = "" }
            }
        }
    }
}

/** Where one clip ends and the next begins, with both ends of the video. */
private fun Timeline.cuts() = clips.indices.map { startOf(it) } + durationMs

@Composable
private fun Message(vm: EditorViewModel, message: String, modifier: Modifier) {
    val context = LocalContext.current
    Row(modifier.fillMaxWidth().glass(12).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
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

/** Seconds, as the timeline shows them: 16.04, or 2:58.65 past a minute. */
private fun clock(ms: Long) =
    if (ms < 60_000) "%d.%02d".format(ms / 1000, ms / 10 % 100)
    else "%d:%02d.%02d".format(ms / 60000, ms / 1000 % 60, ms / 10 % 100)
