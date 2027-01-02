package dev.glasscut.app

import android.net.Uri
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The bottom toolbar for the selected clip, in VN's order. Only tools that work are shown. */
@Composable
fun Toolbar(vm: EditorViewModel, open: (String) -> Unit) {
    val clip = vm.selected
    Row(Modifier.fillMaxWidth().glass(12).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Tool("filter", "Filter", Icons.Filled.FilterVintage) { open("filter") }
        Tool("look", "Colour", Icons.Filled.Tune) { open("look") }
        Tool("mask", "Mask", Icons.Filled.Gesture) { open("mask") }
        Tool("trim", "Trim", Icons.Filled.Code) { open("trim") }
        Tool("fx", "FX", Icons.Filled.AutoAwesome) { open("fx") }
        Tool("area", "Mosaic", Icons.Filled.BlurOn) { open("area") }
        Tool("split", "Split", Icons.Filled.ContentCut, vm::split)
        Tool("delete", "Delete", Icons.Filled.Delete, vm::delete)
        Divider()
        Tool("speed", "Speed", Icons.Filled.Speed) { open("speed") }
        Tool("volume", "Volume", Icons.AutoMirrored.Filled.VolumeUp) { open("volume") }
        Tool("fade", "Fade", Icons.Filled.GraphicEq) { open("fade") }
        Tool("crop", "Crop", Icons.Filled.Crop) { open("crop") }
        Tool("rotate", "Rotate", Icons.Filled.Rotate90DegreesCw) { vm.edit { it.copy(rotation = (it.rotation + 270) % 360) } }
        Tool("flip", "Mirror", Icons.Filled.Flip) { vm.edit { it.copy(flipped = !it.flipped) } }
        Divider()
        Tool("zoom", if (clip?.zoom == true) "No zoom" else "Zoom", Icons.Filled.ZoomIn) { vm.edit { it.copy(zoom = !it.zoom) } }
        Tool("extract", "Extract Audio", Icons.Filled.Audiotrack, vm::extractSound)
        Tool("voice", "Voice Effect", Icons.Filled.RecordVoiceOver) { open("voice") }
        Divider()
        Tool("reverse", "Reverse", Icons.Filled.FastRewind, vm::reverse)
        Tool("freeze", "Freeze", Icons.Filled.AcUnit, vm::freeze)
        Tool("saveFrame", "Save Frame", Icons.Filled.Image, vm::cover)
        Tool("duplicate", "Duplicate", Icons.Filled.ContentCopy, vm::duplicate)
    }
}

@Composable
private fun Divider() = Box(Modifier.width(1.dp).height(32.dp).background(Color(0xFF555555)))

@Composable
private fun Tool(tag: String, label: String, icon: ImageVector, onClick: () -> Unit) {
    Column(
        Modifier.testTag(tag).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
            .width(76.dp).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null)
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, maxLines = 1)
    }
}

private val TITLES = mapOf(
    "filter" to "Filter", "trim" to "Trim", "speed" to "Speed", "volume" to "Volume", "fade" to "Fade",
    "crop" to "Crop", "voice" to "Voice Effect", "text" to "Text", "music" to "Audio", "layers" to "Insert",
    "canvas" to "Video Settings", "look" to "Colour and texture", "mask" to "Mask", "fx" to "FX", "area" to "Mosaic and magnifier", "transition" to "Transition", "export" to "Export", "project" to "Project",
)

/** VN's pull-up panel: a title, a tick to close, and the controls. */
@Composable
fun Sheet(vm: EditorViewModel, name: String, modifier: Modifier, musicPicker: () -> Unit, close: () -> Unit) {
    val clip = vm.selected
    Column(
        modifier.fillMaxWidth()
            .glass(20)
            // Swallows taps so nothing behind the sheet is pressed, without turning the sheet into one button.
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(bottom = 8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(44.dp)) {
            Text(TITLES[name] ?: name, Modifier.align(Alignment.Center), fontWeight = FontWeight.Bold)
            IconButton(close, Modifier.align(Alignment.CenterEnd).testTag("done")) { Icon(Icons.Filled.Check, "Done") }
        }
        when (name) {
            "canvas" -> {
                Panel {
                    listOf("original", "9:16", "1:1", "16:9", "4:5", "3:4", "4:3", "21:9").forEach { r ->
                        Chip("ratio$r", if (r == "original") "Original" else r, vm.timeline.ratio == r) { vm.setRatio(r) }
                    }
                }
                Text("Background", Modifier.padding(horizontal = 12.dp))
                Panel {
                    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
                        if (it != null) vm.setPictureBackground(it)
                    }
                    Chip("bg-picture", "Picture", backgroundUri(vm.timeline.background) != null) { pick.launch("image/*") }
                    BACKGROUNDS.forEach { (key, label) ->
                        Chip("bg-$key", label, vm.timeline.background == key) { vm.setBackground(key) }
                    }
                }
            }
            "area" -> {
                val clip = vm.selected
                Panel {
                    listOf("none" to "None", "mosaic" to "Mosaic", "blur" to "Blur", "magnify" to "Magnifier")
                        .forEach { (key, label) ->
                            Chip("area-$key", label, clip?.area == key) { vm.edit { it.copy(area = key) } }
                        }
                }
                if (clip != null && clip.area != "none") {
                    Adjust("areaX", "Across", clip.areaX, 0f..1f) { v -> vm.edit { it.copy(areaX = v) } }
                    Adjust("areaY", "Down", clip.areaY, 0f..1f) { v -> vm.edit { it.copy(areaY = v) } }
                    Adjust("areaSize", "Size", clip.areaSize, 0.1f..1f) { v -> vm.edit { it.copy(areaSize = v) } }
                }
            }
            "project" -> ProjectPanel(vm, close)
            "fx" -> {
                Panel {
                    EFFECT_NAMES.forEach { (key, label) ->
                        Chip("fx-$key", label, vm.selected?.effect == key) { vm.edit { it.copy(effect = key) } }
                    }
                }
                MotionControls(vm)
            }
            "export" -> {
                Panel {
                    listOf(0 to "Source size", 480 to "480p", 720 to "720p", 1080 to "1080p", 2160 to "4K")
                        .forEach { (size, label) ->
                            Chip("size$size", label, vm.timeline.resolution == size) { vm.setResolution(size) }
                        }
                }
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
                Button(
                    onClick = { close(); vm.exportVideo() },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("exportGo"),
                    enabled = vm.timeline.clips.isNotEmpty() && !vm.exporting,
                ) { Text("Export") }
            }
            "music" -> AudioExtras(vm)
            "look" -> LookPanel(vm)
            "mask" -> MaskPanel(vm)
        }
        when (name) {
            "music" -> Panel {
                if (vm.timeline.music == null) Chip("addMusic", "Add music", false, musicPicker)
                else Chip("removeMusic", "Remove music", false) { vm.setMusic(null) }
                Chip("beat", "Mark beat here", false) { vm.toggleBeat() }
                if (vm.timeline.music != null) Chip("autoBeats", "Auto Beats", false) { vm.findMusicBeats() }
            }
            "layers" -> LayerPanel(vm)
            "transition" -> {
                val cut = vm.timeline.clips.firstOrNull { it.id == vm.cutId }
                Panel {
                    TRANSITIONS.forEach { (key, label) ->
                        Chip("tr-$key", label, cut?.transition == key) { vm.setTransition(key) }
                    }
                }
                if (cut != null && cut.transition != "none") Column(Modifier.padding(horizontal = 12.dp)) {
                    Adjust("transitionLength", "Length", cut.transitionMs.toFloat(), 100f..2000f) { v ->
                        vm.setTransitionLength(v.toLong())
                    }
                }
            }
        }
        if (clip != null) when (name) {
            "trim" -> Panel {
                Chip("trimStart", "Cut left of playhead", false) { vm.trimStart() }
                Chip("trimEnd", "Cut right of playhead", false) { vm.trimEnd() }
            }
            "speed" -> {
                Panel {
                    listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f).forEach { s ->
                        Chip("speed$s", "${s}x", clip.speed == s) { vm.setSpeed(s) }
                    }
                }
                Column(Modifier.heightIn(max = 170.dp).testTag("panelScroll").verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                    Text("Curve", fontSize = 12.sp)
                    CurvePad(vm)
                    val points = clip.curve.ifEmpty { List(5) { clip.speed } }
                    points.forEachIndexed { i, value ->
                        Adjust("curve$i", "Point ${i + 1}", value, 0.25f..4f) { v ->
                            vm.edit { it.copy(curve = points.toMutableList().apply { set(i, v) }) }
                        }
                    }
                    TextButton({ vm.edit { it.copy(curve = emptyList(), curvePoints = emptyList()) } }, Modifier.testTag("noCurve")) { Text("Remove curve") }
                }
            }
            "voice" -> Panel {
                listOf(0.7f to "Deep", 1f to "Normal", 1.5f to "High").forEach { (pitch, label) ->
                    Chip("pitch$pitch", label, clip.pitch == pitch) { vm.edit { it.copy(pitch = pitch) } }
                }
            }
            "volume" -> Column(Modifier.heightIn(max = 200.dp).testTag("volumeScroll").verticalScroll(rememberScrollState())) { Panel {
                Chip("mute", if (clip.muted) "Unmute" else "Mute", clip.muted) { vm.toggleMute() }
                Chip("denoise", "Noise reduction", clip.denoise) { vm.edit { it.copy(denoise = !it.denoise) } }
                listOf(0, 25, 50, 100, 200).forEach { v ->
                    Chip("volume$v", "$v%", clip.volume == v / 100f) { vm.edit { it.copy(volume = v / 100f) } }
                }
                listOf(0, 50, 100).forEach { v -> Chip("clipPoint$v", "Key $v%", false) { vm.clipPoint(v / 100f) } }
                if (clip.volumePoints.isNotEmpty()) {
                    Chip("clipPointsClear", "Clear keys", false) { vm.edit { it.copy(volumePoints = emptyList()) } }
                }
                Chip("clipVoice", "This is speech", clip.voice) { vm.edit { it.copy(voice = !it.voice) } }
            }
                Column(Modifier.padding(horizontal = 12.dp)) { ToneControls("clipTone", clip.eq) { eq -> vm.edit { it.copy(eq = eq) } } }
            }
            "fade" -> Panel {
                Chip("pictureFade", "Picture fade", clip.fade) { vm.edit { it.copy(fade = !it.fade) } }
                Chip("soundFade", "Sound fade", clip.soundFade) { vm.edit { it.copy(soundFade = !it.soundFade) } }
            }
            "filter" -> {
                Panel {
                    listOf("none" to "None", "mono" to "Mono", "warm" to "Warm", "cool" to "Cool", "invert" to "Invert")
                        .forEach { (key, label) ->
                            Chip("filter-$key", label, clip.filter == key) { vm.edit { it.copy(filter = key) } }
                        }
                }
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
                    if (it != null) vm.importLut(it)
                }
                Panel {
                    Chip("lut-import", "Import LUT", false) { pick.launch("*/*") }
                    Chip("lut-none", "No LUT", clip.lut.isEmpty()) { vm.edit { it.copy(lut = "") } }
                    vm.luts.forEachIndexed { i, file ->
                        val uri = Uri.fromFile(file).toString()
                        Chip("lut-$i", "LUT ${i + 1}", clip.lut == uri) { vm.edit { it.copy(lut = uri) } }
                    }
                }
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Adjust("brightness", "Light", clip.brightness) { v -> vm.edit { it.copy(brightness = v) } }
                    Adjust("contrast", "Contrast", clip.contrast) { v -> vm.edit { it.copy(contrast = v) } }
                    Adjust("saturation", "Colour", clip.saturation) { v -> vm.edit { it.copy(saturation = v) } }
                }
            }
            "crop" -> Column(Modifier.padding(horizontal = 12.dp)) {
                Adjust("cropLeft", "Left", clip.cropLeft, 0f..0.45f) { v -> vm.edit { it.copy(cropLeft = v) } }
                Adjust("cropRight", "Right", clip.cropRight, 0f..0.45f) { v -> vm.edit { it.copy(cropRight = v) } }
                Adjust("cropTop", "Top", clip.cropTop, 0f..0.45f) { v -> vm.edit { it.copy(cropTop = v) } }
                Adjust("cropBottom", "Bottom", clip.cropBottom, 0f..0.45f) { v -> vm.edit { it.copy(cropBottom = v) } }
            }
            "text" -> Column {
                var free by remember { mutableStateOf(false) }
                Panel {
                    Chip("textCaption", "Clip caption", !free) { free = false }
                    Chip("textFree", "Free text", free) { free = true }
                }
                if (free) TitlePanel(vm) else {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    var words by remember(clip.id, clip.text) { mutableStateOf(clip.text) }
                    val focus = LocalFocusManager.current
                    OutlinedTextField(words, { words = it }, Modifier.weight(1f).testTag("words"), maxLines = 4)
                    TextButton({ focus.clearFocus(); vm.edit { it.copy(text = words) } }, Modifier.testTag("setText")) { Text("Apply") }
                }
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
                    if (it != null) vm.importAsset(it)
                }
                Panel {
                    Chip("font-import", "Import font", false) { pick.launch("*/*") }
                    Chip("font-none", "Default font", clip.font.isEmpty()) { vm.edit { it.copy(font = "") } }
                    vm.fonts.forEachIndexed { i, file ->
                        val uri = Uri.fromFile(file).toString()
                        Chip("font-$i", "Font ${i + 1}", clip.font == uri) { vm.edit { it.copy(font = uri) } }
                    }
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
            }
        }
    }
}

@Composable
private fun ProjectPanel(vm: EditorViewModel, close: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var days by remember { mutableStateOf(0) }
    val focus = LocalFocusManager.current
    OutlinedTextField(
        password, { password = it },
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("filePassword"),
        label = { Text("Password for the project file (optional)") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
    )
    Panel {
        listOf(0 to "Never expires", 1 to "1 day", 7 to "7 days", 30 to "30 days").forEach { (n, label) ->
            Chip("expiry$n", label, days == n) { days = n }
        }
    }
    Panel {
        Chip("package", "Save project file", false) { focus.clearFocus(); vm.packageProject(password, days); close() }
        Chip("sendBack", "Save changes only", false) { vm.sendBack(); close() }
        Chip("saveTemplate", "Create template", false) { vm.saveTemplate(); close() }
        Chip("mainTrack", "Main track mode", vm.timeline.mainTrack) { vm.toggleMainTrack() }
    }
}

/** Sound effects and voice recording. */
@Composable
private fun AudioExtras(vm: EditorViewModel) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) vm.startRecording() else vm.microphoneRefused()
    }
    Panel {
        Chip("record", if (vm.recording) "Stop recording" else "Record voice", vm.recording) {
            if (vm.recording) vm.stopRecording()
            else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                vm.startRecording()
            } else ask.launch(Manifest.permission.RECORD_AUDIO)
        }
        EFFECTS.forEach { (key, label) -> Chip("sfx-$key", label, false) { vm.addEffect(key) } }
        val file = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
            if (it != null) vm.addSoundFile(it)
        }
        Chip("addSound", "Add audio track", false) { file.launch("audio/*") }
        vm.timeline.sounds.forEachIndexed { i, s ->
            Chip("pickSound$i", "${s.name} ${i + 1}", vm.soundId == s.id) { vm.soundId = s.id }
        }
        if (vm.sound != null) {
            Chip("splitSound", "Split at playhead", false) { vm.splitSound() }
            Chip("removeSound", "Delete sound", false) { vm.removeSound() }
        }
    }
    vm.sound?.let {
        Panel {
            listOf(0, 25, 50, 100).forEach { v -> Chip("soundPoint$v", "Key $v%", false) { vm.soundPoint(v / 100f) } }
            if (it.points.isNotEmpty()) Chip("soundPointsClear", "Clear keys", false) { vm.editSound { s -> s.copy(points = emptyList()) } }
        }
    }
    LibraryPanel(vm)
    val music = vm.timeline
    if (vm.sound == null && music.music != null) {
        Column(Modifier.heightIn(max = 150.dp).testTag("panelScroll").verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Adjust("musicVolume", "Music volume", music.musicVolume, 0f..2f) { v -> vm.editMusic { it.copy(musicVolume = v) } }
            Adjust("musicFrom", "Music from", music.musicFromMs.toFloat(), 0f..180_000f) { v -> vm.editMusic { it.copy(musicFromMs = v.toLong()) } }
            Adjust("musicIn", "Fade in", music.musicFadeInMs.toFloat(), 0f..3000f) { v -> vm.editMusic { it.copy(musicFadeInMs = v.toLong()) } }
            Adjust("musicOut", "Fade out", music.musicFadeOutMs.toFloat(), 0f..3000f) { v -> vm.editMusic { it.copy(musicFadeOutMs = v.toLong()) } }
        }
    }
    vm.sound?.let { s ->
        Column(Modifier.heightIn(max = 150.dp).testTag("panelScroll").verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            val total = vm.timeline.durationMs.toFloat()
            Adjust("soundAt", "Starts", s.startMs.toFloat(), 0f..total) { v -> vm.editSound { it.copy(startMs = v.toLong()) } }
            // Where in the file to begin, such as the chorus.
            Adjust("soundFrom", "From", s.fromMs.toFloat(), 0f..(s.fromMs + s.durationMs).toFloat()) { v ->
                vm.editSound { it.copy(fromMs = v.toLong(), durationMs = (it.fromMs + it.durationMs - v.toLong()).coerceAtLeast(100)) }
            }
            Adjust("soundLength", "Length", s.durationMs.toFloat(), 100f..maxOf(s.durationMs.toFloat(), total)) { v ->
                vm.editSound { it.copy(durationMs = v.toLong()) }
            }
            Panel {
                Chip("soundVoice", "This is speech", s.voice) { vm.editSound { it.copy(voice = !it.voice) } }
                Chip("soundDuck", "Duck under speech", s.duck < 1f) { vm.editSound { it.copy(duck = if (it.duck < 1f) 1f else 0.25f) } }
            }
            if (s.duck < 1f) Adjust("soundDuckLevel", "Ducked to", s.duck, 0f..0.9f) { v -> vm.editSound { it.copy(duck = v) } }
            ToneControls("soundTone", s.eq) { eq -> vm.editSound { it.copy(eq = eq) } }
            Adjust("soundVolume", "Volume", s.volume, 0f..2f) { v -> vm.editSound { it.copy(volume = v) } }
            Adjust("soundIn", "Fade in", s.fadeInMs.toFloat(), 0f..3000f) { v -> vm.editSound { it.copy(fadeInMs = v.toLong()) } }
            Adjust("soundOut", "Fade out", s.fadeOutMs.toFloat(), 0f..3000f) { v -> vm.editSound { it.copy(fadeOutMs = v.toLong()) } }
        }
    }
}

@Composable
fun Panel(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
    Arrangement.spacedBy(6.dp),
    content = content,
)

@Composable
fun Chip(tag: String, label: String, selected: Boolean, onClick: () -> Unit) =
    FilterChip(selected, onClick, { Text(label) }, Modifier.testTag(tag))

/** A -1..1 slider that applies when the finger lifts, so one drag is one undo step. */
@Composable
fun Adjust(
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


/** Timed effects and keyframes, both placed at the playhead. */
@Composable
private fun MotionControls(vm: EditorViewModel) {
    val clip = vm.selected ?: return
    var strength by remember { mutableStateOf(1f) }
    var length by remember { mutableStateOf(300f) }
    Column(Modifier.heightIn(max = 170.dp).testTag("panelScroll").verticalScroll(rememberScrollState())) {
        Text("At the playhead", Modifier.padding(horizontal = 12.dp), fontSize = 12.sp)
        Panel {
            HITS.forEach { (key, label) -> Chip("hit-$key", label, false) { vm.addHit(key, strength, length.toLong()) } }
            if (clip.hits.isNotEmpty()) Chip("clearHits", "Remove ${clip.hits.size}", false) { vm.clearHits() }
        }
        Column(Modifier.padding(horizontal = 12.dp)) {
            Adjust("hitStrength", "Strength", strength, 0.2f..2f) { strength = it }
            Adjust("hitLength", "Length", length, 100f..1000f) { length = it }
        }
        Panel {
            Chip("key", "Add keyframe (${clip.keys.size})", false) { vm.setKey { it } }
            if (clip.keys.isNotEmpty()) Chip("clearKeys", "Remove keyframes", false) { vm.clearKeys() }
        }
        Column(Modifier.padding(horizontal = 12.dp)) {
            val now = clip.keyAt((vm.playheadMs - vm.timeline.startOf(vm.timeline.clips.indexOf(clip))).coerceAtLeast(0))
            Adjust("keyZoom", "Zoom", now.zoom, 0.5f..3f) { v -> vm.setKey { it.copy(zoom = v) } }
            Adjust("keyX", "Across", now.x, -1f..1f) { v -> vm.setKey { it.copy(x = v) } }
            Adjust("keyY", "Up", now.y, -1f..1f) { v -> vm.setKey { it.copy(y = v) } }
            Adjust("keyTurn", "Turn", now.turn, -180f..180f) { v -> vm.setKey { it.copy(turn = v) } }
            Adjust("keyCropLeft", "Cut left", now.cropLeft, 0f..0.45f) { v -> vm.setKey { it.copy(cropLeft = v) } }
            Adjust("keyCropRight", "Cut right", now.cropRight, 0f..0.45f) { v -> vm.setKey { it.copy(cropRight = v) } }
            Adjust("keyCropTop", "Cut top", now.cropTop, 0f..0.45f) { v -> vm.setKey { it.copy(cropTop = v) } }
            Adjust("keyCropBottom", "Cut bottom", now.cropBottom, 0f..0.45f) { v -> vm.setKey { it.copy(cropBottom = v) } }
        }
    }
}

/** Text on its own timing, placed anywhere. */
@Composable
fun TitlePanel(vm: EditorViewModel) {
    var typed by remember { mutableStateOf("") }
    Column(Modifier.heightIn(max = 190.dp).testTag("titleScroll").verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                typed, { typed = it }, Modifier.weight(1f).testTag("titleText"),
                label = { Text("New text at the playhead") }, maxLines = 5,
            )
            TextButton({ vm.addTitle(typed); typed = "" }, Modifier.testTag("titleAdd")) { Text("Add") }
        }
        Panel {
            vm.timeline.titles.forEachIndexed { i, t ->
                Chip("title$i", t.text.take(12), vm.titleId == t.id) { vm.titleId = t.id }
            }
        }
        val t = vm.title ?: return@Column
        Panel {
            TITLE_ANIMS.forEach { (key, label) -> Chip("anim-$key", label, t.anim == key) { vm.editTitle { it.copy(anim = key) } } }
            Chip("titleShadow", "Shadow", t.shadow) { vm.editTitle { it.copy(shadow = !it.shadow) } }
            Chip("titleRemove", "Delete", false) { vm.removeTitle() }
        }
        Column(Modifier.padding(horizontal = 12.dp)) {
            val total = vm.timeline.durationMs.toFloat()
            OutlinedTextField(
                t.color, { v -> vm.editTitle { it.copy(color = v) } }, Modifier.fillMaxWidth().testTag("titleColor"),
                label = { Text("Colour, or one per word: #FFFFFF,#FF0000") }, singleLine = true,
            )
            Adjust("titleStart", "Starts", t.startMs.toFloat(), 0f..total) { v -> vm.editTitle { it.copy(startMs = v.toLong()) } }
            Adjust("titleLength", "Length", t.durationMs.toFloat(), 100f..total) { v -> vm.editTitle { it.copy(durationMs = v.toLong()) } }
            Adjust("titleX", "Across", t.x, -1f..1f) { v -> vm.editTitle { it.copy(x = v) } }
            Adjust("titleY", "Up", t.y, -1f..1f) { v -> vm.editTitle { it.copy(y = v) } }
            Adjust("titleSize", "Size", t.size, 0.03f..0.3f) { v -> vm.editTitle { it.copy(size = v) } }
            Adjust("titleOutline", "Outline", t.outline, 0f..0.15f) { v -> vm.editTitle { it.copy(outline = v) } }
            Adjust("titleGlow", "Glow", t.glow, 0f..0.6f) { v -> vm.editTitle { it.copy(glow = v) } }
            Adjust("titleSpacing", "Spacing", t.spacing, 0f..0.5f) { v -> vm.editTitle { it.copy(spacing = v) } }
        }
    }
}
