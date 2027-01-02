package dev.glasscut.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val WHEEL = listOf(
    "none" to NEUTRAL, "red" to "#B07070", "orange" to "#B08860", "yellow" to "#A0A060", "green" to "#70A070",
    "teal" to "#609098", "blue" to "#6878B8", "purple" to "#9070A8",
)

private val SLIDER_NAMES = mapOf(
    "exposure" to "Exposure", "temperature" to "Warmth", "tint" to "Tint", "highlights" to "Highlights",
    "shadows" to "Shadows", "grain" to "Grain", "glow" to "Glow", "vignette" to "Vignette",
    "sharpen" to "Sharpen", "zoomBlur" to "Zoom blur", "motionBlur" to "Blur", "rgbSplit" to "Split",
    "glitch" to "Glitch",
)

/** Colour and texture of the selected clip, or of an adjustment layer over several. */
@Composable
fun LookPanel(vm: EditorViewModel) {
    val adjustment = vm.adjustment
    val look = adjustment?.look ?: vm.selected?.look ?: return
    Panel {
        Chip("lookClip", "This clip", adjustment == null) { vm.adjustmentId = null }
        vm.timeline.adjustments.forEachIndexed { i, a ->
            Chip("adjust$i", "Layer ${i + 1}", vm.adjustmentId == a.id) { vm.adjustmentId = a.id }
        }
        Chip("addAdjustment", "Add adjustment layer", false) { vm.addAdjustment() }
        if (adjustment != null) Chip("removeAdjustment", "Delete layer", false) { vm.removeAdjustment() }
        Chip("lookReset", "Reset", false) { vm.editLook { Look() } }
    }
    var name by remember { mutableStateOf("") }
    Column(Modifier.heightIn(max = 190.dp).testTag("lookScroll").verticalScroll(rememberScrollState())) {
        Panel {
            vm.presets.entries.forEachIndexed { i, (key, value) ->
                Chip("preset$i", key, look == value) { vm.editLook { value } }
            }
        }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it }, Modifier.weight(1f).testTag("presetName"), label = { Text("Preset name") })
            TextButton({ vm.savePreset(name); name = "" }, Modifier.testTag("presetSave")) { Text("Save look") }
        }
        Column(Modifier.padding(horizontal = 12.dp)) {
            look.sliders().forEach { (key, value, low) ->
                Adjust("look-$key", SLIDER_NAMES.getValue(key), value, low..1f) { v -> vm.editLook { it.with(key, v) } }
            }
            Adjust("look-blurAngle", "Blur angle", look.blurAngle, 0f..180f) { v -> vm.editLook { it.with("blurAngle", v) } }
            Text("Curve: black to white", fontSize = 12.sp)
            look.curve.forEachIndexed { i, value ->
                Adjust("look-curve$i", "${i * 25}%", value, 0f..1f) { v ->
                    vm.editLook { it.copy(curve = it.curve.toMutableList().apply { set(i, v) }) }
                }
            }
        }
        listOf("shadowColor" to "Dark parts", "midColor" to "Middle", "highColor" to "Bright parts").forEach { (key, label) ->
            Text(label, Modifier.padding(horizontal = 12.dp), fontSize = 12.sp)
            val now = when (key) { "shadowColor" -> look.shadowColor; "midColor" -> look.midColor; else -> look.highColor }
            Panel {
                WHEEL.forEach { (colour, hex) ->
                    Chip("$key-$colour", colour, now == hex) {
                        vm.editLook {
                            when (key) {
                                "shadowColor" -> it.copy(shadowColor = hex)
                                "midColor" -> it.copy(midColor = hex)
                                else -> it.copy(highColor = hex)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A shape drawn with a finger over the frame; the look then applies only inside it. */
@Composable
fun MaskPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val adjustment = vm.adjustment
    val clip = vm.selected ?: return
    val mask = if (adjustment != null) adjustment.mask else clip.mask
    val local = vm.maskTime()
    val still by produceState<android.graphics.Bitmap?>(null, clip.uri, vm.playheadMs / 200) {
        value = withContext(Dispatchers.IO) {
            val at = (vm.playheadMs - vm.timeline.startOf(vm.timeline.clips.indexOfFirst { it.id == clip.id })).coerceAtLeast(0)
            frameAt(context, clip, clip.sourceAt(at), 320, 180)
        }
    }
    var drawing by remember { mutableStateOf(emptyList<Offset>()) }
    Column(Modifier.heightIn(max = 230.dp).testTag("maskScroll").verticalScroll(rememberScrollState())) {
        Box(Modifier.align(Alignment.CenterHorizontally).size(240.dp, 135.dp).border(1.dp, Color.Gray)) {
            still?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            Canvas(
                Modifier.fillMaxSize().testTag("maskPad").pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val points = mutableListOf(down.position)
                        while (true) {
                            val change = awaitPointerEvent().changes.first()
                            if (!change.pressed) break
                            change.consume()
                            if ((change.position - points.last()).getDistance() > 6f) points += change.position
                            drawing = points.toList()
                        }
                        drawing = emptyList()
                        if (points.size >= 3) vm.drawMask(points.map {
                            (it.x / size.width).coerceIn(0f, 1f) to (it.y / size.height).coerceIn(0f, 1f)
                        })
                    }
                },
            ) {
                val shape = drawing.ifEmpty {
                    mask?.pointsAt(local).orEmpty().map { Offset(it.first * size.width, it.second * size.height) }
                }
                if (shape.size > 1) {
                    val path = Path()
                    shape.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
                    if (drawing.isEmpty()) path.close()
                    drawPath(path, Color.White, style = Stroke(2.dp.toPx()))
                }
            }
        }
        if (mask == null) Text("Draw a shape on the frame.", Modifier.padding(horizontal = 12.dp), fontSize = 12.sp)
        else {
            Panel {
                Chip("maskInvert", "Outside", mask.invert) { vm.editMask { it.copy(invert = !it.invert) } }
                Chip("maskRemove", "Remove mask", false) { vm.removeMask() }
                if (mask.keys.isNotEmpty()) Chip("maskKeysClear", "Clear tracking", false) { vm.editMask { it.copy(keys = emptyList()) } }
            }
            Column(Modifier.padding(horizontal = 12.dp)) {
                Adjust("maskFeather", "Soft edge", mask.feather, 0f..0.1f) { v -> vm.editMask { it.copy(feather = v) } }
                val key = mask.keyAt(local)
                Text("Move the playhead, then move the shape to follow (${mask.keys.size} points)", fontSize = 12.sp)
                Adjust("maskX", "Across", key.dx, -1f..1f) { v -> vm.editMask { it.track(vm.maskTime(), v, it.keyAt(vm.maskTime()).dy) } }
                Adjust("maskY", "Down", key.dy, -1f..1f) { v -> vm.editMask { it.track(vm.maskTime(), it.keyAt(vm.maskTime()).dx, v) } }
                Adjust("maskSize", "Size", key.scale, 0.2f..3f) { v ->
                    vm.editMask { it.keyAt(vm.maskTime()).let { k -> it.track(vm.maskTime(), k.dx, k.dy, v) } }
                }
            }
        }
    }
}

/** Speed along the clip as a graph: tap to add a point, drag one to move it. */
@Composable
fun CurvePad(vm: EditorViewModel) {
    val clip = vm.selected ?: return
    val points = clip.curvePoints.ifEmpty { listOf(0f to clip.speed, 1f to clip.speed) }
    val current by rememberUpdatedState(points)
    // Speeds from 0.25 to 4 on a log scale, so 1x sits in the middle.
    fun height(speed: Float) = (kotlin.math.ln(speed / 0.25f) / kotlin.math.ln(16f)).coerceIn(0f, 1f)
    fun speedAt(h: Float) = 0.25f * Math.pow(16.0, h.toDouble().coerceIn(0.0, 1.0)).toFloat()
    var held by remember { mutableStateOf<List<Pair<Float, Float>>?>(null) }
    Canvas(
        Modifier.fillMaxWidth().height(90.dp).border(1.dp, Color.Gray).testTag("curvePad").pointerInput(clip.id) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val at = (down.position.x / size.width).coerceIn(0f, 1f)
                var list = current
                var index = list.indices.minBy { kotlin.math.abs(list[it].first - at) }
                if (kotlin.math.abs(list[index].first - at) > 0.06f) {
                    list = (list + (at to speedAt(1f - down.position.y / size.height))).sortedBy { it.first }
                    index = list.indexOfFirst { it.first == at }
                }
                while (true) {
                    val change = awaitPointerEvent().changes.first()
                    if (!change.pressed) break
                    change.consume()
                    val low = list.getOrNull(index - 1)?.first?.plus(0.02f) ?: 0f
                    val high = list.getOrNull(index + 1)?.first?.minus(0.02f) ?: 1f
                    val place = if (index == 0) 0f else if (index == list.lastIndex) 1f
                    else (change.position.x / size.width).coerceIn(low, high.coerceAtLeast(low))
                    val speed = speedAt(1f - change.position.y / size.height)
                    list = list.toMutableList().apply { set(index, place to speed) }
                    held = list
                }
                held = null
                vm.edit { it.copy(curvePoints = list, curve = emptyList()) }
            }
        },
    ) {
        val shown = held ?: points
        val path = Path()
        shown.forEachIndexed { i, (x, speed) ->
            val p = Offset(x * size.width, (1f - height(speed)) * size.height)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            drawCircle(Color.White, 5.dp.toPx(), p)
        }
        drawPath(path, Color.White, style = Stroke(2.dp.toPx()))
        drawLine(Color(0xFF555555), Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
    }
    Panel {
        clip.curvePoints.drop(1).dropLast(1).forEachIndexed { i, (place, speed) ->
            Chip("dropPoint$i", "Remove ${"%.1f".format(speed)}x at ${(place * 100).toInt()}%", false) {
                vm.edit { it.copy(curvePoints = it.curvePoints.toMutableList().apply { removeAt(i + 1) }) }
            }
        }
    }
}

/** Bass, middle, treble and room echo. */
@Composable
fun ToneControls(prefix: String, eq: Eq, change: (Eq) -> Unit) {
    Adjust("$prefix-bass", "Bass", eq.bass, -12f..12f) { change(eq.copy(bass = it)) }
    Adjust("$prefix-mid", "Middle", eq.mid, -12f..12f) { change(eq.copy(mid = it)) }
    Adjust("$prefix-treble", "Treble", eq.treble, -12f..12f) { change(eq.copy(treble = it)) }
    Adjust("$prefix-reverb", "Reverb", eq.reverb, 0f..1f) { change(eq.copy(reverb = it)) }
}

/** The owner's saved sounds. */
@Composable
fun LibraryPanel(vm: EditorViewModel) {
    val add = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) vm.addToLibrary(it)
    }
    Panel {
        Chip("libraryImport", "Add to my sounds", false) { add.launch("audio/*") }
        if (vm.sound != null) Chip("librarySave", "Keep this sound", false) { vm.keepSound() }
        vm.library.forEachIndexed { i, file ->
            Chip("library$i", file.name.substringBeforeLast('.').take(16), false) { vm.addSoundFile(Uri.fromFile(file)) }
        }
    }
}
