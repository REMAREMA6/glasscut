package dev.glasscut.app

import android.net.Uri
import androidx.compose.ui.draw.rotate
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val STICKERS = listOf(
    "star" to "\u2B50",
    "heart" to "\u2764\uFE0F",
    "fire" to "\uD83D\uDD25",
    "laugh" to "\uD83D\uDE02",
    "cool" to "\uD83D\uDE0E",
    "love" to "\uD83D\uDE0D",
    "cry" to "\uD83D\uDE2D",
    "shock" to "\uD83D\uDE31",
    "think" to "\uD83E\uDD14",
    "wink" to "\uD83D\uDE09",
    "angry" to "\uD83D\uDE21",
    "party" to "\uD83E\uDD73",
    "skull" to "\uD83D\uDC80",
    "eyes" to "\uD83D\uDC40",
    "thumb" to "\uD83D\uDC4D",
    "clap" to "\uD83D\uDC4F",
    "pray" to "\uD83D\uDE4F",
    "muscle" to "\uD83D\uDCAA",
    "point" to "\uD83D\uDC49",
    "ok" to "\uD83D\uDC4C",
    "rocket" to "\uD83D\uDE80",
    "money" to "\uD83D\uDCB0",
    "crown" to "\uD83D\uDC51",
    "trophy" to "\uD83C\uDFC6",
    "ball" to "\u26BD",
    "music" to "\uD83C\uDFB5",
    "camera" to "\uD83D\uDCF7",
    "bell" to "\uD83D\uDD14",
    "check" to "\u2705",
    "cross" to "\u274C",
    "warn" to "\u26A0\uFE0F",
    "question" to "\u2753",
    "hundred" to "\uD83D\uDCAF",
    "boom" to "\uD83D\uDCA5",
    "spark" to "\u2728",
    "sun" to "\u2600\uFE0F",
)

/** The layers showing at [playheadMs], placed on a canvas of the given size as they will export. */
@Composable
fun LayerPreview(timeline: Timeline, playheadMs: Long, width: Dp, height: Dp) {
    val context = LocalContext.current
    timeline.layers.filter { it.visibleAt(playheadMs) }.forEach { layer ->
        key(layer.id) {
            if (layer.blend != "normal") {
                BlendPreview(timeline, layer, playheadMs, width, height)
                return@key
            }
            val pictures = remember(layer.uri, layer.mask, layer.chroma, layer.durationMs) {
                LayerPictures(context, layer)
            }
            val step = if (layer.isVideo) (playheadMs - layer.startMs) / 100 else 0L
            val picture by produceState<android.graphics.Bitmap?>(null, pictures, step) {
                value = withContext(Dispatchers.IO) { pictures.at(step * 100) }
            }
            picture?.let {
                val pose = layer.poseAt(playheadMs)
                val w = width * pose.scale
                Image(
                    it.asImageBitmap(), null,
                    Modifier
                        .offset(width * (pose.x / 2), height * (-pose.y / 2))
                        .requiredSize(w, w * (it.height.toFloat() / it.width))
                        .rotate(pose.turn)
                        .alpha(pose.opacity),
                    contentScale = ContentScale.FillBounds,
                )
            }
        }
    }
}

/**
 * The player cannot mix layers, so a blended layer is worked out on a still of the clip under it
 * and laid over the video.
 */
@Composable
private fun BlendPreview(timeline: Timeline, layer: Layer, playheadMs: Long, width: Dp, height: Dp) {
    val context = LocalContext.current
    val index = timeline.indexAt(playheadMs)
    val clip = timeline.clips.getOrNull(index) ?: return
    val moment = clip.sourceAt(playheadMs - timeline.startOf(index)) / 200 * 200
    val pictures = remember(layer.uri, layer.mask, layer.chroma, layer.durationMs) { LayerPictures(context, layer) }
    val w = 360
    val h = (w * (height / width)).toInt().coerceAtLeast(2)
    val mixed by produceState<android.graphics.Bitmap?>(null, clip, moment, layer, playheadMs / 100, w, h) {
        value = withContext(Dispatchers.IO) {
            val base = frameAt(context, clip, moment, w, h, timeline.background)
            val top = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            drawLayer(top, layer, pictures, playheadMs)
            val under = IntArray(w * h).also { base.getPixels(it, 0, w, 0, 0, w, h) }
            val over = IntArray(w * h).also { top.getPixels(it, 0, w, 0, 0, w, h) }
            android.graphics.Bitmap.createBitmap(
                blendPixels(layer.blend, under, over), w, h, android.graphics.Bitmap.Config.ARGB_8888,
            )
        }
    }
    mixed?.let {
        Image(it.asImageBitmap(), null, Modifier.requiredSize(width, height), contentScale = ContentScale.FillBounds)
    }
}

/** One row per layer under the main track, drawn to time. */
@Composable
fun LayerTracks(vm: EditorViewModel, onPick: () -> Unit) {
    val total = vm.timeline.durationMs.coerceAtLeast(1).toFloat()
    Column(Modifier.heightIn(max = 66.dp).verticalScroll(rememberScrollState())) {
        vm.timeline.layers.forEachIndexed { i, layer ->
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                val chosen = vm.layerId == layer.id
                Box(
                    Modifier
                        .offset(x = maxWidth * (layer.startMs / total))
                        .width((maxWidth * (layer.durationMs / total)).coerceAtLeast(40.dp))
                        .height(20.dp)
                        .background(Color(if (chosen) 0x88FFFFFF else 0x33FFFFFF), RoundedCornerShape(6.dp))
                        .border(1.dp, Color.Gray, RoundedCornerShape(6.dp))
                        .clickable { vm.layerId = layer.id; onPick() }
                        .testTag("layer$i"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val name = when {
                        layer.uri.startsWith("sticker:") -> layer.uri.removePrefix("sticker:")
                        layer.isVideo -> "Video"
                        else -> "Photo"
                    }
                    Text(name, Modifier.padding(horizontal = 4.dp), fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun Choices(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
    Arrangement.spacedBy(6.dp),
    content = content,
)

@Composable
private fun Choice(tag: String, label: String, selected: Boolean = false, onClick: () -> Unit) =
    FilterChip(selected, onClick, { Text(label) }, Modifier.testTag(tag))

@Composable
private fun Setting(
    tag: String,
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    var shown by remember(value) { mutableStateOf(value) }
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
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
fun LayerPanel(vm: EditorViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) vm.addLayerFile(it)
    }
    Column(Modifier.heightIn(max = 190.dp).testTag("panelScroll").verticalScroll(rememberScrollState())) {
        Choices {
            Choice("addLayer", "Add photo or video") {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
                if (it != null) vm.importAsset(it)
            }
            Choice("asset-import", "Import assets") { pick.launch("*/*") }
            vm.stickers.forEachIndexed { i, file ->
                Choice("mysticker-$i", "Sticker ${i + 1}") { vm.addLayerFile(Uri.fromFile(file)) }
            }
            STICKERS.forEach { (name, emoji) -> Choice("sticker-$name", emoji) { vm.addSticker(emoji) } }
        }
        val layer = vm.layer ?: return@Column
        val now = vm.playheadMs
        val pose = layer.poseAt(now)
        Setting("layerX", "Across", pose.x, -1f..1f) { v -> vm.editLayer { it.place(now) { p -> p.copy(x = v) } } }
        Setting("layerY", "Up", pose.y, -1f..1f) { v -> vm.editLayer { it.place(now) { p -> p.copy(y = v) } } }
        Setting("layerScale", "Size", pose.scale, 0.1f..1f) { v -> vm.editLayer { it.place(now) { p -> p.copy(scale = v) } } }
        Setting("layerOpacity", "Opacity", pose.opacity, 0f..1f) { v -> vm.editLayer { it.place(now) { p -> p.copy(opacity = v) } } }
        Setting("layerTurn", "Rotate", pose.turn, -180f..180f) { v -> vm.editLayer { it.place(now) { p -> p.copy(turn = v) } } }
        if (layer.keys.isNotEmpty()) {
            Choices {
                CURVES.forEachIndexed { i, (curve, label) ->
                    Choice("curve$i", label, layer.curve == curve) { vm.editLayer { it.copy(curve = curve) } }
                }
            }
            val handles = curveHandles(layer.curve)
            listOf("Start time", "Start value", "End time", "End value").forEachIndexed { i, label ->
                Setting("handle$i", label, handles[i], 0f..1f) { v ->
                    val next = handles.toMutableList().also { it[i] = v }
                    vm.editLayer { it.copy(curve = next.joinToString(":")) }
                }
            }
        }
        Choices {
            BLENDS.forEach { (key, label) ->
                Choice("blend-$key", label, layer.blend == key) { vm.editLayer { it.copy(blend = key) } }
            }
        }
        Choices {
            listOf("none" to "No mask", "circle" to "Circle", "rounded" to "Rounded").forEach { (key, label) ->
                Choice("mask-$key", label, layer.mask == key) { vm.editLayer { it.copy(mask = key) } }
            }
            listOf("none" to "Keep colours", "green" to "Remove green", "blue" to "Remove blue").forEach { (key, label) ->
                Choice("chroma-$key", label, layer.chroma == key) { vm.editLayer { it.copy(chroma = key) } }
            }
        }
        val hue = layer.chroma.split(":").takeIf { it.size == 3 }
        val at = hue?.get(1)?.toFloat() ?: 0f
        val reach = hue?.get(2)?.toFloat() ?: 30f
        Setting("keyHue", "Key colour", at, 0f..359f) { v ->
            vm.editLayer { it.copy(chroma = "hue:${v.toInt()}:${reach.toInt()}") }
        }
        if (hue != null) Setting("keyReach", "Strength", reach, 5f..90f) { v ->
            vm.editLayer { it.copy(chroma = "hue:${at.toInt()}:${v.toInt()}") }
        }
        Choices {
            Choice("keyframe", "Keyframe here (${layer.keys.size})") { vm.editLayer { it.toggleKey(now) } }
            Choice("startHere", "Start here") { vm.editLayer { it.copy(startMs = now) } }
            Choice("endHere", "End here") {
                if (now > layer.startMs + 100) vm.editLayer { it.copy(durationMs = now - it.startMs) }
            }
            Choice("removeLayer", "Delete layer") { vm.removeLayer() }
        }
    }
}
