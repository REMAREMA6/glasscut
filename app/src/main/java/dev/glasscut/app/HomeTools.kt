package dev.glasscut.app

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val VIDEOS = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)

/** The tools on the home page. Only ones that work are shown. */
@Composable
fun HomeTools(vm: EditorViewModel, capture: (Uri) -> Unit, photo: (Uri) -> Unit, collage: (List<Uri>) -> Unit, prompt: () -> Unit) {
    val still = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) photo(it)
    }
    val stills = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) {
        if (it.size >= 2) collage(it)
    }
    val photos = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    var videos by remember { mutableStateOf(emptyList<Uri>()) }
    val song = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) vm.beatsClips(videos, it)
    }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        if (it.isNotEmpty()) {
            videos = it
            song.launch("audio/*")
        }
    }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) capture(it)
    }
    val layered = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        vm.overlay(it)
    }
    Text("Tools", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HomeTool("teleprompter", "Teleprompter", Icons.Filled.Videocam, prompt)
        HomeTool("beatsClips", "BeatsClips", Icons.Filled.MusicNote) { many.launch(VIDEOS) }
        HomeTool("frameCapture", "Frame Capture", Icons.Filled.PhotoCamera) { one.launch(VIDEOS) }
        HomeTool("overlay", "Overlay", Icons.Filled.Layers) {
            layered.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
        HomeTool("editPhoto", "Edit Photo", Icons.Filled.Image) { still.launch(photos) }
        HomeTool("collage", "Collage", Icons.Filled.GridView) { stills.launch(photos) }
    }
}

/** Saved templates: pick one, then the videos to put in it. */
@Composable
fun Templates(vm: EditorViewModel) {
    var chosen by remember { mutableStateOf<Timeline?>(null) }
    val videos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { picked ->
        chosen?.let { if (picked.isNotEmpty()) vm.useTemplate(it, picked) }
    }
    if (vm.templates.isEmpty()) return
    Text("My templates", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    vm.templates.forEachIndexed { i, template ->
        Row(
            Modifier.fillMaxWidth().glass(12).clickable { chosen = template.timeline; videos.launch(VIDEOS) }
                .padding(start = 12.dp).testTag("template$i"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${template.timeline.clips.size} clips, ${"%.1f".format(template.timeline.durationMs / 1000f)}s",
                Modifier.weight(1f),
            )
            IconButton({ vm.deleteTemplate(template.id) }, Modifier.testTag("deleteTemplate$i")) {
                Icon(Icons.Filled.Delete, "Delete template")
            }
        }
    }
}

@Composable
private fun HomeTool(tag: String, label: String, icon: ImageVector, onClick: () -> Unit) = Column(
    Modifier.width(104.dp).height(84.dp).glass(12).clickable(onClick = onClick).testTag(tag),
    Arrangement.Center,
    Alignment.CenterHorizontally,
) {
    Icon(icon, null, Modifier.size(28.dp))
    Spacer(Modifier.height(8.dp))
    Text(label, fontSize = 12.sp)
}

/** Find a moment in a video and keep it as a picture. */
@Composable
fun FrameCapture(vm: EditorViewModel, video: Uri, close: () -> Unit) {
    val context = LocalContext.current
    val length = remember(video) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, video)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
        } catch (e: RuntimeException) {
            0L
        } finally {
            r.release()
        }
    }
    var at by remember(video) { mutableStateOf(0f) }
    val frame by produceState<ImageBitmap?>(null, video, at.toLong()) {
        value = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, video)
                r.getFrameAtTime(at.toLong() * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.asImageBitmap()
            } catch (e: RuntimeException) {
                null
            } finally {
                r.release()
            }
        }
    }
    val last = (length - 1).coerceAtLeast(0).toFloat()
    fun step(by: Float) { at = (at + by).coerceIn(0f, last) }
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(48.dp)) {
            IconButton(close, Modifier.align(Alignment.CenterStart).testTag("captureBack")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
            Text("Frame Capture", Modifier.align(Alignment.Center), fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            frame?.let { Image(it, null, Modifier.fillMaxSize().testTag("capturePicture"), contentScale = ContentScale.Fit) }
        }
        Column(
            Modifier.fillMaxWidth().glass(20).padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Text("%.2f / %.2f".format(at / 1000f, length / 1000f), fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            // One frame at 30 frames a second.
            IconButton({ step(-1000f / 30) }, Modifier.testTag("stepBack")) { Icon(Icons.Filled.ChevronLeft, "Back a frame") }
            Slider(
                at, { at = it }, Modifier.weight(1f).testTag("captureSlider").semantics {
                    setProgress { at = it.coerceIn(0f, last); true }
                },
                valueRange = 0f..last.coerceAtLeast(1f),
            )
            IconButton({ step(1000f / 30) }, Modifier.testTag("stepNext")) { Icon(Icons.Filled.ChevronRight, "Forward a frame") }
        }
        vm.message?.let { Text(it, fontSize = 13.sp) }
        Button({ vm.captureFrame(video, at.toLong()) }, Modifier.fillMaxWidth().testTag("captureSave"), enabled = !vm.busy) {
            Text("Save frame")
        }
        }
    }
}
