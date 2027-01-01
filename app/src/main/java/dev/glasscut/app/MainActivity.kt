@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }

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
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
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
            vm.message?.let { Spacer(Modifier.height(12.dp)); Text(it) }
        }
    }
}

@Composable
private fun Editor(vm: EditorViewModel, pick: () -> Unit) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    var playing by remember { mutableStateOf(false) }
    val timeline = vm.timeline

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) =
                player.matchClip(vm.timeline.clips.getOrNull(player.currentMediaItemIndex))
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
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
                vm.playheadMs = vm.timeline.startOf(i) + (player.currentPosition / it.speed).toLong()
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
            AndroidView(
                factory = { PlayerView(it).apply { useController = false; this.player = player } },
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
            )
        }
        vm.message?.let { Text(it, Modifier.fillMaxWidth().glass(12).padding(10.dp).testTag("message")) }
        Column(Modifier.fillMaxWidth().glass().padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        if (playing) player.pause() else {
                            if (vm.playheadMs >= vm.timeline.durationMs - 100) seek(0)
                            player.matchClip(vm.timeline.clips.getOrNull(player.currentMediaItemIndex))
                            player.play()
                        }
                    },
                    modifier = Modifier.testTag("play"),
                ) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play") }
                Text("${clock(vm.playheadMs)} / ${clock(timeline.durationMs)}", Modifier.testTag("time"))
                Spacer(Modifier.weight(1f))
                IconButton(pick, Modifier.testTag("add")) { Icon(Icons.Filled.Add, "Add video") }
            }
            Slider(
                value = vm.playheadMs.toFloat(),
                onValueChange = { seek(it.toLong()) },
                valueRange = 0f..timeline.durationMs.coerceAtLeast(1).toFloat(),
                modifier = Modifier.testTag("scrub"),
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                timeline.clips.forEachIndexed { i, clip ->
                    ClipTile(clip, clip.id == vm.selectedId, "clip$i") {
                        vm.select(clip.id)
                        player.seekToTimeline(vm.timeline, vm.playheadMs)
                    }
                }
            }
        }
        Tools(vm)
    }
}

@Composable
private fun Tools(vm: EditorViewModel) {
    var speeds by remember { mutableStateOf(false) }
    val clip = vm.selected
    Column(Modifier.fillMaxWidth().glass().padding(vertical = 6.dp)) {
        if (speeds && clip != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp)) {
                listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f).forEach { s ->
                    FilterChip(
                        selected = clip.speed == s,
                        onClick = { vm.setSpeed(s) },
                        label = { Text("${s}x") },
                        modifier = Modifier.testTag("speed$s"),
                    )
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Tool("split", "Split", Icons.Filled.ContentCut, vm::split)
            Tool("trimStart", "Cut left", Icons.AutoMirrored.Filled.ArrowBack, vm::trimStart)
            Tool("trimEnd", "Cut right", Icons.AutoMirrored.Filled.ArrowForward, vm::trimEnd)
            Tool("delete", "Delete", Icons.Filled.Delete, vm::delete)
            Tool("speed", "Speed", Icons.Filled.Speed) { speeds = !speeds }
            Tool("mute", if (clip?.muted == true) "Unmute" else "Mute",
                if (clip?.muted == true) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                vm::toggleMute)
            Tool("duplicate", "Copy", Icons.Filled.ContentCopy, vm::duplicate)
            Tool("moveLeft", "Move left", Icons.Filled.SkipPrevious) { vm.move(-1) }
            Tool("moveRight", "Move right", Icons.Filled.SkipNext) { vm.move(1) }
        }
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
private fun ClipTile(clip: Clip, selected: Boolean, tag: String, onClick: () -> Unit) {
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
    Box(
        Modifier
            .width((clip.durationMs / 40).toInt().coerceIn(56, 240).dp)
            .height(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color.Gray, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
    ) {
        frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Text(
            "${"%.1f".format(clip.durationMs / 1000f)}s" + if (clip.speed != 1f) " ${clip.speed}x" else "",
            Modifier.align(Alignment.BottomStart).glass(6).padding(horizontal = 4.dp),
            fontSize = 10.sp,
        )
    }
}

private fun Player.matchClip(clip: Clip?) {
    if (clip == null) return
    setPlaybackSpeed(clip.speed)
    volume = if (clip.muted) 0f else 1f
}

private fun Player.seekToTimeline(timeline: Timeline, positionMs: Long) {
    val i = timeline.indexAt(positionMs)
    if (i < 0) return
    val clip = timeline.clips[i]
    matchClip(clip)
    val local = ((positionMs - timeline.startOf(i)) * clip.speed).toLong()
    seekTo(i, local.coerceIn(0, (clip.endMs - clip.startMs - 1).coerceAtLeast(0)))
}

private fun clock(ms: Long) = "%d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)
